package com.travellingsailsman;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.GZIPInputStream;
import net.runelite.api.coords.WorldPoint;

/**
 * The navigable ocean as a coarse graph with one node per 4x4 tiles. Immutable after construction, so safe to
 * search from any thread. Built by tools/BuildSeaGraph.java.
 */
class SeaMap
{
	private static final int CELL = 4;
	/** Costs are quarter tiles, so they fit the integer bucket queue. */
	private static final int SCALE = 4;
	private static final int BUCKETS = 1024;
	/** Water your boat cannot handle: only crossed when there is no sensible way around. */
	private static final int HAZARD_FACTOR = 6;
	/** Sailing close to the shore is slow and fiddly. */
	private static final double[] CLEARANCE_FACTOR = {3, 1.5, 1, 1};
	private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
	private static final int[] DY = {0, 1, 1, 1, 0, -1, -1, -1};
	static final float UNREACHABLE = 1e7f;

	private final int originX;
	private final int originY;
	private final int cols;
	private final int rows;
	private final byte[] node;
	private final byte[] link;

	SeaMap()
	{
		try (DataInputStream in = new DataInputStream(new GZIPInputStream(SeaMap.class.getResourceAsStream("seagraph.bin"))))
		{
			originX = in.readInt();
			originY = in.readInt();
			cols = in.readInt();
			rows = in.readInt();
			node = new byte[cols * rows];
			link = new byte[cols * rows];
			in.readFully(node);
			in.readFully(link);
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
	}

	boolean isSea(int x, int y)
	{
		int cx = Math.floorDiv(x - originX, CELL);
		int cy = Math.floorDiv(y - originY, CELL);
		return cx >= 0 && cy >= 0 && cx < cols && cy < rows && node[cy * cols + cx] != 0;
	}

	/** Nearest node, or -1 if there is no water within reach. */
	int nearest(WorldPoint p)
	{
		int cx = Math.floorDiv(p.getX() - originX, CELL);
		int cy = Math.floorDiv(p.getY() - originY, CELL);
		int best = -1;
		double bestDistance = Double.MAX_VALUE;
		for (int r = 0; r < 40; r++)
		{
			// one extra ring, because a node can sit anywhere inside its cell
			if (best >= 0 && (r - 1) * CELL > bestDistance)
			{
				break;
			}
			for (int y = Math.max(0, cy - r); y <= Math.min(rows - 1, cy + r); y++)
			{
				for (int x = Math.max(0, cx - r); x <= Math.min(cols - 1, cx + r); x++)
				{
					int c = y * cols + x;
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
		Search s = new Search(from, hazards, targets);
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
		int a = nearest(from);
		int b = nearest(to);
		if (a < 0 || b < 0)
		{
			return Collections.emptyList();
		}
		Search s = new Search(a, hazards, new int[]{b});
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
			while (j + 1 < cells.size() && j - i < 200 && clear(cells.get(i), cells.get(j + 1), hazards))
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
		return a >= 0 && b >= 0 && clear(a, b, hazards);
	}

	/** Straight line check that stays in open water and does not cut a corner through unsafe water. */
	private boolean clear(int a, int b, int hazards)
	{
		double dx = nodeX(b) - nodeX(a);
		double dy = nodeY(b) - nodeY(a);
		int steps = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) / 2);
		boolean safe = !unsafe(a, hazards) && !unsafe(b, hazards);
		for (int i = 1; i < steps; i++)
		{
			int cx = ((int) (nodeX(a) + dx * i / steps) - originX) / CELL;
			int cy = ((int) (nodeY(a) + dy * i / steps) - originY) / CELL;
			int c = cy * cols + cx;
			if (node[c] == 0 || clearance(c) == 0 || safe && unsafe(c, hazards))
			{
				return false;
			}
		}
		return true;
	}

	private int nodeX(int c)
	{
		return originX + c % cols * CELL + (node[c] & 3);
	}

	private int nodeY(int c)
	{
		return originY + c / cols * CELL + (node[c] >> 2 & 3);
	}

	private int clearance(int c)
	{
		return node[c] >> 4 & 3;
	}

	/** @param hazards bit set of {@link Hazard}s to stay out of */
	private boolean unsafe(int c, int hazards)
	{
		int h = link[c] >> 4 & 7;
		return h != 0 && (hazards & 1 << h - 1) != 0;
	}

	private int neighbour(int c, int dir)
	{
		int n = c + DX[dir] + DY[dir] * cols;
		return n >= 0 && n < node.length && ((dir < 4 ? link[c] >> dir : link[n] >> dir - 4) & 1) != 0 ? n : -1;
	}

	/** Dijkstra with a bucket queue; stops once every target is settled. */
	private final class Search
	{
		private final int[] dist = new int[node.length];
		private final int[] parent = new int[node.length];
		private final int[][] buckets = new int[BUCKETS][64];
		private final int[] sizes = new int[BUCKETS];
		private final int hazards;
		private int pending;

		Search(int from, int hazards, int[] targets)
		{
			this.hazards = hazards;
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
			for (int dir = 0; dir < 8; dir++)
			{
				int n = neighbour(c, dir);
				if (n < 0)
				{
					continue;
				}
				relax(c, n, d);
				// in open water also allow the in-between headings, as boats have 16 of them
				if (clearance(c) == 3 && clearance(n) == 3)
				{
					for (int turn = 1; turn < 8; turn += 6)
					{
						int m = neighbour(n, dir + turn & 7);
						if (m >= 0 && clearance(m) == 3)
						{
							relax(c, m, d);
						}
					}
				}
			}
		}

		private void relax(int c, int n, int d)
		{
			double cost = Math.hypot(nodeX(n) - nodeX(c), nodeY(n) - nodeY(c)) * CLEARANCE_FACTOR[clearance(n)];
			if (unsafe(n, hazards))
			{
				cost *= HAZARD_FACTOR;
			}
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
