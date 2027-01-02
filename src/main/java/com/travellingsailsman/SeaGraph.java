package com.travellingsailsman;

import java.util.ArrayDeque;
import java.util.Arrays;

/** Turns open water into the coarse graph that {@link SeaMap} searches, with at most one node per 4x4 tiles. */
class SeaGraph
{
	private static final int CELL = SeaMap.CELL;
	static final int COLS = Water.WIDTH / CELL;
	static final int ROWS = Water.HEIGHT / CELL;
	/** How close to where a creature lives a boat is likely to be attacked. They roam, so this is an estimate. */
	private static final int CREATURE_REACH = 12;
	/** Charts further than this from the nearest water are not at sea. */
	private static final int CHART_REACH = 100;
	/** East and then counter-clockwise; the edges in {@link #link} are in this order. */
	static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
	static final int[] DY = {0, 1, 1, 1, 0, -1, -1, -1};

	private final Water water;
	/** The ocean, without lakes and rivers. */
	private final boolean[] sea;
	/** Bit 7 = sea, bits 4-5 = clearance 0..3 of the node's tile, bits 0-3 = that tile inside the cell (x + 4y). */
	final byte[] node = new byte[COLS * ROWS];
	/** Bits 0-3 = edge to the E, NE, N, NW neighbour; bits 4-6 = hazard of the water. */
	final byte[] link = new byte[COLS * ROWS];
	/** The keel it takes to not be hurt by the creatures there, 0 when there are none. */
	final byte[] keel = new byte[COLS * ROWS];

	SeaGraph(Water water, ChartData data)
	{
		this.water = water;
		sea = ocean();
		nodes();
		edges();
		leaveOutTheRest(data);
		for (int[] s : data.getSpawns())
		{
			creature(s[0] - Water.X0, s[1] - Water.Y0, s[2]);
		}
	}

	/** The largest body of water. */
	private boolean[] ocean()
	{
		boolean[] seen = new boolean[Water.WIDTH * Water.HEIGHT];
		// two for each stretch of water in a row, which have land in between
		int[] queue = new int[seen.length + 2 * Water.HEIGHT];
		int most = 0;
		int largest = 0;
		for (int s = 0; s < seen.length; s++)
		{
			if (!seen[s] && water.kind(s) != 0)
			{
				int size = flood(s, seen, queue);
				if (size > most)
				{
					most = size;
					largest = s;
				}
			}
		}
		Arrays.fill(seen, false);
		flood(largest, seen, queue);
		return seen;
	}

	/** Marks all water that is connected to a tile, and returns how much that is. */
	private int flood(int from, boolean[] seen, int[] queue)
	{
		int count = 0;
		int tail = row(from, seen, queue, 0);
		// a whole stretch of a row at a time, from and to
		for (int head = 0; head < tail; head += 2)
		{
			int first = queue[head];
			int last = queue[head + 1];
			count += last - first + 1;
			for (int next = -Water.WIDTH; next <= Water.WIDTH; next += 2 * Water.WIDTH)
			{
				for (int n = first + next; n <= last + next && n >= 0 && n < seen.length; n++)
				{
					if (!seen[n] && water.kind(n) != 0)
					{
						tail = row(n, seen, queue, tail);
					}
				}
			}
		}
		return count;
	}

	/** Adds the stretch of water in the row of this tile to the queue, and returns where that ends. */
	private int row(int tile, boolean[] seen, int[] queue, int tail)
	{
		int start = tile - tile % Water.WIDTH;
		int first = tile;
		while (first > start && water.kind(first - 1) != 0)
		{
			first--;
		}
		int last = tile;
		while (last < start + Water.WIDTH - 1 && water.kind(last + 1) != 0)
		{
			last++;
		}
		Arrays.fill(seen, first, last + 1, true);
		queue[tail] = first;
		queue[tail + 1] = last;
		return tail + 2;
	}

	private boolean isSea(int x, int y)
	{
		return x >= 0 && y >= 0 && x < Water.WIDTH && y < Water.HEIGHT && sea[y * Water.WIDTH + x];
	}

	/** How many tiles of open water lie around this one on every side, up to 3. */
	private int clearance(int x, int y)
	{
		for (int r = 1; r <= 3; r++)
		{
			for (int i = -r; i <= r; i++)
			{
				if (!isSea(x + i, y - r) || !isSea(x + i, y + r) || !isSea(x - r, y + i) || !isSea(x + r, y + i))
				{
					return r - 1;
				}
			}
		}
		return 3;
	}

	/** Every cell with water gets a node on its roomiest tile, preferably near the middle. */
	private void nodes()
	{
		for (int c = 0; c < node.length; c++)
		{
			int best = -1;
			for (int t = 0; t < CELL * CELL; t++)
			{
				int x = c % COLS * CELL + t % CELL;
				int y = c / COLS * CELL + t / CELL;
				int middle = (inner(t % CELL) ? 2 : 0) + (inner(t / CELL) ? 2 : 0);
				// even with the most room there can be it has to be better
				if (30 + middle > best && isSea(x, y))
				{
					int room = clearance(x, y);
					int score = room * 10 + middle;
					if (score > best)
					{
						best = score;
						node[c] = (byte) (0x80 | room << 4 | t);
					}
				}
			}
		}
	}

	private static boolean inner(int i)
	{
		return i == 1 || i == 2;
	}

	private void edges()
	{
		for (int c = 0; c < node.length; c++)
		{
			for (int d = 0; d < 4; d++)
			{
				int n = neighbour(c, d);
				if (n >= 0 && node[c] != 0 && node[n] != 0 && connected(c, n))
				{
					link[c] |= (byte) (1 << d);
				}
			}
		}
	}

	private static int neighbour(int c, int d)
	{
		int x = c % COLS + DX[d];
		int y = c / COLS + DY[d];
		return x < 0 || y < 0 || x >= COLS || y >= ROWS ? -1 : y * COLS + x;
	}

	/** The cell on that side when water joins the two, or -1. */
	static int linked(byte[] link, int c, int d)
	{
		int n = c + DX[d] + DY[d] * COLS;
		return n >= 0 && n < link.length && ((d < 4 ? link[c] >> d : link[n] >> d - 4) & 1) != 0 ? n : -1;
	}

	/** Whether water joins two nodes without leaving the box around their cells. */
	private boolean connected(int a, int b)
	{
		int dx = (b % COLS - a % COLS) * CELL + (node[b] & 3) - (node[a] & 3);
		int dy = (b / COLS - a / COLS) * CELL + (node[b] >> 2 & 3) - (node[a] >> 2 & 3);
		if ((node[a] & node[b] & 0x30) == 0x30 && Math.min(Math.abs(dx), Math.abs(dy)) < 7)
		{
			// the three tiles of water on every side of both meet, as they are seven tiles apart at most
			return true;
		}
		int x0 = Math.min(a % COLS, b % COLS) * CELL;
		int y0 = Math.min(a / COLS, b / COLS) * CELL;
		int width = (Math.abs(a % COLS - b % COLS) + 1) * CELL;
		int height = (Math.abs(a / COLS - b / COLS) + 1) * CELL;
		// at most 8x8 tiles: a bit for each, and a row in each byte
		long open = 0;
		for (int y = 0; y < height; y++)
		{
			for (int x = 0; x < width; x++)
			{
				open |= isSea(x0 + x, y0 + y) ? 1L << y * 8 + x : 0;
			}
		}
		long to = bit(b, x0, y0);
		long reached = bit(a, x0, y0);
		for (long before = 0; before != reached && (reached & to) == 0; )
		{
			before = reached;
			reached |= (reached << 8 | reached >>> 8 | (reached & 0x7F7F7F7F7F7F7F7FL) << 1 | (reached & 0xFEFEFEFEFEFEFEFEL) >>> 1) & open;
		}
		return (reached & to) != 0;
	}

	private long bit(int c, int x0, int y0)
	{
		int t = node[c] & 15;
		return 1L << (c / COLS * CELL + t / CELL - y0) * 8 + c % COLS * CELL + t % CELL - x0;
	}

	/** Leaves out water that no chart can be reached from, and marks what is dangerous about the rest. */
	private void leaveOutTheRest(ChartData data)
	{
		byte[] hazards = new byte[node.length];
		for (int c = 0; c < node.length; c++)
		{
			hazards[c] = node[c] == 0 ? 0 : (byte) hazard(c);
		}
		boolean[] seen = new boolean[node.length];
		ArrayDeque<Integer> queue = new ArrayDeque<>();
		for (Chart c : data.getCharts())
		{
			int n = nearest(c.getBoat().getX() - Water.X0, c.getBoat().getY() - Water.Y0);
			if (n >= 0 && !seen[n])
			{
				seen[n] = true;
				queue.add(n);
			}
		}
		while (!queue.isEmpty())
		{
			int c = queue.poll();
			for (int d = 0; d < 8; d++)
			{
				int n = linked(link, c, d);
				if (n >= 0 && !seen[n])
				{
					seen[n] = true;
					queue.add(n);
				}
			}
		}
		for (int c = 0; c < node.length; c++)
		{
			if (seen[c])
			{
				link[c] |= (byte) (near(hazards, c) << 4);
			}
			else
			{
				node[c] = 0;
				link[c] = 0;
			}
		}
	}

	private int nearest(int x, int y)
	{
		int best = -1;
		double least = CHART_REACH;
		for (int cy = Math.max(0, (y - CHART_REACH) / CELL); cy <= Math.min(ROWS - 1, (y + CHART_REACH) / CELL); cy++)
		{
			for (int cx = Math.max(0, (x - CHART_REACH) / CELL); cx <= Math.min(COLS - 1, (x + CHART_REACH) / CELL); cx++)
			{
				int c = cy * COLS + cx;
				double d = distance(c, x, y);
				if (node[c] != 0 && d < least)
				{
					least = d;
					best = c;
				}
			}
		}
		return best;
	}

	/** The hazard of a cell, or of one next to it: a boat is wider than a tile and never sails exactly along a line. */
	private static int near(byte[] hazards, int c)
	{
		int hazard = hazards[c];
		for (int d = 0; d < 8 && hazard == 0; d++)
		{
			int n = neighbour(c, d);
			hazard = n < 0 ? 0 : hazards[n];
		}
		return hazard;
	}

	/** What is dangerous about a cell, even if it's only a corner of it. */
	private int hazard(int c)
	{
		int hazard = 0;
		for (int t = 0; t < CELL * CELL; t++)
		{
			int tile = (c / COLS * CELL + t / CELL) * Water.WIDTH + c % COLS * CELL + t % CELL;
			if (sea[tile])
			{
				hazard = Math.max(hazard, water.kind(tile) - 1);
			}
		}
		return hazard;
	}

	private void creature(int x, int y, int harmless)
	{
		for (int cy = Math.max(0, (y - CREATURE_REACH) / CELL - 1); cy <= Math.min(ROWS - 1, (y + CREATURE_REACH) / CELL); cy++)
		{
			for (int cx = Math.max(0, (x - CREATURE_REACH) / CELL - 1); cx <= Math.min(COLS - 1, (x + CREATURE_REACH) / CELL); cx++)
			{
				int c = cy * COLS + cx;
				if (node[c] != 0 && distance(c, x, y) <= CREATURE_REACH)
				{
					keel[c] = (byte) Math.max(keel[c], harmless);
				}
			}
		}
	}

	/** From the middle of a cell, in tiles. */
	private static double distance(int c, int x, int y)
	{
		return Math.hypot(c % COLS * CELL + CELL / 2 - x, c / COLS * CELL + CELL / 2 - y);
	}
}
