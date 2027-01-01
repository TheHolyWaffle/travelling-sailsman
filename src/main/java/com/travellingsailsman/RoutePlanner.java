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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/**
 * Finds a short order to visit all stops in, using real sailing distances.
 *
 * <p>This is an open travelling salesman problem with a few twists: a duck starts in one place and ends in another, some
 * drinks send the boat to a port, and a weather station has to be collected, used and returned in that order. All of
 * them are handled by simulated annealing over the visiting order. Turning is left out on purpose: boats keep their
 * speed in a turn, so it hardly changes which order is best.
 */
class RoutePlanner
{
	/** Having a shipwright bring a docked boat over costs money, so it has to save this many tiles. */
	private static final int FEE = 300;
	/** For how many different boats distances are kept. */
	private static final int BOATS = 5;

	/** Further from the line than this many tiles, the boat is off course. */
	private static final int OFF_COURSE = 8;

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
			Drink d = c.getDrink();
			if (d != null && d.movesBoat())
			{
				points.add(new WorldPoint(d.getPortX(), d.getPortY(), 0));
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

	/**
	 * @param stops   the stops of each chart in working order; when warm, the current route order to improve on
	 * @param warm    keep close to the given order instead of starting over
	 * @param millis  how long to search
	 * @return the stops in visiting order; stops that can't be reached by water are left out
	 */
	List<Stop> order(WorldPoint start, List<Stop> stops, int hazards, DrinkPolicy drinks, boolean carryStations, boolean warm, int millis, BooleanSupplier cancelled)
	{
		return order(start, stops, hazards, drinks, carryStations, warm, millis, cancelled, Map.of());
	}

	/**
	 * The same for a player who may own smaller boats. The charts for such a boat are done in one trip: dock, change boats,
	 * chart them, and come back for the main boat unless nothing is left for it. The search places the trip as if it
	 * were a single stop.
	 *
	 * @param stops without stops to change boats; those are added here
	 */
	List<Stop> order(WorldPoint start, List<Stop> stops, PlayerState p, DrinkPolicy drinks, boolean carryStations, boolean warm, int millis, BooleanSupplier cancelled)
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
			out.addAll(order(then, rest, p.toBuilder().away(null).build(), drinks, carryStations, warm, millis, cancelled));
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
		List<Stop> order = order(start, main, p.getUnsafe(), drinks, carryStations, warm, millis, cancelled, trips);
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
			Shipwright.open(p).stream().mapToInt(Shipwright::getDock)).map(d -> map.nearest(docks.get(d).getMooring()))), p.getUnsafe(), cancelled);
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

	/** Every dock where the player can get this boat. There is always one, because anyone can dock at the first shipwrights. */
	private List<Swap> swaps(Boat boat, PlayerState p)
	{
		List<Swap> swaps = new ArrayList<>();
		if (docks.containsKey(boat.getPort()))
		{
			swaps.add(new Swap(docks.get(boat.getPort()), boat, p.getSlot(), null, false));
		}
		Shipwright.open(p).stream().filter(w -> w.getDock() != boat.getPort())
			.forEach(w -> swaps.add(new Swap(docks.get(w.getDock()), boat, p.getSlot(), w, false)));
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
		Map<Integer, float[]> known = known(hazards);
		int[] missing = from.distinct().filter(c -> !known.containsKey(c)).toArray();
		parallel(missing.length, i -> known.put(missing[i], map.distances(missing[i], places, hazards)), cancelled);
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

	private List<Stop> order(WorldPoint start, List<Stop> stops, int hazards, DrinkPolicy drinks, boolean carryStations, boolean warm, int millis, BooleanSupplier cancelled, Map<Stop, Trip> trips)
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
		fill(reachable.stream().mapToInt(s -> places[index(s.getEnd())]), hazards, cancelled);
		if (cancelled.getAsBoolean() || reachable.isEmpty())
		{
			return Collections.emptyList();
		}
		return new Search(reachable, first, known(hazards), drinks == DrinkPolicy.LAST, carryStations, trips).run(warm, millis, cancelled);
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
		return new Route(Collections.unmodifiableList(Arrays.asList(legs)));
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
		List<WorldPoint> path = leg.getPath();
		// a duck's leg goes on after the stop, and may come back past the boat
		int stop = 0;
		for (int i = 1; i < path.size(); i++)
		{
			if (path.get(i).distanceTo2D(leg.getStop().getTarget()) < path.get(stop).distanceTo2D(leg.getStop().getTarget()))
			{
				stop = i;
			}
		}
		int ahead = 0;
		double closest = OFF_COURSE;
		for (int i = 1; i <= stop; i++)
		{
			WorldPoint a = path.get(i - 1);
			WorldPoint b = path.get(i);
			double d = Line2D.ptSegDist(a.getX(), a.getY(), b.getX(), b.getY(), boat.getX(), boat.getY());
			if (d < closest)
			{
				closest = d;
				ahead = i;
			}
		}
		if (ahead == 0 || !map.isClear(boat, path.get(ahead), hazards))
		{
			return null;
		}
		List<WorldPoint> left = new ArrayList<>(path.size() - ahead + 1);
		left.add(boat);
		left.addAll(path.subList(ahead, path.size()));
		return route.withNext(new Route.Leg(leg.getStop(), left, tiles(left)));
	}

	/** Redraws only the first leg, for when the boat has left its course. */
	Route from(WorldPoint start, Route route, int hazards)
	{
		if (route.isEmpty())
		{
			return route;
		}
		return route.withNext(build(start, List.of(route.next().getStop()), hazards).next());
	}

	/** The point to steer for: the stop itself, or the nearest water if it is on land. */
	WorldPoint approach(WorldPoint p)
	{
		return map.isSea(p.getX(), p.getY()) ? p : map.point(map.nearest(p));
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

	/** Uses at most half of the processor so the game stays smooth. */
	private static void parallel(int n, IntConsumer task, BooleanSupplier cancelled)
	{
		int threads = Math.min(n, Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors() / 2)));
		if (threads <= 1)
		{
			for (int i = 0; i < n && !cancelled.getAsBoolean(); i++)
			{
				task.accept(i);
			}
			return;
		}
		ExecutorService pool = Executors.newFixedThreadPool(threads, new ThreadFactoryBuilder().setNameFormat("travelling-sailsman-%d").setDaemon(true).build());
		List<java.util.concurrent.Future<?>> work = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			int k = i;
			work.add(pool.submit(() ->
			{
				if (!cancelled.getAsBoolean())
				{
					task.accept(k);
				}
			}));
		}
		pool.shutdown();
		try
		{
			for (java.util.concurrent.Future<?> f : work)
			{
				f.get();
			}
			pool.awaitTermination(1, TimeUnit.SECONDS);
		}
		catch (InterruptedException e)
		{
			pool.shutdownNow();
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Route planning interrupted", e);
		}
		catch (java.util.concurrent.ExecutionException e)
		{
			pool.shutdownNow();
			throw new IllegalStateException(e.getCause());
		}
	}

	private final class Search
	{
		private static final int NEIGHBOURS = 12;
		/** Walking a tile takes about as long as sailing this many. */
		private static final float WALK = 1.5f;
		private final List<Stop> stops;
		private final int n;
		private final float[] first;
		private final float[][] cost;
		private final boolean jumpsLast;
		private final boolean carry;
		private final boolean anyRules;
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
			cost = new float[n][n];
			last = new float[n];
			boolean rules = false;
			for (int i = 0; i < n; i++)
			{
				last[i] = stops.get(i).isSwitch() ? -trips.get(stops.get(i)).back(stops.get(i).getSwap()) : 0;
				first[i] = fromStart[in[i]] + toBoat(stops.get(i));
				float[] row = distances.get(places[index(stops.get(i).getEnd())]);
				for (int j = 0; j < n; j++)
				{
					cost[i][j] = row[in[j]] + walk(stops.get(i), stops.get(j));
				}
				rules |= stops.get(i).isJump() || stops.get(i).getKind() == Stop.Kind.COLLECT || stops.get(i).getKind() == Stop.Kind.READING || stops.get(i).getKind() == Stop.Kind.RETURN;
			}
			anyRules = rules;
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

		List<Stop> run(boolean warm, int millis, BooleanSupplier cancelled)
		{
			int[] given = new int[n];
			Arrays.setAll(given, i -> i);
			// a new wish, like saving drinks for the end, can make the old order invalid
			boolean keep = warm && valid(given);
			int[] order = keep ? given : greedy();
			if (n == 2)
			{
				int[] other = {order[1], order[0]};
				order = valid(other) && cost(other, 0, 1) < cost(order, 0, 1) ? other : order;
			}
			else if (n > 2)
			{
				order = anneal(order, keep ? 8 : 60, millis, cancelled);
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
					double c = k == 0 ? first[i] : cost[order[k - 1]][i];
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

		private int[] anneal(int[] initial, double hot, int millis, BooleanSupplier cancelled)
		{
			Random random = new Random(n);
			int[][] near = neighbours();
			int[] current = initial.clone();
			int[] next = initial.clone();
			int[] best = initial.clone();
			int[] position = new int[n];
			for (int i = 0; i < n; i++)
			{
				position[current[i]] = i;
			}
			double delta = 0;
			double bestDelta = 0;
			double temperature = hot;
			long begin = System.nanoTime();
			for (long round = 0; ; round++)
			{
				if ((round & 255) == 0)
				{
					double progress = (System.nanoTime() - begin) / (millis * 1e6);
					if (progress >= 1 || cancelled.getAsBoolean())
					{
						return best;
					}
					temperature = hot * Math.pow(0.5 / hot, progress);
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
				double change = cost(next, lo, hi) - cost(current, lo, hi);
				if ((change <= 0 || random.nextDouble() < Math.exp(-change / temperature)) && valid(next))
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
				}
			}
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
					.sorted(java.util.Comparator.comparingDouble(j -> Math.min(cost[k][j], cost[j][k])))
					.limit(NEIGHBOURS).mapToInt(Integer::intValue).toArray();
			}
			return near;
		}

		/** Cost of all legs touching positions lo to hi. */
		private double cost(int[] order, int lo, int hi)
		{
			double c = lo == 0 ? first[order[0]] : 0;
			for (int i = Math.max(1, lo); i <= Math.min(hi + 1, n - 1); i++)
			{
				c += cost[order[i - 1]][order[i]];
			}
			return hi == n - 1 ? c + last[order[hi]] : c;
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
