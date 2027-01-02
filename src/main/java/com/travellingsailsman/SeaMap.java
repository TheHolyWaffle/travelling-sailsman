package com.travellingsailsman;

import static com.travellingsailsman.SeaGraph.DX;
import static com.travellingsailsman.SeaGraph.DY;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import net.runelite.api.coords.WorldPoint;

/**
 * The navigable ocean as a coarse graph with one node per 4x4 tiles. Immutable after construction, so safe to
 * search from any thread.
 */
class SeaMap
{
	/** In tiles. Cells start at multiples of this. */
	static final int CELL = 4;
	/** Costs are quarter tiles, so they fit the integer bucket queue. */
	private static final int SCALE = 4;
	private static final int BUCKETS = 8192;
	/** By {@link #danger}: so much that it is only crossed when there is no way around. The boat's limits are worse than creatures. */
	private static final double[] DANGER_FACTOR = {1, 60, 120};
	/** Sailing close to the shore is slow and fiddly. */
	private static final double[] CLEARANCE_FACTOR = {3, 1.5, 1, 1};
	private static final double TOO_NARROW = 60;
	static final float UNREACHABLE = 1e7f;
	/** How many tiles a step can go in each direction: two cells, and from one side of a cell to the other. */
	private static final int FURTHEST = 3 * CELL - 1;
	private static final int WIDTH = 2 * FURTHEST + 1;
	/** What is dangerous comes after each clearance in the costs, and the danger starts at 1. */
	private static final int DANGEROUS = CLEARANCE_FACTOR.length - 1;
	/** Parts of {@link Costs#about}. */
	private static final int DANGER = 3 << 8;
	private static final int OPEN = 1 << 10;
	private static final int INTO = 11;
	/** From a cell to the next one on each side. */
	private static final int[] NEXT = IntStream.range(0, 8).map(d -> DY[d] * SeaGraph.COLS + DX[d]).toArray();
	/** And how far that is in the costs. */
	private static final int[] STEP = IntStream.range(0, 8).map(d -> (DY[d] * WIDTH + DX[d]) * CELL).toArray();

	private final byte[] node;
	private final byte[] link;
	/** The keel it takes to not be hurt by the creatures there. */
	private final byte[] keel;
	/** Searches usually come in series for the same boat. */
	private Costs lastCosts;

	SeaMap(Water water, ChartData data)
	{
		SeaGraph graph = new SeaGraph(water, data);
		node = graph.node;
		link = graph.link;
		keel = graph.keel;
	}

	boolean isSea(int x, int y)
	{
		int c = cell(x, y);
		return c >= 0 && node[c] != 0;
	}

	/** Whether routes avoid the cell of this tile. */
	boolean isDangerous(int x, int y, int hazards)
	{
		int c = cell(x, y);
		return c >= 0 && danger(c, hazards) > 0;
	}

	/** How much more it costs to sail a tile here than in safe water. */
	double toll(int x, int y, int hazards)
	{
		int c = cell(x, y);
		return c < 0 ? 1 : DANGER_FACTOR[danger(c, hazards)];
	}

	/** The cell of a tile, or -1 when it is off the map. */
	private int cell(int x, int y)
	{
		int cx = Math.floorDiv(x - Water.X0, CELL);
		int cy = Math.floorDiv(y - Water.Y0, CELL);
		return cx >= 0 && cy >= 0 && cx < SeaGraph.COLS && cy < SeaGraph.ROWS ? cy * SeaGraph.COLS + cx : -1;
	}

	/** Nearest node, or -1 if there is no water within reach. */
	int nearest(WorldPoint p)
	{
		int cx = Math.floorDiv(p.getX() - Water.X0, CELL);
		int cy = Math.floorDiv(p.getY() - Water.Y0, CELL);
		int best = -1;
		double bestDistance = Double.MAX_VALUE;
		for (int r = 0; r < 40; r++)
		{
			// one extra ring, because a node can sit anywhere inside its cell
			if (best >= 0 && (r - 1) * CELL > bestDistance)
			{
				break;
			}
			for (int y = Math.max(0, cy - r); y <= Math.min(SeaGraph.ROWS - 1, cy + r); y++)
			{
				for (int x = Math.max(0, cx - r); x <= Math.min(SeaGraph.COLS - 1, cx + r); x++)
				{
					int c = y * SeaGraph.COLS + x;
					if (Math.max(Math.abs(x - cx), Math.abs(y - cy)) == r && node[c] != 0)
					{
						double d = Math.hypot(nodeX(c) - p.getX(), nodeY(c) - p.getY());
						if (d < bestDistance)
						{
							bestDistance = d;
							best = c;
						}
					}
				}
			}
		}
		return best;
	}

	WorldPoint point(int c)
	{
		return new WorldPoint(nodeX(c), nodeY(c), 0);
	}

	/** Sailing distance in tiles from one point to each target; detours through water the boat can't handle count extra. */
	float[] distances(int from, int[] targets, int hazards)
	{
		Search s = new Search(from, hazards, targets, 0);
		float[] out = new float[targets.length];
		for (int i = 0; i < targets.length; i++)
		{
			int d = targets[i] < 0 ? Integer.MAX_VALUE : s.dist[targets[i]];
			out[i] = d == Integer.MAX_VALUE ? UNREACHABLE : d / (float) SCALE;
		}
		return out;
	}

	/** Waypoints of the best path, reduced to the points where you actually have to turn. Empty if unreachable. */
	List<WorldPoint> path(WorldPoint from, WorldPoint to, int hazards)
	{
		return path(from, to, hazards, 0);
	}

	/** @param room how many tiles of water there should be on each side if possible, up to 3: for a boat that doesn't fit everywhere */
	List<WorldPoint> path(WorldPoint from, WorldPoint to, int hazards, int room)
	{
		int a = nearest(from);
		int b = nearest(to);
		if (a < 0 || b < 0)
		{
			return Collections.emptyList();
		}
		Search s = new Search(a, hazards, new int[]{b}, room);
		if (s.dist[b] == Integer.MAX_VALUE)
		{
			return Collections.emptyList();
		}
		List<Integer> cells = new ArrayList<>();
		for (int c = b; c != a; c = s.parent[c])
		{
			cells.add(c);
		}
		cells.add(a);
		Collections.reverse(cells);
		List<WorldPoint> out = new ArrayList<>();
		out.add(point(a));
		for (int i = 0; i < cells.size() - 1; )
		{
			int j = i + 1;
			while (j + 1 < cells.size() && j - i < 200 && clear(cells.get(i), cells.get(j + 1), hazards, room))
			{
				j++;
			}
			out.add(point(cells.get(j)));
			i = j;
		}
		return out;
	}

	/** Whether you can sail straight from one point to the other. */
	boolean isClear(WorldPoint from, WorldPoint to, int hazards)
	{
		int a = nearest(from);
		int b = nearest(to);
		return a >= 0 && b >= 0 && clear(a, b, hazards, 0);
	}

	/** Straight line check that stays in open water. It may leave danger it starts in and enter danger it ends in, but not cross any on the way. */
	private boolean clear(int a, int b, int hazards, int room)
	{
		double dx = nodeX(b) - nodeX(a);
		double dy = nodeY(b) - nodeY(a);
		int steps = (int) Math.max(Math.abs(dx), Math.abs(dy));
		int from = danger(a, hazards);
		int to = danger(b, hazards);
		boolean left = from == 0;
		boolean entered = false;
		for (int i = 1; i < steps; i++)
		{
			int cx = ((int) (nodeX(a) + dx * i / steps) - Water.X0) / CELL;
			int cy = ((int) (nodeY(a) + dy * i / steps) - Water.Y0) / CELL;
			int c = cy * SeaGraph.COLS + cx;
			int danger = danger(c, hazards);
			// less precise about the shore, which the path itself often follows closely
			if (i % 2 == 0 && (node[c] == 0 || clearance(c) < Math.max(1, room)))
			{
				return false;
			}
			if (danger > Math.max(from, to) || danger == 0 && entered)
			{
				return false;
			}
			left |= danger == 0;
			entered = danger > 0 && left;
		}
		return !entered || to > 0;
	}

	private int nodeX(int c)
	{
		return Water.X0 + c % SeaGraph.COLS * CELL + (node[c] & 3);
	}

	private int nodeY(int c)
	{
		return Water.Y0 + c / SeaGraph.COLS * CELL + (node[c] >> 2 & 3);
	}

	private int clearance(int c)
	{
		return node[c] >> 4 & 3;
	}

	/**
	 * @param hazards bit set of {@link Hazard}s and creatures to stay away from
	 * @return 2 for water the boat can't handle, 1 for creatures that can hurt it, 0 when it is safe
	 */
	private int danger(int c, int hazards)
	{
		int h = link[c] >> 4 & 7;
		if (h != 0 && (hazards & 1 << h - 1) != 0)
		{
			return 2;
		}
		return keel[c] != 0 && (hazards & Hazard.creature(keel[c])) != 0 ? 1 : 0;
	}

	/** One at a time, because several searches start together and need the same. */
	private synchronized Costs costs(int hazards, int room)
	{
		if (lastCosts == null || lastCosts.hazards != hazards || lastCosts.room != room)
		{
			lastCosts = new Costs(hazards, room);
		}
		return lastCosts;
	}

	/** What steps cost for one boat: much faster to look up than to calculate each time. */
	private final class Costs
	{
		private final int hazards;
		private final int room;
		/** By clearance or danger where a step ends, and how far it goes. */
		private final int[] costs = new int[(DANGEROUS + DANGER_FACTOR.length) * WIDTH * WIDTH];
		/**
		 * What a search needs to know about each cell: bits 0-7 = the sides it is linked on, bits 8-9 = danger, bit 10 = wide
		 * open. Above that where in the costs the steps to its node are, for one that starts in the same place of the same cell.
		 */
		private final int[] about = new int[node.length];

		Costs(int hazards, int room)
		{
			this.hazards = hazards;
			this.room = room;
			double[] factors = Arrays.copyOf(CLEARANCE_FACTOR, DANGEROUS + DANGER_FACTOR.length);
			Arrays.fill(factors, 0, room, TOO_NARROW);
			System.arraycopy(DANGER_FACTOR, 1, factors, CLEARANCE_FACTOR.length, DANGER_FACTOR.length - 1);
			for (int i = 0; i < costs.length; i++)
			{
				int dx = i % WIDTH - FURTHEST;
				int dy = i / WIDTH % WIDTH - FURTHEST;
				costs[i] = Math.max(1, (int) Math.round(Math.sqrt(dx * dx + dy * dy) * factors[i / (WIDTH * WIDTH)] * SCALE));
			}
			for (int c = 0; c < node.length; c++)
			{
				if (node[c] != 0)
				{
					int danger = danger(c, hazards);
					int sides = 0;
					for (int d = 0; d < 8; d++)
					{
						sides |= SeaGraph.linked(link, c, d) < 0 ? 0 : 1 << d;
					}
					int into = ((danger > 0 ? DANGEROUS + danger : clearance(c)) * WIDTH + FURTHEST) * WIDTH + FURTHEST + within(c);
					about[c] = sides | danger << 8 | (clearance(c) == 3 ? OPEN : 0) | into << INTO;
				}
			}
		}
	}

	/** Where the node is in its cell, in the order of the costs. */
	private int within(int c)
	{
		return (node[c] >> 2 & 3) * WIDTH + (node[c] & 3);
	}

	/** Dijkstra with a bucket queue; stops once every target is settled. */
	private final class Search
	{
		private final int[] dist = new int[node.length];
		private final int[] parent = new int[node.length];
		private final int[][] buckets = new int[BUCKETS][16];
		private final int[] sizes = new int[BUCKETS];
		private final int[] costs;
		private final int[] about;
		private int pending;

		Search(int from, int hazards, int[] targets, int room)
		{
			Costs known = costs(hazards, room);
			costs = known.costs;
			about = known.about;
			Arrays.fill(dist, Integer.MAX_VALUE);
			boolean[] wanted = new boolean[node.length];
			int left = 0;
			for (int t : targets)
			{
				if (t >= 0 && !wanted[t])
				{
					wanted[t] = true;
					left++;
				}
			}
			dist[from] = 0;
			push(from, 0);
			for (int d = 0; pending > 0 && left > 0; d++)
			{
				int b = d & BUCKETS - 1;
				for (int i = 0; i < sizes[b]; i++)
				{
					int c = buckets[b][i];
					pending--;
					if (dist[c] != d)
					{
						continue;
					}
					if (wanted[c])
					{
						wanted[c] = false;
						left--;
					}
					expand(c, d);
				}
				sizes[b] = 0;
			}
		}

		private void expand(int c, int d)
		{
			int here = about[c];
			int within = within(c);
			// the headings in between can be reached by two ways, which are as long
			int reached = 0;
			for (int dir = 0; dir < 8; dir++)
			{
				if ((here >> dir & 1) == 0)
				{
					continue;
				}
				int n = c + NEXT[dir];
				int there = about[n];
				relax(c, n, d, (there >> INTO) + STEP[dir] - within);
				// in open water also allow the in-between headings, as boats have 16 of them
				if ((here & there & OPEN) != 0)
				{
					for (int turn = 1; turn < 8; turn += 6)
					{
						int then = dir + turn & 7;
						int heading = 1 << (turn == 1 ? dir : then);
						if ((reached & heading) != 0 || (there >> then & 1) == 0)
						{
							continue;
						}
						int m = n + NEXT[then];
						int beyond = about[m];
						if (dist[m] > d + 1 && (beyond & OPEN) != 0 && ((there & DANGER) <= (here & DANGER) || (there & DANGER) <= (beyond & DANGER)))
						{
							reached |= heading;
							relax(c, m, d, (beyond >> INTO) + STEP[dir] + STEP[then] - within);
						}
					}
				}
			}
		}

		/**
		 * Most of the search is spent here.
		 *
		 * @param step where in the costs the step from c to n is
		 */
		private void relax(int c, int n, int d, int step)
		{
			// every step costs at least one
			if (dist[n] <= d + 1)
			{
				return;
			}
			int next = d + costs[step];
			if (next < dist[n])
			{
				dist[n] = next;
				parent[n] = c;
				push(n, next);
			}
		}

		private void push(int c, int d)
		{
			int b = d & BUCKETS - 1;
			if (sizes[b] == buckets[b].length)
			{
				buckets[b] = Arrays.copyOf(buckets[b], sizes[b] * 2);
			}
			buckets[b][sizes[b]++] = c;
			pending++;
		}
	}
}
