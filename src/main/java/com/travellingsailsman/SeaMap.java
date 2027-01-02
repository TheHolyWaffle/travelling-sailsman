package com.travellingsailsman;

import static com.travellingsailsman.SeaGraph.DX;
import static com.travellingsailsman.SeaGraph.DY;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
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

	private final byte[] node;
	private final byte[] link;
	/** The keel it takes to not be hurt by the creatures there. */
	private final byte[] keel;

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

	/** Dijkstra with a bucket queue; stops once every target is settled. */
	private final class Search
	{
		private final int[] dist = new int[node.length];
		private final int[] parent = new int[node.length];
		private final int[][] buckets = new int[BUCKETS][16];
		private final int[] sizes = new int[BUCKETS];
		private final int hazards;
		private final double[] factor = CLEARANCE_FACTOR.clone();
		private int pending;

		Search(int from, int hazards, int[] targets, int room)
		{
			this.hazards = hazards;
			Arrays.fill(factor, 0, room, TOO_NARROW);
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
			boolean open = clearance(c) == 3;
			int danger = danger(c, hazards);
			for (int dir = 0; dir < 8; dir++)
			{
				int n = SeaGraph.linked(link, c, dir);
				if (n < 0)
				{
					continue;
				}
				relax(c, n, DX[dir], DY[dir], d);
				// in open water also allow the in-between headings, as boats have 16 of them
				if (open && clearance(n) == 3)
				{
					for (int turn = 1; turn < 8; turn += 6)
					{
						int then = dir + turn & 7;
						int m = SeaGraph.linked(link, n, then);
						if (m >= 0 && dist[m] > d + 1 && clearance(m) == 3 && danger(n, hazards) <= Math.max(danger, danger(m, hazards)))
						{
							relax(c, m, DX[dir] + DX[then], DY[dir] + DY[then], d);
						}
					}
				}
			}
		}

		/**
		 * Most of the search is spent here.
		 *
		 * @param cols how many cells n is east of c
		 * @param rows how many cells n is north of c
		 */
		private void relax(int c, int n, int cols, int rows, int d)
		{
			// every step costs at least one
			if (dist[n] <= d + 1)
			{
				return;
			}
			int danger = danger(n, hazards);
			int dx = cols * CELL + (node[n] & 3) - (node[c] & 3);
			int dy = rows * CELL + (node[n] >> 2 & 3) - (node[c] >> 2 & 3);
			// much faster than Math.hypot
			double cost = Math.sqrt(dx * dx + dy * dy) * (danger > 0 ? DANGER_FACTOR[danger] : factor[clearance(n)]);
			int next = d + Math.max(1, (int) Math.round(cost * SCALE));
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
