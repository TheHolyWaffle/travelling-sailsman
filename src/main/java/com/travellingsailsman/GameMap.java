package com.travellingsailsman;

import static net.runelite.api.Constants.REGION_SIZE;

import java.awt.Color;
import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.Set;
import net.runelite.api.IndexDataBase;
import net.runelite.api.gameval.ObjectID;

/**
 * Finds the water on the game's own map, which the client keeps on disk. That way it is never older than the game.
 * Also used by the tools.
 */
public class GameMap
{
	/** Index of the client's map files: one group per 64x64 tiles, with the ground in file 0 and the objects in file 1. */
	public static final int MAPS = 5;
	/** Groups of the client's settings. */
	private static final int OVERLAYS = 4;
	private static final int OBJECTS = 6;
	/** The textures of dangerous water, first and last, in the order of {@link Hazard}. */
	private static final int[][] DANGER = {{159, 169}, {170, 174}, {175, 179}, {180, 184}, {135, 139}};
	/** They don't block the way, but do damage a boat. */
	private static final Set<Integer> POOLS = Set.of(ObjectID.SAILING_FETID_POOL, ObjectID.SAILING_FETID_POOL_2X2, ObjectID.SAILING_FETID_POOL_3X3A,
		ObjectID.SAILING_FETID_POOL_3X3B, ObjectID.SAILING_FETID_POOL_3X3C);
	/** Half the surface is sea; with much less than that, the files must have been read wrong. */
	private static final int LEAST = 1_000_000;

	/** For a region without objects. */
	private static final byte[] NOTHING = {0};

	private final IndexDataBase config;
	private final IndexDataBase maps;
	/** By overlay, as in {@link Water#kind}. */
	private final byte[] kinds = new byte[1 << 16];
	/** By object: its size and whether it is in the way, 0 when not looked up yet. */
	private final int[] objects = new int[1 << 17];
	private final byte[] tiles = new byte[Water.WIDTH * Water.HEIGHT];
	private final BitSet blocked = new BitSet(tiles.length);
	private final BitSet pools = new BitSet(tiles.length);
	/** The regions still to read. */
	private final BitSet left = new BitSet();
	private final MapObjects found = new MapObjects();
	private final Set<Integer> wanted;

	/** @param wanted the objects to remember the places of */
	public GameMap(IndexDataBase config, IndexDataBase maps, Set<Integer> wanted)
	{
		this.config = config;
		this.maps = maps;
		this.wanted = wanted;
		for (int id : wanted)
		{
			found.size(id, width(id, 0), height(id, 0));
		}
		for (int id : config.getFileIds(OVERLAYS))
		{
			kinds[id] = kind(config.loadData(OVERLAYS, id));
		}
		for (int x = Water.X0 / REGION_SIZE; x < Water.X1 / REGION_SIZE; x++)
		{
			for (int y = Water.Y0 / REGION_SIZE; y < Water.Y1 / REGION_SIZE; y++)
			{
				if (maps.getFileIds(x << 8 | y) != null)
				{
					left.set(x << 8 | y);
				}
			}
		}
	}

	/**
	 * Reads on for about this long, and always a bit. What the client is still downloading is left for the next time.
	 *
	 * @return whether everything has been read
	 */
	public boolean read(long nanos)
	{
		long start = System.nanoTime();
		int first = left.nextSetBit(0);
		for (int r = first; r >= 0 && (r == first || System.nanoTime() - start < nanos); r = left.nextSetBit(r + 1))
		{
			byte[] ground = maps.loadData(r, 0);
			byte[] things = ground == null ? null : maps.getFileIds(r).length > 1 ? maps.loadData(r, 1) : NOTHING;
			if (things != null)
			{
				read((r >> 8) * REGION_SIZE, (r & 0xFF) * REGION_SIZE, ByteBuffer.wrap(ground), ByteBuffer.wrap(things));
				left.clear(r);
			}
		}
		return left.isEmpty();
	}

	/** Once everything has been read. */
	public Water water()
	{
		int count = 0;
		for (int i = 0; i < tiles.length; i++)
		{
			if (blocked.get(i))
			{
				tiles[i] = 0;
			}
			count += tiles[i] == 0 ? 0 : 1;
		}
		if (count < LEAST)
		{
			throw new IllegalStateException("only " + count + " tiles of water");
		}
		Water water = new Water(tiles);
		pools.stream().forEach(i -> water.block(Water.X0 + i % Water.WIDTH, Water.Y0 + i / Water.WIDTH, 1, 1));
		return water;
	}

	/** The places of the wanted objects, once everything has been read. */
	public MapObjects objects()
	{
		return found;
	}

	private void read(int baseX, int baseY, ByteBuffer ground, ByteBuffer things)
	{
		boolean[] bridge = new boolean[REGION_SIZE * REGION_SIZE];
		for (int level = 0; level < 2; level++)
		{
			for (int t = 0; t < REGION_SIZE * REGION_SIZE; t++)
			{
				int overlay = 0;
				int settings = 0;
				for (int op = ushort(ground); op != 0; op = ushort(ground))
				{
					if (op == 1)
					{
						ground.get();
						break;
					}
					if (op <= 49)
					{
						overlay = ushort(ground);
					}
					else if (op <= 81)
					{
						settings = op - 49;
					}
				}
				if (level == 1)
				{
					// what is under a bridge is one level up
					bridge[t] = (settings & 2) != 0;
				}
				else if ((settings & 1) == 0 && overlay > 0)
				{
					tiles[Water.index(baseX + t / REGION_SIZE, baseY + t % REGION_SIZE)] = kinds[overlay - 1];
				}
			}
		}
		int id = -1;
		for (int skip = bigSmart(things); skip != 0; skip = bigSmart(things))
		{
			id += skip;
			boolean remember = wanted.contains(id);
			boolean pool = POOLS.contains(id);
			int at = 0;
			for (int next = smart(things); next != 0; next = smart(things))
			{
				at += next - 1;
				int how = ubyte(things);
				int t = at & 0xFFF;
				if (at >> 12 == (bridge[t] ? 1 : 0))
				{
					int x = baseX + t / REGION_SIZE;
					int y = baseY + t % REGION_SIZE;
					int turned = how & 1;
					if (remember)
					{
						found.add(id, x, y, width(id, turned), height(id, turned));
					}
					place(id, pool, how >> 2, turned, x, y);
				}
			}
		}
	}

	private int width(int id, int turned)
	{
		return object(id) >> (turned == 0 ? 8 : 0) & 0xFF;
	}

	private int height(int id, int turned)
	{
		return width(id, 1 - turned);
	}

	private void place(int id, boolean pool, int shape, int turned, int x, int y)
	{
		// not what hangs on a wall, and no roofs
		if (shape >= 4 && shape <= 8 || shape > 11 && shape != 22)
		{
			return;
		}
		int solid = object(id) >> 16;
		if (!pool && (solid == NO || shape == 22 && solid != FLOOR))
		{
			return;
		}
		int width = shape < 9 ? 1 : width(id, turned);
		int height = shape < 9 ? 1 : height(id, turned);
		for (int i = x; i < x + width; i++)
		{
			for (int j = y; j < y + height; j++)
			{
				if (Water.contains(i, j))
				{
					(pool ? pools : blocked).set(Water.index(i, j));
				}
			}
		}
	}

	/** See {@link #objects}. */
	private int object(int id)
	{
		if (objects[id] == 0)
		{
			objects[id] = object(config.loadData(OBJECTS, id));
		}
		return objects[id];
	}

	/** Which kind of water this ground is: textured, and blue on the minimap or greenish when fetid. */
	private static byte kind(byte[] file)
	{
		ByteBuffer in = ByteBuffer.wrap(file);
		int texture = -1;
		int color = -1;
		for (int op = ubyte(in); op != 0; op = ubyte(in))
		{
			if (op == 1)
			{
				skip(in, 3);
			}
			else if (op == 2)
			{
				texture = ubyte(in);
			}
			else if (op == 7)
			{
				color = ubyte(in) << 16 | ushort(in);
			}
		}
		if (texture < 0 || color < 0)
		{
			return 0;
		}
		float hue = Color.RGBtoHSB(color >> 16, color >> 8 & 0xFF, color & 0xFF, null)[0] * 256;
		if (hue < 120 || hue >= 171)
		{
			return 0;
		}
		for (int i = 0; i < DANGER.length; i++)
		{
			if (texture >= DANGER[i][0] && texture <= DANGER[i][1])
			{
				return (byte) (i + 2);
			}
		}
		return 1;
	}

	private static final int NO = 0, FLOOR = 1, YES = 2;

	/** The size of an object, and whether it is in the way: NO, YES, or FLOOR when also as a decoration on the ground. */
	private static int object(byte[] file)
	{
		int width = 1;
		int height = 1;
		int solid = YES;
		boolean hollow = false;
		ByteBuffer in = file == null ? ByteBuffer.allocate(1) : ByteBuffer.wrap(file);
		for (int op = ubyte(in); op != 0; op = ubyte(in))
		{
			if (op == 14)
			{
				width = ubyte(in);
			}
			else if (op == 15)
			{
				height = ubyte(in);
			}
			else if (op == 17)
			{
				solid = NO;
			}
			else if (op == 27)
			{
				solid = FLOOR;
			}
			else if (op == 74)
			{
				// hollow, whatever else it says
				hollow = true;
			}
			else if (!skipOption(op, in))
			{
				// something new, so the rest can't be read; most objects at sea are not in the way
				solid = NO;
				break;
			}
		}
		return (hollow ? NO : solid) << 16 | width << 8 | height;
	}

	private static boolean skipOption(int op, ByteBuffer in)
	{
		switch (op)
		{
			case 18: case 21: case 22: case 23: case 62: case 64: case 73: case 89: case 90: case 94:
				return true;
			case 19: case 28: case 29: case 39: case 69: case 75: case 81: case 91: case 95: case 96:
				return skip(in, 1);
			case 24: case 42: case 61: case 65: case 66: case 67: case 68: case 70: case 71: case 72: case 82:
				return skip(in, 2);
			case 78:
				return skip(in, 4);
			case 93:
				return skip(in, 6);
			case 1:
				return skip(in, 3 * ubyte(in));
			case 5:
				return skip(in, 2 * ubyte(in));
			case 6:
				return skip(in, 5 * ubyte(in));
			case 7: case 40: case 41:
				return skip(in, 4 * ubyte(in));
			case 79:
				return skip(in, 6) && skip(in, 2 * ubyte(in));
			case 77:
				return skip(in, 4) && skip(in, 2 * ubyte(in) + 2);
			case 92:
				return skip(in, 6) && skip(in, 2 * ubyte(in) + 2);
			case 97:
				return skip(in, 4) && skip(in, 3 * ubyte(in) + 3);
			case 98:
				return skip(in, 7) && skip(in, 3 * ubyte(in) + 3);
			case 2: case 30: case 31: case 32: case 33: case 34:
				return skipText(in);
			case 100:
				return skip(in, 2) && skipText(in);
			case 101:
				return skip(in, 13) && skipText(in);
			case 102:
				return skip(in, 15) && skipText(in);
			case 249:
				for (int i = ubyte(in); i > 0; i--)
				{
					int type = ubyte(in);
					skip(in, 3);
					if (type == 1)
					{
						skipText(in);
					}
					else
					{
						skip(in, type == 2 ? 8 : 4);
					}
				}
				return true;
			default:
				return false;
		}
	}

	private static boolean skip(ByteBuffer in, int bytes)
	{
		in.position(in.position() + bytes);
		return true;
	}

	private static boolean skipText(ByteBuffer in)
	{
		while (in.get() != 0)
		{
			// on to the end
		}
		return true;
	}

	private static int ubyte(ByteBuffer in)
	{
		return in.get() & 0xFF;
	}

	private static int ushort(ByteBuffer in)
	{
		return in.getShort() & 0xFFFF;
	}

	/** A number that takes one byte when it is small, and otherwise two. */
	private static int smart(ByteBuffer in)
	{
		return in.get(in.position()) >= 0 ? ubyte(in) : ushort(in) - 0x8000;
	}

	/** A number in as many parts as it takes. */
	private static int bigSmart(ByteBuffer in)
	{
		int sum = 0;
		int part = smart(in);
		for (; part == 0x7FFF; part = smart(in))
		{
			sum += part;
		}
		return sum + part;
	}
}
