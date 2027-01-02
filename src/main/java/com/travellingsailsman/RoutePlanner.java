package com.travellingsailsman;

import com.google.common.collect.Collections2;
import com.google.common.collect.Lists;
import com.google.common.util.concurrent.ThreadFactoryBuilder;
import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/**
 * Finds a short order to visit all stops in, using real sailing distances.
 *
 * <p>This is an open travelling salesman problem with a few twists: a duck starts in one place and ends in another, some
 * drinks send the boat to a port, and a weather station has to be collected, used and returned in that order. All of
 * them are handled by simulated annealing over the visiting order. Sailing right past a chart to come back for it later
 * counts as extra distance, because nobody wants that for the few tiles it may save. Turning is left out on purpose: boats keep their
 * speed in a turn, so it hardly changes which order is best.
 */
class RoutePlanner
{
	private static final int THREADS = 3;
	/** Having a shipwright bring a docked boat over costs money, so it has to save this many tiles. */
	private static final int FEE = 300;
	/** For how many different boats distances are kept. */
	private static final int BOATS = 5;

	/**
	 * A leg passes a chart when going there on the way takes at most this many extra tiles, and leaving it for later
	 * counts as this many. The real detour is smaller, as most charts can be reached from some distance.
	 */
	private static final int PASSING = 30;
	/**
	 * Improving a route takes this many times fewer steps than a new one. Measured in 132 situations: half the steps
	 * usually end within 20 tiles of what all of them find, with fewer it goes wrong more often.
	 */
	private static final int IMPROVE = 2;
	/** Calculating the distances from one place takes about as long as this many steps. */
	private static final int DISTANCES = 25_000;

	/** Further from the line than this many tiles, the boat is off course. */
	private static final int OFF_COURSE = 8;
	/** How much of the course to keep behind the boat, in tiles. */
	private static final int BEHIND = 6;

	private final SeaMap map;
	private final Map<Integer, Dock> docks;
	/** Every place a route can visit, so distances only have to be computed once per place. */
	private final int[] places;
	private final Map<Integer, Integer> placeIndex = new HashMap<>();
	/** By hazards to stay out of, then by node. */
	private final Map<Integer, Map<Integer, float[]>> distances = new ConcurrentHashMap<>();
	private final Map<List<Object>, List<WorldPoint>> paths = Collections.synchronizedMap(new LinkedHashMap<List<Object>, List<WorldPoint>>()
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<List<Object>, List<WorldPoint>> eldest)
		{
			return size() > 2000;
		}
	});

	RoutePlanner(SeaMap map, ChartData data)
	{
		this.map = map;
		List<WorldPoint> points = new ArrayList<>();
		points.add(PlayerState.PORT_SARIM);
		for (Chart c : data.getCharts())
		{
			points.add(c.getBoat());
			if (c.getSecond() != null)
			{
				points.add(c.getSecond());
			}
		}
		docks = data.getDocks();
		docks.values().forEach(d -> points.add(d.getMooring()));
		places = points.stream().mapToInt(map::nearest).distinct().toArray();
		for (int i = 0; i < places.length; i++)
		{
			placeIndex.put(places[i], i);
		}
	}

	/** Whether routes avoid the water around this tile. */
	boolean isDangerous(int x, int y, int hazards)
	{
		return map.isDangerous(x, y, hazards);
	}

	/**
	 * The player may own smaller boats. The charts for such a boat are done in one trip: dock, change boats, chart them,
	 * and come back for the main boat unless nothing is left for it. The search places the trip as if it were a single stop.
	 *
	 * @param stops   the stops of each chart in working order; when warm, the current route order to improve on. Without
	 *                stops to change boats; those are added here
	 * @param warm    keep close to the given order instead of starting over
	 * @param steps   how long to search for a new route, per stop. Not in time, so the result is the same on every computer
	 * @param percent told how far it is, each time that changes; on any thread
	 * @return the stops in visiting order; stops that can't be reached by water are left out
	 */
	List<Stop> order(WorldPoint start, List<Stop> stops, PlayerState p, DrinkPolicy drinks, boolean carryStations, boolean warm, int steps, BooleanSupplier cancelled, IntConsumer percent)
	{
		if (p.getAway() != null)
		{
			Map<Boolean, List<Stop>> split = stops.stream().collect(Collectors.partitioningBy(s -> p.isTooBig(s.getChart()) && p.getAway().canChart(s.getChart())));
			List<Stop> rest = split.get(false);
			List<Stop> out = new ArrayList<>();
			if (!split.get(true).isEmpty())
			{
				out.addAll(new Trip(p.getAway(), split.get(true), cancelled).from(start));
			}
			WorldPoint then = start;
			if (!rest.isEmpty() && p.getDock() != null)
			{
				out.add(Stop.change(Swap.back(p, p.getDock(), p.getAway())));
				then = p.getDock().getMooring();
			}
			out.addAll(order(then, rest, p.toBuilder().away(null).build(), drinks, carryStations, warm, steps, cancelled, percent));
			return out;
		}
		List<Stop> small = new ArrayList<>();
		List<Stop> main = new ArrayList<>();
		int before = -1;
		for (Stop s : stops)
		{
			boolean spare = p.needsSpare(s.getChart());
			if (spare && before < 0)
			{
				before = main.size();
			}
			(spare ? small : main).add(s);
		}
		Map<Stop, Trip> trips = trips(start, small, main, p, cancelled);
		if (cancelled.getAsBoolean())
		{
			return Collections.emptyList();
		}
		main.addAll(Math.max(0, before), trips.keySet());
		List<Stop> order = search(start, main, p.getUnsafe(), drinks, carryStations, warm, steps, cancelled, percent, trips);
		List<Stop> out = new ArrayList<>();
		for (int i = 0; i < order.size(); i++)
		{
			Stop s = order.get(i);
			out.add(s);
			if (s.isSwitch())
			{
				boolean back = i < order.size() - 1;
				out.addAll(trips.get(s).from(s.getSwap(), back));
				if (back)
				{
					out.add(Stop.change(Swap.back(p, s.getSwap().getDock(), s.getSwap().getBoat())));
				}
			}
		}
		return out;
	}

	/**
	 * Divides the charts over the smaller boats, in the way that takes the least sailing. There are only a few such
	 * charts, so every way is tried.
	 *
	 * @return the trip that starts at each change of boats
	 */
	private Map<Stop, Trip> trips(WorldPoint start, List<Stop> small, List<Stop> main, PlayerState p, BooleanSupplier cancelled)
	{
		if (small.isEmpty())
		{
			return Map.of();
		}
		fill(IntStream.concat(IntStream.of(map.nearest(start)), IntStream.concat(p.getSpares().stream().map(Boat::getPort).filter(docks::containsKey).mapToInt(Integer::intValue),
			Shipwright.open(p, docks).stream().mapToInt(Shipwright::getDock)).map(d -> map.nearest(docks.get(d).getMooring()))), p.getUnsafe(), cancelled);
		List<List<Boat>> choices = new ArrayList<>();
		for (Stop s : small)
		{
			choices.add(p.getSpares().stream().filter(b -> b.canChart(s.getChart())).collect(Collectors.toList()));
		}
		Map<List<Object>, Choice> known = new HashMap<>();
		Map<Stop, Trip> best = Map.of();
		double least = Double.MAX_VALUE;
		for (List<Boat> boats : Lists.cartesianProduct(choices))
		{
			Map<Boat, List<Stop>> loads = new LinkedHashMap<>();
			for (int i = 0; i < boats.size(); i++)
			{
				loads.computeIfAbsent(boats.get(i), b -> new ArrayList<>()).add(small.get(i));
			}
			boolean back = !main.isEmpty() || loads.size() > 1;
			Map<Stop, Trip> trips = new LinkedHashMap<>();
			double cost = 0;
			for (Map.Entry<Boat, List<Stop>> load : loads.entrySet())
			{
				Choice choice = known.get(List.of(load.getKey(), load.getValue(), back));
				if (choice == null)
				{
					Trip trip = new Trip(load.getKey(), load.getValue(), cancelled);
					if (cancelled.getAsBoolean())
					{
						return Map.of();
					}
					choice = choose(trip, start, main, p, back);
					known.put(List.of(load.getKey(), load.getValue(), back), choice);
				}
				trips.put(Stop.change(choice.getSwap()), choice.getTrip());
				cost += choice.getCost();
			}
			if (cost < least)
			{
				least = cost;
				best = trips;
			}
		}
		return best;
	}

	/** Where to change boats for a trip, and how much sailing that takes. */
	@Value
	private static class Choice
	{
		Swap swap;
		Trip trip;
		double cost;
	}

	/** Goes by the sailing for the trip itself, and how far the dock is from the rest of the route. */
	private Choice choose(Trip trip, WorldPoint start, List<Stop> main, PlayerState p, boolean back)
	{
		Choice best = null;
		for (Swap swap : swaps(trip.boat, p))
		{
			float[] fromDock = row(swap.getDock().getMooring(), p.getUnsafe());
			double near = row(start, p.getUnsafe())[index(swap.getDock().getMooring())];
			for (Stop s : main)
			{
				near = Math.min(near, fromDock[index(s.getTarget())]);
			}
			double cost = (back ? 2 * near : near) + trip.length(swap, back) + (swap.getShipwright() != null && docks.containsKey(trip.boat.getPort()) ? FEE : 0);
			if (best == null || cost < best.getCost())
			{
				best = new Choice(swap, trip, cost);
			}
		}
		return best;
	}

	/** Every dock where the player can get this boat. They can release one from a bottle by themselves. There is always one, because anyone can dock at the first shipwrights. */
	private List<Swap> swaps(Boat boat, PlayerState p)
	{
		List<Swap> swaps = new ArrayList<>();
		if (docks.containsKey(boat.getPort()))
		{
			swaps.add(new Swap(docks.get(boat.getPort()), boat, p.getSlot(), null, false));
		}
		Shipwright.open(p, docks).stream().filter(w -> w.getDock() != boat.getPort())
			.forEach(w -> swaps.add(new Swap(docks.get(w.getDock()), boat, p.getSlot(), boat.getPort() == Boat.BOTTLED ? null : w, false)));
		return swaps;
	}

	/** The charts for one of the smaller boats. There are only a few, so every order is tried. */
	private final class Trip
	{
		private final Boat boat;
		private final List<Stop> stops;

		Trip(Boat boat, List<Stop> stops, BooleanSupplier cancelled)
		{
			this.boat = boat;
			this.stops = stops;
			fill(stops.stream().flatMap(s -> Stream.of(s.getTarget(), s.getEnd())).mapToInt(map::nearest), boat.getUnsafe(), cancelled);
		}

		List<Stop> from(WorldPoint start)
		{
			float[] first = row(start, boat.getUnsafe());
			return shortest(s -> first[index(s.getTarget())], null);
		}

		List<Stop> from(Swap swap, boolean back)
		{
			int dock = index(swap.getDock().getMooring());
			return shortest(s -> row(s.getTarget(), boat.getUnsafe())[dock], back ? dock : null);
		}

		double length(Swap swap, boolean back)
		{
			int dock = index(swap.getDock().getMooring());
			return length(from(swap, back), s -> row(s.getTarget(), boat.getUnsafe())[dock], back ? dock : null);
		}

		/** What is saved when nobody has to come back. */
		float back(Swap swap)
		{
			return (float) (length(swap, true) - length(swap, false));
		}

		private double length(List<Stop> order, ToDoubleFunction<Stop> first, Integer back)
		{
			double d = first.applyAsDouble(order.get(0));
			for (int i = 1; i < order.size(); i++)
			{
				d += row(order.get(i - 1).getEnd(), boat.getUnsafe())[index(order.get(i).getTarget())];
			}
			return back == null ? d : d + row(order.get(order.size() - 1).getEnd(), boat.getUnsafe())[back];
		}

		private List<Stop> shortest(ToDoubleFunction<Stop> first, Integer back)
		{
			return Collections2.permutations(stops).stream().min(Comparator.comparingDouble(o -> length(o, first, back))).get();
		}
	}

	/** Distances from here to every place, searched for when they aren't known yet. */
	private float[] row(WorldPoint from, int hazards)
	{
		return known(hazards).computeIfAbsent(map.nearest(from), c -> map.distances(c, places, hazards));
	}

	/** Searches for the distances from several nodes at once. */
	private void fill(IntStream from, int hazards, BooleanSupplier cancelled)
	{
		fill(missing(from, hazards), hazards, cancelled, () -> { });
	}

	private void fill(int[] missing, int hazards, BooleanSupplier cancelled, Runnable each)
	{
		Map<Integer, float[]> known = known(hazards);
		parallel(missing.length, i ->
		{
			known.put(missing[i], map.distances(missing[i], places, hazards));
			each.run();
		}, cancelled);
	}

	private int[] missing(IntStream from, int hazards)
	{
		Map<Integer, float[]> known = known(hazards);
		return from.distinct().filter(c -> !known.containsKey(c)).toArray();
	}

	private Map<Integer, float[]> known(int hazards)
	{
		if (!distances.containsKey(hazards) && distances.size() >= BOATS)
		{
			// the gear of a boat changed
			distances.clear();
		}
		return distances.computeIfAbsent(hazards, h -> new ConcurrentHashMap<>());
	}

	private List<Stop> search(WorldPoint start, List<Stop> stops, int hazards, DrinkPolicy drinks, boolean carryStations, boolean warm, int steps, BooleanSupplier cancelled, IntConsumer percent, Map<Stop, Trip> trips)
	{
		int from = map.nearest(start);
		if (from < 0 || stops.isEmpty())
		{
			return Collections.emptyList();
		}
		float[] first = row(start, hazards);
		List<Stop> reachable = new ArrayList<>();
		for (Stop s : stops)
		{
			if (first[index(s.getTarget())] < SeaMap.UNREACHABLE && first[index(s.getEnd())] < SeaMap.UNREACHABLE)
			{
				reachable.add(s);
			}
		}
		int[] missing = missing(reachable.stream().mapToInt(s -> map.nearest(s.getEnd())), hazards);
		Work work = new Work(percent);
		work.expect((long) missing.length * DISTANCES + steps(steps, reachable.size(), warm));
		fill(missing, hazards, cancelled, () -> work.add(DISTANCES));
		if (cancelled.getAsBoolean() || reachable.isEmpty())
		{
			return Collections.emptyList();
		}
		return new Search(reachable, first, known(hazards), drinks == DrinkPolicy.LAST, carryStations, trips).run(warm, steps, cancelled, work);
	}

	/** Lays the actual course for an ordered list of stops. */
	Route build(WorldPoint start, List<Stop> stops, int hazards)
	{
		return build(start, stops, i -> hazards);
	}

	/** The same, with every leg going around what the boat sailed there can't handle. */
	Route build(WorldPoint start, List<Stop> stops, PlayerState p)
	{
		int[] hazards = new int[stops.size()];
		int now = p.unsafeNow();
		for (int i = 0; i < hazards.length; i++)
		{
			hazards[i] = now;
			if (stops.get(i).isSwitch())
			{
				now = stops.get(i).getSwap().getBoat().getUnsafe();
			}
		}
		return build(start, stops, i -> hazards[i]);
	}

	private Route build(WorldPoint start, List<Stop> stops, IntUnaryOperator hazardsOf)
	{
		Route.Leg[] legs = new Route.Leg[stops.size()];
		parallel(legs.length, i ->
		{
			Stop s = stops.get(i);
			int hazards = hazardsOf.applyAsInt(i);
			List<WorldPoint> path = new ArrayList<>(i == 0 ? map.path(start, s.getTarget(), hazards) : path(stops.get(i - 1).getEnd(), s.getTarget(), hazards));
			if (s.getKind() == Stop.Kind.DUCK)
			{
				path.addAll(path(s.getTarget(), s.getEnd(), hazards));
			}
			legs[i] = new Route.Leg(s, path, tiles(path));
		}, () -> false);
		return new Route(Arrays.asList(legs));
	}

	private static double tiles(List<WorldPoint> path)
	{
		double tiles = 0;
		for (int k = 1; k < path.size(); k++)
		{
			WorldPoint a = path.get(k - 1);
			WorldPoint b = path.get(k);
			tiles += Math.hypot(a.getX() - b.getX(), a.getY() - b.getY());
		}
		return tiles;
	}

	/**
	 * Takes off the part of the first leg that has been sailed. What is left of the best course is still the best, so
	 * this saves looking for it again. Cheap enough for the client thread.
	 *
	 * @return null when the boat is off course, so a new one is needed
	 */
	Route trim(WorldPoint boat, Route route, int hazards)
	{
		Route.Leg leg = route.next();
		Course course = leg.getCourse();
		double x = boat.getX() + 0.5;
		double y = boat.getY() + 0.5;
		Course rest = null;
		if (course != null)
		{
			double along = course.along(x, y);
			// the boat is drawn a bit behind where it is
			rest = course.after(along - BEHIND);
			// for a duck it goes on after the stop
			if (leg.getStop().getKind() != Stop.Kind.DUCK && course.off(x, y) < OFF_COURSE)
			{
				List<WorldPoint> line = new ArrayList<>(course.after(along).points());
				line.set(0, boat);
				return route.withNext(new Route.Leg(leg.getStop(), line, tiles(line), rest));
			}
		}
		List<WorldPoint> path = leg.getPath();
		int ahead = ahead(boat, path, end(leg));
		if (ahead == 0 || !map.isClear(boat, path.get(ahead), hazards))
		{
			return null;
		}
		List<WorldPoint> left = new ArrayList<>(path.size() - ahead + 1);
		left.add(boat);
		left.addAll(path.subList(ahead, path.size()));
		return route.withNext(new Route.Leg(leg.getStop(), left, tiles(left), rest));
	}

	/** Index of the stop in the path of its leg: a duck's leg goes on after the stop, and may come back past the boat. */
	private static int end(Route.Leg leg)
	{
		List<WorldPoint> path = leg.getPath();
		WorldPoint target = leg.getStop().getTarget();
		int end = 0;
		for (int i = 1; i < path.size(); i++)
		{
			if (path.get(i).distanceTo2D(target) < path.get(end).distanceTo2D(target))
			{
				end = i;
			}
		}
		return end;
	}

	/** Index of the next point of the leg for a boat that is somewhere along it, or 0 when it is off course. */
	private static int ahead(WorldPoint boat, List<WorldPoint> path, int end)
	{
		int ahead = 0;
		double closest = OFF_COURSE;
		for (int i = 1; i <= end; i++)
		{
			double d = offLine(boat, path.get(i - 1), path.get(i));
			if (d < closest)
			{
				closest = d;
				ahead = i;
			}
		}
		return ahead;
	}

	/** Redraws only the first leg, for when the boat has left its course. */
	Route from(WorldPoint start, Route route, int hazards)
	{
		if (route.isEmpty())
		{
			return route;
		}
		Route.Leg leg = route.next();
		return route.withNext(build(start, List.of(leg.getStop()), hazards).next().withCourse(leg.getCourse()));
	}

	/** How far a point is from the line between two others. */
	private static double offLine(WorldPoint p, WorldPoint a, WorldPoint b)
	{
		return Line2D.ptSegDist(a.getX(), a.getY(), b.getX(), b.getY(), p.getX(), p.getY());
	}

	private List<WorldPoint> path(WorldPoint a, WorldPoint b, int hazards)
	{
		List<Object> key = Arrays.asList(a, b, hazards);
		List<WorldPoint> path = paths.get(key);
		if (path == null)
		{
			// not with computeIfAbsent, which would make the other threads wait
			path = map.path(a, b, hazards);
			paths.put(key, path);
		}
		return path;
	}

	private int index(WorldPoint p)
	{
		return placeIndex.get(map.nearest(p));
	}

	/** Uses only a few threads so the game stays smooth. */
	private static void parallel(int n, IntConsumer task, BooleanSupplier cancelled)
	{
		int threads = Math.min(n, THREADS);
		if (threads <= 1)
		{
			for (int i = 0; i < n && !cancelled.getAsBoolean(); i++)
			{
				task.accept(i);
			}
			return;
		}
		ExecutorService pool = Executors.newFixedThreadPool(threads, new ThreadFactoryBuilder().setNameFormat("travelling-sailsman-%d").setDaemon(true).build());
		try
		{
			CompletableFuture.allOf(IntStream.range(0, n).mapToObj(i -> CompletableFuture.runAsync(() ->
			{
				if (!cancelled.getAsBoolean())
				{
					task.accept(i);
				}
			}, pool)).toArray(CompletableFuture[]::new)).join();
		}
		finally
		{
			pool.shutdown();
		}
	}

	/** How many steps to search for this many stops. */
	private static long steps(int perStop, int stops, boolean improve)
	{
		return (long) perStop * stops / (improve ? IMPROVE : 1);
	}

	/** The same numbers as from a {@link Random}, for one thread: making it safe for more takes longer than the numbers themselves. */
	private static final class FastRandom extends Random
	{
		private long state;

		FastRandom(long seed)
		{
			super(seed);
		}

		/** Also called by the constructor of {@link Random}. */
		@Override
		public void setSeed(long seed)
		{
			state = (seed ^ 0x5DEECE66DL) & (1L << 48) - 1;
		}

		@Override
		protected int next(int bits)
		{
			state = state * 0x5DEECE66DL + 0xBL & (1L << 48) - 1;
			return (int) (state >>> 48 - bits);
		}
	}

	/** Keeps track of how far a plan is, in search steps. */
	@RequiredArgsConstructor
	private static final class Work
	{
		private final IntConsumer percent;
		private long total;
		private long done;
		private int told;

		/** What is still to be done from here. */
		synchronized void expect(long steps)
		{
			total = done + steps;
		}

		synchronized void add(long steps)
		{
			done += steps;
			// the course still has to be drawn after this
			int now = (int) Math.min(99, 100 * done / total);
			if (now > told)
			{
				told = now;
				percent.accept(now);
			}
		}
	}

	private final class Search
	{
		private static final int NEIGHBOURS = 12;
		private static final double NOT_DRAWN = -1;
		/** Walking a tile takes about as long as sailing this many. */
		private static final float WALK = 1.5f;
		private final List<Stop> stops;
		private final int n;
		private final float[] first;
		/** From one stop to another, at from * n + to. One array is faster to look up in than one for each stop. */
		private final float[] cost;
		private final boolean jumpsLast;
		private final boolean carry;
		private final boolean anyRules;
		/** The stops that can be passed on the way to another one. */
		private final int[] skippable;
		/** Which of them are passed on the way from one stop to another. */
		private final int[][][] passed;
		/** The same on the way from the start. */
		private final int[][] passedFirst;
		/** What it counts for now to leave a passed stop for later. */
		private int passing = PASSING;
		/** What it costs to end at each stop: less than nothing for a trip with another boat, which then doesn't have to come back. */
		private final float[] last;

		Search(List<Stop> stops, float[] fromStart, Map<Integer, float[]> distances, boolean jumpsLast, boolean carry, Map<Stop, Trip> trips)
		{
			this.stops = stops;
			this.jumpsLast = jumpsLast;
			this.carry = carry;
			n = stops.size();
			int[] in = stops.stream().mapToInt(s -> index(s.getTarget())).toArray();
			first = new float[n];
			cost = new float[n * n];
			// the same by where they go to, which is faster for finding what is passed
			float[][] to = new float[n][n];
			last = new float[n];
			boolean rules = false;
			for (int i = 0; i < n; i++)
			{
				last[i] = stops.get(i).isSwitch() ? -trips.get(stops.get(i)).back(stops.get(i).getSwap()) : 0;
				first[i] = fromStart[in[i]] + toBoat(stops.get(i));
				float[] row = distances.get(map.nearest(stops.get(i).getEnd()));
				for (int j = 0; j < n; j++)
				{
					to[j][i] = cost[i * n + j] = row[in[j]] + walk(stops.get(i), stops.get(j));
				}
				rules |= stops.get(i).isJump() || stops.get(i).getKind() == Stop.Kind.COLLECT || stops.get(i).getKind() == Stop.Kind.READING || stops.get(i).getKind() == Stop.Kind.RETURN;
			}
			anyRules = rules;
			// the steps of a weather chart, teleports and other boats have their own reasons to wait
			skippable = IntStream.range(0, n).filter(i -> !stops.get(i).isJump() && (stops.get(i).getKind() == Stop.Kind.CHART || stops.get(i).getKind() == Stop.Kind.DUCK)).toArray();
			passedFirst = passed(-1, first, to);
			passed = new int[n][][];
			parallel(n, i -> passed[i] = passed(i, Arrays.copyOfRange(cost, i * n, (i + 1) * n), to), () -> false);
		}

		/**
		 * @param stop where the legs start, or -1 when that isn't a stop
		 * @param from the costs from there to each stop
		 * @param to   the costs to each stop, from all others
		 */
		private int[][] passed(int stop, float[] from, float[][] to)
		{
			int[][] out = new int[n][];
			int[] found = new int[skippable.length];
			for (int j = 0; j < n; j++)
			{
				int count = 0;
				for (int c : skippable)
				{
					if (c != j && c != stop && from[c] + to[j][c] - from[j] <= PASSING)
					{
						found[count++] = c;
					}
				}
				out[j] = Arrays.copyOf(found, count);
			}
			return out;
		}

		/** The walking between two stops, in sailed tiles: straight on when both are reached from the same landing. */
		private float walk(Stop from, Stop to)
		{
			return from.isOnFoot() && to.isOnFoot() && from.getTarget().equals(to.getTarget())
				? WALK * from.getChart().getLocation().distanceTo2D(to.getChart().getLocation())
				: toBoat(from) + toBoat(to);
		}

		/** Walking one way between the boat and this stop. Coordinates in a cave say nothing about the distance. */
		private float toBoat(Stop s)
		{
			return s.isOnFoot() && !s.getChart().isInCave() ? WALK * s.getChart().getLocation().distanceTo2D(s.getTarget()) : 0;
		}

		List<Stop> run(boolean warm, int perStop, BooleanSupplier cancelled, Work work)
		{
			int[] given = new int[n];
			Arrays.setAll(given, i -> i);
			// a new wish, like saving drinks for the end, can make the old order invalid
			boolean keep = warm && valid(given);
			int[] order = keep ? given : greedy();
			if (n == 2)
			{
				int[] other = {order[1], order[0]};
				order = valid(other) && cost(other, positions(other), 0, 1) < cost(order, positions(order), 0, 1) ? other : order;
			}
			else if (n > 2)
			{
				long steps = steps(perStop, n, keep);
				work.expect(steps);
				int[][] near = neighbours();
				if (!keep)
				{
					// a short route first: looking for both at once from scratch ends up with longer ones
					passing = 0;
					order = anneal(order, near, 60, steps / 2, cancelled, work);
					steps -= steps / 2;
					passing = PASSING;
				}
				order = anneal(order, near, 8, steps, cancelled, work);
			}
			List<Stop> out = new ArrayList<>();
			for (int i : order)
			{
				out.add(stops.get(i));
			}
			return out;
		}

		private boolean sameChart(Stop a, Stop b)
		{
			return !a.isSwitch() && a.getChart() == b.getChart();
		}

		/** Nearest next, finishing a weather chart once started. */
		private int[] greedy()
		{
			int[] order = new int[n];
			boolean[] used = new boolean[n];
			int[] before = new int[n];
			for (int i = 0; i < n; i++)
			{
				before[i] = i - 1;
				while (before[i] >= 0 && !sameChart(stops.get(before[i]), stops.get(i)))
				{
					before[i]--;
				}
			}
			for (int k = 0; k < n; k++)
			{
				int best = -1;
				double bestCost = Double.MAX_VALUE;
				for (int i = 0; i < n; i++)
				{
					// stops of one chart are listed in working order
					if (used[i] || before[i] >= 0 && !used[before[i]])
					{
						continue;
					}
					Stop s = stops.get(i);
					Stop previous = k == 0 ? null : stops.get(order[k - 1]);
					double c = k == 0 ? first[i] : cost[order[k - 1] * n + i];
					boolean continues = previous != null && sameChart(previous, s);
					boolean inProgress = s.getKind() == Stop.Kind.READING || s.getKind() == Stop.Kind.RETURN;
					if (continues || k == 0 && inProgress)
					{
						c -= 1e9;
					}
					else if (inProgress)
					{
						c += 1e9;
					}
					if (jumpsLast && s.isJump())
					{
						c += 1e8;
					}
					if (c < bestCost)
					{
						bestCost = c;
						best = i;
					}
				}
				used[best] = true;
				order[k] = best;
			}
			return order;
		}

		private int[] anneal(int[] initial, int[][] near, double hot, long steps, BooleanSupplier cancelled, Work work)
		{
			Random random = new FastRandom(n);
			int[] current = initial.clone();
			int[] next = initial.clone();
			int[] best = initial.clone();
			int[] position = positions(current);
			int[] nextPosition = position.clone();
			double delta = 0;
			double bestDelta = 0;
			double temperature = hot;
			for (long step = 0; step < steps; step++)
			{
				if ((step & 255) == 0)
				{
					if (cancelled.getAsBoolean())
					{
						return best;
					}
					temperature = hot * Math.pow(0.5 / hot, (double) step / steps);
					work.add(Math.min(256, steps - step));
				}
				int p = random.nextInt(n);
				int[] options = near[current[p]];
				int q = position[options[(int) (random.nextDouble() * random.nextDouble() * options.length)]];
				int lo;
				int hi;
				if (random.nextInt(3) == 0)
				{
					// reverse a stretch
					lo = Math.min(p, q);
					hi = Math.max(p, q);
					if (random.nextInt(8) == 0)
					{
						hi = n - 1;
					}
					else if (random.nextBoolean())
					{
						lo++;
					}
					else
					{
						hi--;
					}
					for (int i = lo; i <= hi; i++)
					{
						next[i] = current[lo + hi - i];
					}
				}
				else
				{
					// move a few stops next to another one
					int length = 1 + random.nextInt(random.nextInt(4) == 0 ? 30 : 4);
					int e = p + length - 1;
					if (e >= n || q >= p && q <= e)
					{
						continue;
					}
					boolean flip = random.nextInt(3) == 0;
					boolean after = random.nextBoolean();
					int to = q > e ? (after ? q : q - 1) : (after ? q + 1 : q);
					if (q > e ? to <= e : to >= p)
					{
						continue;
					}
					lo = Math.min(p, to);
					hi = Math.max(e, to);
					int w = lo;
					for (int i = e + 1; i <= to; i++)
					{
						next[w++] = current[i];
					}
					for (int i = 0; i < length; i++)
					{
						next[w++] = current[flip ? e - i : p + i];
					}
					for (int i = to; i < p; i++)
					{
						next[w++] = current[i];
					}
				}
				if (lo >= hi)
				{
					copy(current, next, lo, hi);
					continue;
				}
				// what the new order passes can only make it worse, so most of them can be turned down without looking at that
				double sailing = sailing(next, lo, hi);
				double now = cost(current, position, lo, hi);
				double change = sailing - now;
				// only drawn for worse orders, as one more or less would change all that come after it
				double luck = change > 0 ? random.nextDouble() : NOT_DRAWN;
				boolean better = accept(change, luck, temperature);
				boolean looked = better && passing > 0;
				if (looked)
				{
					for (int i = lo; i <= hi; i++)
					{
						nextPosition[next[i]] = i;
					}
					change = withPassed(sailing, next, nextPosition, lo, hi) - now;
					luck = change > 0 && luck == NOT_DRAWN ? random.nextDouble() : luck;
					better = accept(change, luck, temperature);
				}
				if (better && valid(next))
				{
					copy(next, current, lo, hi);
					for (int i = lo; i <= hi; i++)
					{
						position[current[i]] = i;
					}
					delta += change;
					if (delta < bestDelta - 1e-3)
					{
						bestDelta = delta;
						System.arraycopy(current, 0, best, 0, n);
					}
				}
				else
				{
					copy(current, next, lo, hi);
					if (looked)
					{
						for (int i = lo; i <= hi; i++)
						{
							nextPosition[current[i]] = i;
						}
					}
				}
			}
			return best;
		}

		/** Better orders always, and worse ones with some luck. */
		private boolean accept(double change, double luck, double temperature)
		{
			return luck == NOT_DRAWN || luck < Math.exp(-change / temperature);
		}

		/** Where each stop is in the order. */
		private int[] positions(int[] order)
		{
			int[] position = new int[n];
			for (int i = 0; i < n; i++)
			{
				position[order[i]] = i;
			}
			return position;
		}

		private void copy(int[] from, int[] to, int lo, int hi)
		{
			if (hi >= lo)
			{
				System.arraycopy(from, lo, to, lo, hi - lo + 1);
			}
		}

		private int[][] neighbours()
		{
			int[][] near = new int[n][];
			for (int i = 0; i < n; i++)
			{
				int k = i;
				near[i] = java.util.stream.IntStream.range(0, n).filter(j -> j != k).boxed()
					.sorted(java.util.Comparator.comparingDouble(j -> Math.min(cost[k * n + j], cost[j * n + k])))
					.limit(NEIGHBOURS).mapToInt(Integer::intValue).toArray();
			}
			return near;
		}

		/** Cost of all legs touching positions lo to hi. Shuffling those stops changes nothing for the other legs. */
		private double cost(int[] order, int[] position, int lo, int hi)
		{
			return withPassed(sailing(order, lo, hi), order, position, lo, hi);
		}

		/** Like {@link #cost}, without what those legs pass. */
		private double sailing(int[] order, int lo, int hi)
		{
			double c = (lo == 0 ? first[order[0]] : 0) + (hi == n - 1 ? last[order[hi]] : 0);
			int until = Math.min(hi + 1, n - 1);
			for (int i = Math.max(1, lo), before = order[i - 1]; i <= until; i++)
			{
				int now = order[i];
				c += cost[before * n + now];
				before = now;
			}
			return c;
		}

		/** Adds what the legs touching positions lo to hi pass to what it costs to sail them. */
		private double withPassed(double sailing, int[] order, int[] position, int lo, int hi)
		{
			if (passing == 0)
			{
				return sailing;
			}
			double c = sailing + (lo == 0 ? left(passedFirst[order[0]], position, 0) : 0);
			int until = Math.min(hi + 1, n - 1);
			for (int i = Math.max(1, lo), before = order[i - 1]; i <= until; i++)
			{
				int now = order[i];
				c += left(passed[before][now], position, i);
				before = now;
			}
			return c;
		}

		/** What it counts for to pass these stops on the way to this position, and leave those that come later. */
		private int left(int[] passed, int[] position, int at)
		{
			int left = 0;
			for (int c : passed)
			{
				left += position[c] > at ? passing : 0;
			}
			return left;
		}

		/** One weather station at a time, used in order and never carried through a teleport. */
		private boolean valid(int[] order)
		{
			if (!anyRules)
			{
				return true;
			}
			Chart station = inProgress();
			int step = station == null ? 0 : hasReading(station) ? 1 : 2;
			boolean jumped = false;
			for (int i : order)
			{
				Stop s = stops.get(i);
				if (s.isJump())
				{
					if (station != null)
					{
						return false;
					}
					jumped = true;
					continue;
				}
				if (jumped && jumpsLast)
				{
					return false;
				}
				int stage = s.getKind() == Stop.Kind.COLLECT ? 0 : s.getKind() == Stop.Kind.READING ? 1 : s.getKind() == Stop.Kind.RETURN ? 2 : -1;
				if (stage < 0)
				{
					if (station != null && !carry)
					{
						return false;
					}
				}
				else if (stage == 0)
				{
					if (station != null)
					{
						return false;
					}
					station = s.getChart();
					step = 1;
				}
				else
				{
					if (s.getChart() != station || stage != step)
					{
						return false;
					}
					step++;
					station = stage == 2 ? null : station;
				}
			}
			return true;
		}

		/** The weather chart whose station is already on board, if any. */
		private Chart inProgress()
		{
			if (started == null)
			{
				started = new Chart[1];
				for (Stop s : stops)
				{
					if (s.getKind() == Stop.Kind.RETURN && stops.stream().noneMatch(o -> o.getChart() == s.getChart() && o.getKind() == Stop.Kind.COLLECT))
					{
						started[0] = s.getChart();
					}
				}
			}
			return started[0];
		}

		private boolean hasReading(Chart c)
		{
			return stops.stream().anyMatch(o -> o.getChart() == c && o.getKind() == Stop.Kind.READING);
		}

		private Chart[] started;
	}
}
