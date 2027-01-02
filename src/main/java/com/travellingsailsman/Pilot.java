package com.travellingsailsman;

import static com.travellingsailsman.SeaGraph.DX;
import static com.travellingsailsman.SeaGraph.DY;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/**
 * Turns the legs of a route into lines that a boat can really sail. It moves a boat tick by tick like the game does: one of
 * 16 headings at a time, turning one heading further each tick while it sails on, and with room for all of the boat. Of all
 * the ways that are left it takes the shortest that isn't fiddly: few turns, and not along the shore.
 */
@RequiredArgsConstructor
class Pilot
{
	/** How far to stay within the leg the planner drew, in tiles, and when there is no room for the boat there. */
	private static final int WIDE = 24;
	private static final int WIDER = 72;
	/** How much of the route to do at once: this many tiles or legs. */
	private static final int AHEAD = 150;
	private static final int LEGS = 5;
	/** Room around the boat, in tiles, and when there is no way with that. */
	private static final double MARGIN = 0.25;
	private static final double TIGHT = -0.02;
	/** What each of these counts for, in tiles. */
	private static final float TURN = 8;
	private static final float TURN_MORE = 0.3f;
	/** How much worse each way to move is than sailing on: slower, turning on the spot, and backwards. */
	private static final float[] EFFORT = {1, 2, 5, 4};
	/** Any boat can go this slow, in tiles per tick. */
	private static final double SLOWEST = 1;
	/** How much worse another line has to be than the one the player is following already. */
	private static final float CHANGE = 1.06f;
	private static final int NEAR_LINE = 3;
	/** How much worse water is by how close to land it brings the side of the boat: touching it, a tile away, and so on. */
	private static final float[] SHORE = {2.5f, 1.8f, 1.4f, 1.2f, 1.1f};
	/** The player doesn't stand where the boat turns, so get this much closer to a chart than it can be reached from. */
	private static final int ON_DECK = 3;
	private static final double CLOSE = 1.5;
	/** How much further from a place than asked a line may end, when the boat doesn't get any closer. In tiles. */
	private static final double SHORT = 8;
	/** That it's not worth looking any further for. */
	private static final double NEAR = 4.5;
	/** How close to a mooring a boat can dock. */
	private static final double DOCKING = 3;
	/** After looking at this many places it pays off to check whether the boat can get there at all. */
	private static final int MANY = 1 << 15;
	/** How far from a place the water may start. */
	private static final int SHORE_AWAY = 30;
	private static final int AFLOAT = 8;

	/** Where a boat is and which way it faces. */
	@Value
	static class Pose
	{
		double x;
		double y;
		int heading;

		/** In the middle of a tile, facing anywhere. */
		static Pose at(WorldPoint p)
		{
			return new Pose(p.getX() + 0.5, p.getY() + 0.5, 0);
		}

		WorldPoint tile()
		{
			return new WorldPoint((int) Math.floor(x), (int) Math.floor(y), 0);
		}
	}

	/** What a line is for. */
	@Value
	static class Sailing
	{
		Hull hull;
		/** In tiles per tick. */
		double speed;
		/** What to stay away from, see {@link Boat#getUnsafe}. */
		int hazards;

		/** After changing to this boat. How fast it is isn't known before the player sails it. */
		Sailing with(Boat boat)
		{
			return new Sailing(Hull.of(boat.getSize()), speed, boat.getUnsafe());
		}
	}

	/** Anywhere close enough to a place. */
	@Value
	private static class Goal
	{
		double x;
		double y;
		/** Half the size of what is there. */
		double halfWidth;
		double halfHeight;
		double range;

		static Goal of(WorldPoint p, double range)
		{
			return new Goal(p.getX() + 0.5, p.getY() + 0.5, 0, 0, Math.max(CLOSE, range));
		}

		double distance(double px, double py)
		{
			return Math.hypot(Math.max(0, Math.abs(px - x) - halfWidth), Math.max(0, Math.abs(py - y) - halfHeight));
		}
	}

	private final Water water;
	private final SeaMap map;
	private final ChartData data;

	/**
	 * Gives the next few legs a course. Each goes on where the one before it ended.
	 *
	 * @param from where the boat is, for a new line from there that returns to the old one as soon as it can; null to
	 *             only add to the line there is
	 * @param how  with the boat the player is on now
	 */
	Route chart(Route route, Pose from, Sailing how, BooleanSupplier cancelled)
	{
		List<Route.Leg> legs = new ArrayList<>(route.getLegs());
		Pose at = from;
		int drawn = 0;
		double length = 0;
		// the line that is replaced, up to where the new one is
		Course before = null;
		for (int i = 0; i < legs.size(); i++)
		{
			Route.Leg leg = legs.get(i);
			Course course = leg.getCourse();
			if (before != null && course != null && course.goesOnFrom(at, before))
			{
				break;
			}
			if (from != null || course == null)
			{
				boolean enough = drawn == LEGS || length > AHEAD;
				course = at == null || enough ? null : course(at, leg, how, cancelled);
				if (course == null)
				{
					// what comes after this was for another line
					legs.subList(i, legs.size()).replaceAll(l -> l.withCourse(null));
					break;
				}
				legs.set(i, leg.withCourse(course));
				before = from == null ? null : leg.getCourse();
				drawn++;
				length += course.length();
			}
			Stop stop = leg.getStop();
			at = stop.isSwitch() || stop.isJump() ? Pose.at(stop.getEnd()) : course.end();
			how = stop.isSwitch() ? how.with(stop.getSwap().getBoat()) : how;
		}
		return new Route(legs);
	}

	/** Whether there are legs that have no course yet. */
	static boolean isShort(Route route)
	{
		return route.getLegs().stream().anyMatch(l -> l.getCourse() == null);
	}

	private Course course(Pose from, Route.Leg leg, Sailing how, BooleanSupplier cancelled)
	{
		if (leg.getPath().isEmpty())
		{
			return new Course(new double[]{from.getX()}, new double[]{from.getY()}, from.getHeading());
		}
		Pose start = afloat(from);
		List<WorldPoint> guide = new ArrayList<>(leg.getPath());
		guide.add(0, start.tile());
		Stop stop = leg.getStop();
		WorldPoint end = guide.get(guide.size() - 1);
		Goal goal = goal(stop);
		if (goal.distance(end.getX(), end.getY()) > SHORE_AWAY && stop.getKind() != Stop.Kind.DUCK)
		{
			// on land, so as close as the planner gets
			goal = Goal.of(end, ON_DECK);
		}
		Course course = sail(start, guide, goal, how, leg.getCourse(), cancelled);
		if (course != null && stop.getKind() == Stop.Kind.DUCK)
		{
			Course follow = sail(course.end(), guide, Goal.of(stop.getEnd(), Reach.DUCK_END - ON_DECK), how, leg.getCourse(), cancelled);
			course = follow == null ? course : course.then(follow);
		}
		// where the boat doesn't fit, as far as we know, the planner's line is better than none
		return course != null || cancelled.getAsBoolean() ? course : Course.straight(guide);
	}

	/**
	 * Looks close to the planner's line first, then more precisely, and then further away. The planner doesn't know how
	 * wide the boat is, so when it still doesn't fit this asks the map for another way that is wide enough.
	 */
	private Course sail(Pose from, List<WorldPoint> guide, Goal goal, Sailing how, Course current, BooleanSupplier cancelled)
	{
		Search closest = null;
		for (int attempt = 0; attempt < 4 && !cancelled.getAsBoolean(); attempt++)
		{
			if (attempt == 3)
			{
				guide = map.path(guide.get(0), guide.get(guide.size() - 1), how.getHazards(), (int) Math.ceil(how.getHull().getWidth() / 2));
				if (guide.isEmpty())
				{
					break;
				}
			}
			Search search = new Search(from, guide, goal, how, current, attempt);
			search.run(cancelled);
			if (search.course != null && search.missing <= NEAR)
			{
				return search.course;
			}
			closest = search.course != null && (closest == null || search.missing < closest.missing) ? search : closest;
		}
		return closest != null && closest.missing <= SHORT ? closest.course : null;
	}

	/** The nearest water to where a boat is: next to a pier the map isn't exact enough. */
	private Pose afloat(Pose p)
	{
		Pose best = p;
		double least = water.isOpen((int) Math.floor(p.getX()), (int) Math.floor(p.getY())) ? 0 : Double.MAX_VALUE;
		for (int dx = -AFLOAT; dx <= AFLOAT && least > 0; dx++)
		{
			for (int dy = -AFLOAT; dy <= AFLOAT; dy++)
			{
				int x = (int) Math.floor(p.getX()) + dx;
				int y = (int) Math.floor(p.getY()) + dy;
				double d = Math.hypot(x + 0.5 - p.getX(), y + 0.5 - p.getY());
				if (d < least && map.isSea(x, y) && water.isOpen(x, y))
				{
					least = d;
					best = new Pose(x + 0.5, y + 0.5, p.getHeading());
				}
			}
		}
		return best;
	}

	private Goal goal(Stop stop)
	{
		if (stop.isSwitch() || stop.isOnFoot())
		{
			Dock dock = data.dockFor(stop);
			return Goal.of(dock == null ? stop.getTarget() : dock.getMooring(), DOCKING);
		}
		if (stop.isSpot())
		{
			return Goal.of(stop.getTarget(), Reach.of(stop) - ON_DECK);
		}
		Chart c = stop.getChart();
		return new Goal(c.getLocation().getX() + c.getWidth() / 2.0, c.getLocation().getY() + c.getHeight() / 2.0, c.getWidth() / 2.0, c.getHeight() / 2.0,
			Math.max(CLOSE, Reach.of(c) - ON_DECK));
	}

	/** What a boat can be doing in one place: each heading, sailing straight on or turning to either side. */
	private static final int STATES = Hull.HEADINGS * 3;

	/** What is known so far about being in one place, for each of those. */
	private static final class Visit
	{
		final float[] cost = new float[STATES];
		/** The state before, or -1 for where the line starts. */
		final int[] parent = new int[STATES];
		final byte[] within = new byte[STATES];
		final boolean[] done = new boolean[STATES];

		Visit()
		{
			Arrays.fill(cost, Float.MAX_VALUE);
		}
	}

	/** Looks for one line: A* over where the boat is, which way it sails, and whether it is turning. */
	private final class Search
	{
		private static final int STILL = 2;
		private static final int BACK = 3;

		private final Pose from;
		private final Goal goal;
		private final List<WorldPoint> line;
		private final int wide;
		/** What the boat does in a tick: for each way to move, by heading and in quarter tiles. */
		private final int[][][] steps = new int[EFFORT.length][Hull.HEADINGS][];
		/** How far that is in tiles. */
		private final double[][] lengths = new double[EFFORT.length][Hull.HEADINGS];
		/** By heading, in half steps: the one in between is for turning. The furthest points first. */
		private final double[][] hull = new double[Hull.HEADINGS * 2][];
		private final int reach;
		/** The south-western corner of the tiles that are looked at. */
		private final int x0;
		private final int y0;
		private final int w;
		private final int h;
		/** The start in whole quarter tiles, and what is left of it. */
		private final int startX;
		private final int startY;
		private final double restX;
		private final double restY;
		/** The tiles the line can go over are numbered, to keep what there is to remember small. */
		private final int[] number;
		private final int[] tile;
		/** Where the boat can be: once per tile, or 16 times where there is little room. The first of each tile, and the tile of each. */
		private final int[] place;
		private final int[] tileOf;
		/** By place, null where the boat hasn't been: most of them, so this saves a lot of memory. */
		private final Visit[] visits;
		/** How many tiles of open water there are on every side, up to a few more than the boat can need. */
		private final byte[] room;
		private final float[] toll;
		/** About how far it still is from each tile, never more than it really is. */
		private final float[] left;
		private final boolean[] arrived;
		/** How far each tile is from the goal. */
		private final double[] away;
		/** Where the boat was found to have room, by place in quarter tiles and half heading, and where that was looked up. */
		private final BitSet free = new BitSet();
		private final BitSet known = new BitSet();
		/** The line that was found, and how many tiles further from the goal than asked it ends. */
		private Course course;
		private double missing;

		/** @param attempt 0 to keep some room around the boat, later ones to squeeze through, and 1 to look more precisely */
		Search(Pose from, List<WorldPoint> guide, Goal goal, Sailing how, Course current, int attempt)
		{
			Hull shape = how.getHull();
			this.from = from;
			this.goal = goal;
			wide = attempt < 2 ? WIDE : WIDER;
			for (int d = 0; d < Hull.HEADINGS; d++)
			{
				steps[0][d] = Hull.step(d, Math.max(SLOWEST, how.getSpeed()));
				steps[1][d] = Hull.step(d, SLOWEST);
				steps[STILL][d] = new int[2];
				// two ticks, as it only goes half as fast
				steps[BACK][d] = Hull.step(d + Hull.HEADINGS / 2, SLOWEST);
				for (int move = 0; move < steps.length; move++)
				{
					lengths[move][d] = Math.hypot(steps[move][d][0], steps[move][d][1]) / 4;
				}
			}
			Arrays.setAll(hull, d -> furthestFirst(shape.points(d / 2.0, attempt == 0 ? MARGIN : TIGHT)));
			reach = (int) Math.ceil(shape.reach() + MARGIN) + 1;
			startX = (int) Math.floor(from.getX() * 4);
			startY = (int) Math.floor(from.getY() * 4);
			restX = from.getX() * 4 - startX;
			restY = from.getY() * 4 - startY;

			line = toGoal(guide);
			x0 = line.stream().mapToInt(WorldPoint::getX).min().getAsInt() - wide;
			y0 = line.stream().mapToInt(WorldPoint::getY).min().getAsInt() - wide;
			w = line.stream().mapToInt(WorldPoint::getX).max().getAsInt() + wide + 1 - x0;
			h = line.stream().mapToInt(WorldPoint::getY).max().getAsInt() + wide + 1 - y0;
			byte[] near = around(line, wide);
			number = new int[w * h];
			int n = 0;
			for (int t = 0; t < number.length; t++)
			{
				number[t] = near[t] >= 0 && water.isOpen(x0 + t % w, y0 + t / w) ? n++ : -1;
			}
			tile = new int[n];
			for (int t = 0; t < number.length; t++)
			{
				if (number[t] >= 0)
				{
					tile[number[t]] = t;
				}
			}
			room = room(reach + SHORE.length);
			byte[] followed = current == null ? null : around(current.points(), NEAR_LINE);
			toll = new float[n];
			int side = (int) Math.ceil(shape.getWidth() / 2);
			for (int i = 0; i < n; i++)
			{
				int t = tile[i];
				int spare = Math.max(0, room[t] - 1 - side);
				toll[i] = (float) map.toll(x0 + t % w, y0 + t / w, how.getHazards()) * (spare < SHORE.length ? SHORE[spare] : 1) * (followed != null && followed[t] < 0 ? CHANGE : 1);
			}
			arrived = new boolean[n];
			away = new double[n];
			Arrays.setAll(away, i -> goal.distance(x0 + tile[i] % w + 0.5, y0 + tile[i] / w + 0.5));
			left = new float[n];
			place = new int[n + 1];
			int places = 0;
			for (int i = 0; i < n; i++)
			{
				place[i] = places;
				places += attempt == 1 && room[tile[i]] <= side + 2 ? 16 : 1;
			}
			place[n] = places;
			tileOf = new int[places];
			visits = new Visit[places];
			for (int i = 0; i < n; i++)
			{
				Arrays.fill(tileOf, place[i], place[i + 1], i);
			}
		}

		private double[] furthestFirst(double[] points)
		{
			return IntStream.range(0, points.length / 2).boxed()
				.sorted(Comparator.comparingDouble(i -> -Math.max(Math.abs(points[i * 2]), Math.abs(points[i * 2 + 1]))))
				.flatMapToDouble(i -> DoubleStream.of(points[i * 2], points[i * 2 + 1])).toArray();
		}

		/** What comes after the goal, such as the way a duck swims, doesn't matter. */
		private List<WorldPoint> toGoal(List<WorldPoint> guide)
		{
			int closest = 0;
			for (int i = 1; i < guide.size(); i++)
			{
				WorldPoint p = guide.get(i);
				WorldPoint best = guide.get(closest);
				closest = goal.distance(p.getX() + 0.5, p.getY() + 0.5) < goal.distance(best.getX() + 0.5, best.getY() + 0.5) ? i : closest;
			}
			List<WorldPoint> out = new ArrayList<>(guide.subList(0, closest + 1));
			out.add(new WorldPoint((int) Math.floor(goal.getX()), (int) Math.floor(goal.getY()), 0));
			return out;
		}

		/** How many tiles each tile is from a line, or -1 when it is further than this. */
		private byte[] around(List<WorldPoint> line, int most)
		{
			byte[] near = new byte[w * h];
			Arrays.fill(near, (byte) -1);
			int[] queue = new int[w * h];
			int tail = 0;
			for (int i = 0; i < line.size(); i++)
			{
				WorldPoint a = line.get(Math.max(0, i - 1));
				WorldPoint b = line.get(i);
				int length = Math.max(1, a.distanceTo2D(b));
				for (int k = 0; k <= length; k++)
				{
					int x = a.getX() + (b.getX() - a.getX()) * k / length - x0;
					int y = a.getY() + (b.getY() - a.getY()) * k / length - y0;
					if (x >= 0 && y >= 0 && x < w && y < h && near[y * w + x] < 0)
					{
						near[y * w + x] = 0;
						queue[tail++] = y * w + x;
					}
				}
			}
			spread(near, queue, tail, most);
			return near;
		}

		private byte[] room(int most)
		{
			byte[] room = new byte[w * h];
			Arrays.fill(room, (byte) -1);
			int[] queue = new int[w * h];
			int tail = 0;
			for (int t = 0; t < room.length; t++)
			{
				if (!water.isOpen(x0 + t % w, y0 + t / w))
				{
					room[t] = 0;
					queue[tail++] = t;
				}
			}
			spread(room, queue, tail, most);
			for (int t = 0; t < room.length; t++)
			{
				room[t] = room[t] < 0 ? (byte) (most + 1) : room[t];
			}
			return room;
		}

		/** Counts on from the tiles in the queue. */
		private void spread(byte[] steps, int[] queue, int tail, int most)
		{
			for (int head = 0; head < tail; head++)
			{
				int t = queue[head];
				for (int d = 0; d < 8 && steps[t] < most; d++)
				{
					int x = t % w + DX[d];
					int y = t / w + DY[d];
					if (x >= 0 && y >= 0 && x < w && y < h && steps[y * w + x] < 0)
					{
						steps[y * w + x] = (byte) (steps[t] + 1);
						queue[tail++] = y * w + x;
					}
				}
			}
		}

		/** @return whether the boat can get to within this far of the goal, as far as there is water */
		private boolean aim(double range)
		{
			Arrays.fill(left, Float.MAX_VALUE);
			Heap heap = new Heap();
			for (int i = 0; i < tile.length; i++)
			{
				arrived[i] = away[i] <= range;
				if (arrived[i])
				{
					left[i] = 0;
					heap.add(0, i);
				}
			}
			while (!heap.isEmpty())
			{
				float d = heap.cost();
				int i = heap.poll();
				if (d > left[i])
				{
					continue;
				}
				for (int k = 0; k < 8; k++)
				{
					int x = tile[i] % w + DX[k];
					int y = tile[i] / w + DY[k];
					int n = x < 0 || y < 0 || x >= w || y >= h ? -1 : number[y * w + x];
					// a boat also has the headings in between, which save up to an eighth of this
					float next = n < 0 ? 0 : d + (k % 2 == 0 ? 0.92f : 1.3f) * (toll[i] + toll[n]) / 2;
					if (n >= 0 && next < left[n])
					{
						left[n] = next;
						heap.add(next, n);
					}
				}
			}
			for (int dx = -reach; dx <= reach; dx++)
			{
				for (int dy = -reach; dy <= reach; dy++)
				{
					int n = tileAt(startX + dx * 4, startY + dy * 4);
					if (n >= 0 && left[n] < Float.MAX_VALUE)
					{
						return true;
					}
				}
			}
			return false;
		}

		/** The number of the tile at this place in quarter tiles, or -1. */
		private int tileAt(int qx, int qy)
		{
			int x = Math.floorDiv(qx, 4) - x0;
			int y = Math.floorDiv(qy, 4) - y0;
			return x < 0 || y < 0 || x >= w || y >= h ? -1 : number[y * w + x];
		}

		/** What the boat is doing, as one number: where it is, its heading, and whether it is turning. */
		private int state(int i, int qx, int qy, int heading, int turning)
		{
			return (place[i] + (place[i + 1] - place[i] > 1 ? within(qx, qy) : 0)) * STATES + heading * 3 + turning;
		}

		/** Where in its tile the boat is. */
		private int within(int qx, int qy)
		{
			return (qx & 3) | (qy & 3) << 2;
		}

		/** Finds the line to the goal, or to the closest the boat can get to it. */
		void run(BooleanSupplier cancelled)
		{
			double range = goal.getRange();
			while (!aim(range))
			{
				range += 2;
				if (range > SHORE_AWAY)
				{
					return;
				}
			}
			int start = tileAt(startX, startY);
			if (start < 0)
			{
				return;
			}
			// a docked boat touches the pier, and may only get away from it
			boolean stuck = touching(startX, startY, from.getHeading() * 2, 0) > 0;
			Heap heap = new Heap();
			int first = state(start, startX, startY, from.getHeading(), 0);
			visit(first, 0, -1, startX, startY);
			heap.add(left(start, startX, startY), first);
			int closest = first;
			missing = Double.MAX_VALUE;
			int count = 0;
			while (!heap.isEmpty())
			{
				int s = heap.poll();
				Visit here = visits[s / STATES];
				int k = s % STATES;
				if (here.done[k])
				{
					continue;
				}
				here.done[k] = true;
				int i = tileOf[s / STATES];
				double further = arrived[i] ? 0 : away[i] - range;
				if (further < missing)
				{
					missing = further;
					closest = s;
				}
				if (arrived[i])
				{
					break;
				}
				if ((count & 1023) == 0 && cancelled.getAsBoolean())
				{
					return;
				}
				if (count++ == MANY && !canArrive(range))
				{
					return;
				}
				int heading = k / 3;
				int turning = k % 3;
				int qx = (x0 + tile[i] % w) * 4 + (here.within[k] & 3);
				int qy = (y0 + tile[i] / w) * 4 + (here.within[k] >> 2);
				boolean tight = room[tile[i]] <= reach + 2 || i == start;
				boolean leaving = stuck && Math.max(Math.abs(qx - startX), Math.abs(qy - startY)) <= 4 * reach;
				for (int turn = -1; turn <= 1; turn++)
				{
					int to = heading + turn & Hull.HEADINGS - 1;
					int flag = turn == 0 ? 0 : turn < 0 ? 1 : 2;
					float extra = turn == 0 ? 0 : flag == turning ? TURN_MORE : TURN + TURN_MORE;
					for (int move = 0; move < steps.length; move++)
					{
						if (move > 0 && !tight && left[i] > reach || move == STILL && turn == 0)
						{
							continue;
						}
						int nx = qx + steps[move][to][0];
						int ny = qy + steps[move][to][1];
						int j = tileAt(nx, ny);
						if (j < 0)
						{
							continue;
						}
						int next = state(j, nx, ny, to, flag);
						Visit there = visits[next / STATES];
						if (there != null && there.done[next % STATES])
						{
							continue;
						}
						int half = tileAt((qx + nx) / 2, (qy + ny) / 2);
						double tiles = move == STILL ? 1 : lengths[move][to];
						float total = here.cost[k] + extra + (float) tiles * (toll[i] + toll[j] + 2 * (half < 0 ? toll[i] : toll[half])) / 4 * EFFORT[move];
						if ((there == null || total < there.cost[next % STATES]) && fits(qx, qy, heading, move, to, leaving))
						{
							visit(next, total, s, nx, ny);
							heap.add(total + left(j, nx, ny), next);
						}
					}
				}
			}
			missing += range - goal.getRange() > ON_DECK ? 0 : range - goal.getRange();
			course = line(closest);
		}

		/**
		 * Whether there can be a line that ends close enough to be of use. Only looks at whether the boat fits somewhere in
		 * each tile on the way, facing anywhere. That is quick, while a search that gets nowhere looks at everything else first.
		 */
		private boolean canArrive(double range)
		{
			int furthest = (int) Math.ceil(Arrays.stream(lengths).flatMapToDouble(Arrays::stream).max().getAsDouble()) + 1;
			// in the middle of a tick a boat can be a bit outside of the tiles a line can go over; -1 for those too far from it, and for those already looked at
			byte[] unseen = around(line, wide + furthest);
			// it may touch something while it gets away from a pier, but never more than at the start
			int touched = touching(startX, startY, from.getHeading() * 2, Integer.MAX_VALUE);
			int startTile = tile[tileAt(startX, startY)];
			unseen[startTile] = -1;
			// towards the goal first, to be done soon when there is a way
			Heap heap = new Heap();
			heap.add(0, startTile);
			while (!heap.isEmpty())
			{
				int t = heap.poll();
				if (number[t] >= 0 && away[number[t]] - range <= SHORT)
				{
					return true;
				}
				for (int d = 0; d < 8; d++)
				{
					int x = t % w + DX[d];
					int y = t / w + DY[d];
					if (x < 0 || y < 0 || x >= w || y >= h || unseen[y * w + x] < 0)
					{
						continue;
					}
					unseen[y * w + x] = -1;
					boolean leaving = Math.max(Math.abs(x - startTile % w), Math.abs(y - startTile / w)) <= reach + furthest;
					if (fitsSomewhere(x, y, leaving ? touched : 0))
					{
						heap.add((float) goal.distance(x0 + x + 0.5, y0 + y + 0.5), y * w + x);
					}
				}
			}
			return false;
		}

		/** Whether there is room for the boat anywhere in this tile when it may touch this much. */
		private boolean fitsSomewhere(int x, int y, int allowed)
		{
			for (int i = 0; i < 16 * Hull.HEADINGS; i++)
			{
				if (isFree((x0 + x) * 4 + (i & 3), (y0 + y) * 4 + (i >> 2 & 3), (i >> 4) * 2, allowed))
				{
					return true;
				}
			}
			return false;
		}

		private void visit(int state, float cost, int parent, int qx, int qy)
		{
			int place = state / STATES;
			if (visits[place] == null)
			{
				visits[place] = new Visit();
			}
			Visit v = visits[place];
			v.cost[state % STATES] = cost;
			v.parent[state % STATES] = parent;
			v.within[state % STATES] = (byte) within(qx, qy);
		}

		private float left(int i, int qx, int qy)
		{
			double straight = goal.distance((qx + restX) / 4, (qy + restY) / 4) - goal.getRange() - 1;
			return arrived[i] ? 0 : Math.max((float) straight, left[i] == Float.MAX_VALUE ? 0 : left[i]);
		}

		/** Whether there is room for the whole boat in this tick. */
		private boolean fits(int qx, int qy, int heading, int move, int to, boolean leaving)
		{
			int dx = steps[move][to][0];
			int dy = steps[move][to][1];
			int checks = (int) Math.ceil(lengths[move][to]);
			if (room[tile[tileAt(qx + dx, qy + dy)]] > reach && room[tile[tileAt(qx, qy)]] > reach + checks)
			{
				return true;
			}
			int allowed = leaving ? touching(qx, qy, heading * 2, Integer.MAX_VALUE) : 0;
			if (heading != to)
			{
				int between = heading * 2 + ((to - heading + Hull.HEADINGS + 1) % Hull.HEADINGS - 1);
				if (!isFree(qx, qy, between & 2 * Hull.HEADINGS - 1, allowed) || !isFree(qx, qy, to * 2, allowed))
				{
					return false;
				}
			}
			for (int k = 1; k <= checks; k++)
			{
				if (!isFree(qx + dx * k / checks, qy + dy * k / checks, to * 2, allowed))
				{
					return false;
				}
			}
			return true;
		}

		/** Whether no more of the boat than this touches something. Looks it up once, as many moves pass the same places. */
		private boolean isFree(int qx, int qy, int halfHeading, int allowed)
		{
			int i = tileAt(qx, qy);
			if (allowed > 0 || i < 0)
			{
				return touching(qx, qy, halfHeading, allowed) <= allowed;
			}
			if (room[tile[i]] > reach)
			{
				return true;
			}
			int key = (i * 16 + within(qx, qy)) * hull.length + halfHeading;
			if (!known.get(key))
			{
				known.set(key);
				free.set(key, touching(qx, qy, halfHeading, 0) == 0);
			}
			return free.get(key);
		}

		/** How much of the boat is over something that isn't open water. Stops counting when it is more than this. */
		private int touching(int qx, int qy, int halfHeading, int most)
		{
			double x = (qx + restX) / 4;
			double y = (qy + restY) / 4;
			double[] points = hull[halfHeading];
			int touching = 0;
			double open = open(qx, qy);
			for (int i = 0; i < points.length && touching <= most; i += 2)
			{
				if (Math.abs(points[i]) < open && Math.abs(points[i + 1]) < open)
				{
					// and so are the others, which are closer
					break;
				}
				touching += water.isOpen((int) Math.floor(x + points[i]), (int) Math.floor(y + points[i + 1])) ? 0 : 1;
			}
			return touching;
		}

		/** How far from here there is nothing but open water for sure. */
		private double open(int qx, int qy)
		{
			int i = tileAt(qx, qy);
			if (i < 0)
			{
				return 0;
			}
			int x = tile[i] % w;
			int y = tile[i] / w;
			// what is outside of the area isn't counted as room, and a bit less because of rounding
			return Math.min(room[tile[i]] - 1, Math.min(Math.min(x, w - 1 - x), Math.min(y, h - 1 - y))) - 0.001;
		}

		/** Back from where the boat arrived, with only the points where it changes direction. */
		private Course line(int s)
		{
			List<int[]> points = new ArrayList<>();
			int heading = s % STATES / 3;
			for (int i = s, before; i >= 0; i = before)
			{
				Visit v = visits[i / STATES];
				before = v.parent[i % STATES];
				int within = v.within[i % STATES];
				int t = tile[tileOf[i / STATES]];
				int[] p = {(x0 + t % w) * 4 + (within & 3), (y0 + t / w) * 4 + (within >> 2)};
				int n = points.size();
				if (n > 0 && Arrays.equals(points.get(n - 1), p))
				{
					continue;
				}
				if (n > 1 && isStraight(points.get(n - 2), points.get(n - 1), p))
				{
					points.remove(n - 1);
				}
				points.add(p);
			}
			Collections.reverse(points);
			if (points.size() == 1)
			{
				points.add(points.get(0));
			}
			return new Course(points.stream().mapToDouble(p -> (p[0] + restX) / 4).toArray(), points.stream().mapToDouble(p -> (p[1] + restY) / 4).toArray(), heading);
		}

		private boolean isStraight(int[] a, int[] b, int[] c)
		{
			return (long) (b[0] - a[0]) * (c[1] - b[1]) == (long) (b[1] - a[1]) * (c[0] - b[0]);
		}
	}

	/** Numbers with the lowest cost first. */
	private static final class Heap
	{
		/** The cost in the high bits, as for positive numbers those sort the same. */
		private long[] items = new long[1024];
		private int size;

		boolean isEmpty()
		{
			return size == 0;
		}

		float cost()
		{
			return Float.intBitsToFloat((int) (items[1] >> 32));
		}

		void add(float cost, int number)
		{
			if (++size == items.length)
			{
				items = Arrays.copyOf(items, size * 2);
			}
			long item = (long) Float.floatToIntBits(cost) << 32 | number;
			int i = size;
			for (int up; i > 1 && items[up = (i + 2) / 4] > item; i = up)
			{
				items[i] = items[up];
			}
			items[i] = item;
		}

		int poll()
		{
			int top = (int) items[1];
			long last = items[size--];
			int i = 1;
			for (int child; i * 4 - 2 <= size; i = child)
			{
				child = i * 4 - 2;
				for (int k = child + 1, end = Math.min(size, i * 4 + 1); k <= end; k++)
				{
					child = items[k] < items[child] ? k : child;
				}
				if (items[child] >= last)
				{
					break;
				}
				items[i] = items[child];
			}
			items[i] = last;
			return top;
		}
	}
}
