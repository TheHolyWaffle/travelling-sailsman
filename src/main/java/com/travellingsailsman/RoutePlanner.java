package com.travellingsailsman;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
	private final SeaMap map;
	/** Every place a route can visit, so distances only have to be computed once per place. */
	private final int[] places;
	private final Map<Integer, Integer> placeIndex = new HashMap<>();
	private final Map<Integer, float[]> distances = new ConcurrentHashMap<>();
	private final Map<List<Object>, List<WorldPoint>> paths = Collections.synchronizedMap(new LinkedHashMap<List<Object>, List<WorldPoint>>()
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<List<Object>, List<WorldPoint>> eldest)
		{
			return size() > 2000;
		}
	});
	private int cachedHazards = -1;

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
		if (hazards != cachedHazards)
		{
			distances.clear();
			paths.clear();
			cachedHazards = hazards;
		}
		int from = map.nearest(start);
		if (from < 0 || stops.isEmpty())
		{
			return Collections.emptyList();
		}
		float[] first = map.distances(from, places, hazards);
		List<Stop> reachable = new ArrayList<>();
		for (Stop s : stops)
		{
			if (first[index(s.getTarget())] < SeaMap.UNREACHABLE && first[index(s.getEnd())] < SeaMap.UNREACHABLE)
			{
				reachable.add(s);
			}
		}
		int[] missing = reachable.stream().mapToInt(s -> places[index(s.getEnd())]).distinct().filter(c -> !distances.containsKey(c)).toArray();
		parallel(missing.length, i -> distances.put(missing[i], map.distances(missing[i], places, hazards)), cancelled);
		if (cancelled.getAsBoolean() || reachable.isEmpty())
		{
			return Collections.emptyList();
		}
		return new Search(reachable, first, drinks == DrinkPolicy.LAST, carryStations).run(warm, millis, cancelled);
	}

	/** Lays the actual course for an ordered list of stops. */
	Route build(WorldPoint start, List<Stop> stops, int hazards)
	{
		Route.Leg[] legs = new Route.Leg[stops.size()];
		parallel(legs.length, i ->
		{
			Stop s = stops.get(i);
			List<WorldPoint> path = new ArrayList<>(i == 0 ? map.path(start, s.getTarget(), hazards) : path(stops.get(i - 1).getEnd(), s.getTarget(), hazards));
			if (s.getKind() == Stop.Kind.DUCK)
			{
				path.addAll(path(s.getTarget(), s.getEnd(), hazards));
			}
			double tiles = 0;
			for (int k = 1; k < path.size(); k++)
			{
				WorldPoint a = path.get(k - 1);
				WorldPoint b = path.get(k);
				tiles += Math.hypot(a.getX() - b.getX(), a.getY() - b.getY());
			}
			legs[i] = new Route.Leg(s, path, tiles);
		}, () -> false);
		return new Route(Collections.unmodifiableList(Arrays.asList(legs)));
	}

	/** Redraws only the first leg, for when the boat has moved. */
	Route from(WorldPoint start, Route route, int hazards)
	{
		if (route.isEmpty())
		{
			return route;
		}
		List<Route.Leg> legs = new ArrayList<>(route.getLegs());
		legs.set(0, build(start, List.of(legs.get(0).getStop()), hazards).next());
		return new Route(Collections.unmodifiableList(legs));
	}

	/** The point to steer for: the stop itself, or the nearest water if it is on land. */
	WorldPoint approach(WorldPoint p)
	{
		return map.isSea(p.getX(), p.getY()) ? p : map.point(map.nearest(p));
	}

	private List<WorldPoint> path(WorldPoint a, WorldPoint b, int hazards)
	{
		return paths.computeIfAbsent(Arrays.asList(a, b, hazards), k -> map.path(a, b, hazards));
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

		Search(List<Stop> stops, float[] fromStart, boolean jumpsLast, boolean carry)
		{
			this.stops = stops;
			this.jumpsLast = jumpsLast;
			this.carry = carry;
			n = stops.size();
			int[] in = stops.stream().mapToInt(s -> index(s.getTarget())).toArray();
			first = new float[n];
			cost = new float[n][n];
			boolean rules = false;
			for (int i = 0; i < n; i++)
			{
				first[i] = fromStart[in[i]] + toBoat(stops.get(i));
				float[] row = distances.get(places[index(stops.get(i).getEnd())]);
				for (int j = 0; j < n; j++)
				{
					cost[i][j] = row[in[j]] + walk(stops.get(i), stops.get(j));
				}
				rules |= stops.get(i).isJump() || stops.get(i).getChart().getType() == ChartType.WEATHER;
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
			if (n > 2)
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

		/** Nearest next, finishing a weather chart once started. */
		private int[] greedy()
		{
			int[] order = new int[n];
			boolean[] used = new boolean[n];
			int[] before = new int[n];
			for (int i = 0; i < n; i++)
			{
				before[i] = i - 1;
				while (before[i] >= 0 && stops.get(before[i]).getChart() != stops.get(i).getChart())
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
					boolean continues = previous != null && previous.getChart() == s.getChart();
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
			return c;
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
