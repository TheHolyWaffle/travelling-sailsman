import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * Turns open water into a coarse navigation graph with one node per 4x4 tiles.
 * Format (gzip): int originX, originY, cols, rows; then two bytes per cell:
 *   first: bit 7 = sea, bits 4-5 = clearance 0..3 of the node tile, bits 0-3 = node tile inside the cell (x + 4y)
 *   second: bits 0-3 = edge to the E, NE, N, NW neighbour; bits 4-6 = hazard of the nearest chart
 */
class SeaGraph
{
	private static final int CELL = 4;
	private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
	private static final int[] DY = {0, 1, 1, 1, 0, -1, -1, -1};

	private final int width;
	private final int cols;
	private final int rows;
	private final boolean[] sea;
	private final byte[] node;
	private final byte[] link;

	private SeaGraph(boolean[][] open)
	{
		width = open[0].length;
		cols = width / CELL;
		rows = open.length / CELL;
		node = new byte[cols * rows];
		link = new byte[cols * rows];
		sea = largest(open);
	}

	static void write(boolean[][] open, List<String[]> charts, File out) throws IOException
	{
		SeaGraph g = new SeaGraph(open);
		g.nodes();
		g.edges();
		g.hazards(charts);
		try (DataOutputStream o = new DataOutputStream(new GZIPOutputStream(new FileOutputStream(out))
		{
			{
				def.setLevel(9);
			}
		}))
		{
			o.writeInt(GameFiles.X0);
			o.writeInt(GameFiles.Y0);
			o.writeInt(g.cols);
			o.writeInt(g.rows);
			o.write(g.node);
			o.write(g.link);
		}
		System.out.println(out.getName() + ": " + out.length() / 1024 + " KB");
	}

	/** The largest connected body of water: the ocean, without lakes and rivers. */
	private boolean[] largest(boolean[][] open)
	{
		int height = open.length;
		int[] queue = new int[width * height];
		boolean[] seen = new boolean[width * height];
		boolean[] best = new boolean[width * height];
		int most = 0;
		for (int s = 0; s < seen.length; s++)
		{
			if (seen[s] || !open[s / width][s % width])
			{
				continue;
			}
			int head = 0;
			int tail = 0;
			queue[tail++] = s;
			seen[s] = true;
			while (head < tail)
			{
				int p = queue[head++];
				for (int d = 0; d < 8; d += 2)
				{
					int x = p % width + DX[d];
					int y = p / width + DY[d];
					if (x >= 0 && y >= 0 && x < width && y < height && open[y][x] && !seen[y * width + x])
					{
						seen[y * width + x] = true;
						queue[tail++] = y * width + x;
					}
				}
			}
			if (tail > most)
			{
				most = tail;
				Arrays.fill(best, false);
				for (int i = 0; i < tail; i++)
				{
					best[queue[i]] = true;
				}
			}
		}
		return best;
	}

	/** How many tiles of open water lie around this one on every side, up to 3. */
	private int clearance(int x, int y)
	{
		for (int r = 1; r <= 3; r++)
		{
			for (int v = y - r; v <= y + r; v++)
			{
				for (int w = x - r; w <= x + r; w++)
				{
					if (w < 0 || v < 0 || w >= width || v >= rows * CELL || !sea[v * width + w])
					{
						return r - 1;
					}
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
				int x = c % cols * CELL + t % CELL;
				int y = c / cols * CELL + t / CELL;
				if (sea[y * width + x])
				{
					int room = clearance(x, y);
					int score = room * 10 + (inner(t % CELL) ? 2 : 0) + (inner(t / CELL) ? 2 : 0);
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
					link[c] |= 1 << d;
				}
			}
		}
	}

	private int neighbour(int c, int d)
	{
		int x = c % cols + DX[d];
		int y = c / cols + DY[d];
		return x < 0 || y < 0 || x >= cols || y >= rows ? -1 : y * cols + x;
	}

	private int tile(int c)
	{
		int t = node[c] & 15;
		return (c / cols * CELL + t / CELL) * width + c % cols * CELL + t % CELL;
	}

	/** Whether water joins two nodes without leaving the box around their cells. */
	private boolean connected(int a, int b)
	{
		int x0 = Math.min(a % cols, b % cols) * CELL;
		int y0 = Math.min(a / cols, b / cols) * CELL;
		int x1 = (Math.max(a % cols, b % cols) + 1) * CELL;
		int y1 = (Math.max(a / cols, b / cols) + 1) * CELL;
		ArrayDeque<Integer> queue = new ArrayDeque<>(List.of(tile(a)));
		Set<Integer> seen = new HashSet<>(queue);
		while (!queue.isEmpty())
		{
			int p = queue.poll();
			if (p == tile(b))
			{
				return true;
			}
			for (int d = 0; d < 8; d += 2)
			{
				int x = p % width + DX[d];
				int y = p / width + DY[d];
				if (x >= x0 && x < x1 && y >= y0 && y < y1 && sea[y * width + x] && seen.add(y * width + x))
				{
					queue.add(y * width + x);
				}
			}
		}
		return false;
	}

	/** Water has the hazard of the nearest chart, which approximates the borders of the seas. */
	private void hazards(List<String[]> charts)
	{
		byte[] hazard = new byte[node.length];
		boolean[] seen = new boolean[node.length];
		ArrayDeque<Integer> queue = new ArrayDeque<>();
		for (String[] c : charts)
		{
			int n = nearest(Integer.parseInt(c[7]) - GameFiles.X0, Integer.parseInt(c[8]) - GameFiles.Y0, c[0]);
			if (!seen[n])
			{
				seen[n] = true;
				hazard[n] = (byte) UpdateData.HAZARDS.indexOf(c[13]);
				queue.add(n);
			}
		}
		while (!queue.isEmpty())
		{
			int c = queue.poll();
			for (int d = 0; d < 8; d++)
			{
				int n = neighbour(c, d);
				if (n >= 0 && !seen[n] && ((d < 4 ? link[c] >> d : link[n] >> d - 4) & 1) != 0)
				{
					seen[n] = true;
					hazard[n] = hazard[c];
					queue.add(n);
				}
			}
		}
		int nodes = 0;
		for (int c = 0; c < node.length; c++)
		{
			if (!seen[c])
			{
				node[c] = 0;
				link[c] = 0;
			}
			else
			{
				nodes++;
			}
			link[c] |= hazard[c] << 4;
		}
		System.out.println(nodes + " nodes");
	}

	private int nearest(int x, int y, String chart)
	{
		int best = -1;
		double least = 100;
		for (int c = 0; c < node.length; c++)
		{
			double d = Math.hypot(c % cols * CELL + 2 - x, c / cols * CELL + 2 - y);
			if (node[c] != 0 && d < least)
			{
				least = d;
				best = c;
			}
		}
		UpdateData.check(best >= 0, "no water near chart " + chart);
		if (least > 15)
		{
			System.out.println("chart " + chart + " is " + Math.round(least) + " tiles from water");
		}
		return best;
	}
}
