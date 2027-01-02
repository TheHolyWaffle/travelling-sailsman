package com.travellingsailsman;

/** The water of the surface, tile by tile. Also used by the tools. */
public class Water
{
	/** The part of the world it covers, in tiles. */
	public static final int X0 = 960, Y0 = 2048, X1 = 4032, Y1 = 4352;
	static final int WIDTH = X1 - X0, HEIGHT = Y1 - Y0;
	/** Added to the kind of water when something is in the way of a boat there. */
	private static final int OBSTACLE = 0x80;

	private final byte[] tiles;

	/** @param tiles row by row from the south-west, see {@link #toBytes} */
	public Water(byte[] tiles)
	{
		if (tiles.length != WIDTH * HEIGHT)
		{
			throw new IllegalArgumentException(tiles.length + " tiles");
		}
		this.tiles = tiles;
	}

	/** 0 for land, 1 for calm water and 1 + the number of the {@link Hazard}, counted from 1, for dangerous water. */
	public int kind(int x, int y)
	{
		return contains(x, y) ? kind(index(x, y)) : 0;
	}

	/** @param tile its {@link #index} */
	int kind(int tile)
	{
		return tiles[tile] & OBSTACLE - 1;
	}

	/** Whether a boat can be here. */
	boolean isOpen(int x, int y)
	{
		return contains(x, y) && tiles[index(x, y)] > 0;
	}

	/** Puts something in the way of boats. */
	void block(int x, int y, int width, int height)
	{
		for (int i = x; i < x + width; i++)
		{
			for (int j = y; j < y + height; j++)
			{
				if (contains(i, j))
				{
					tiles[index(i, j)] |= (byte) OBSTACLE;
				}
			}
		}
	}

	public byte[] toBytes()
	{
		return tiles.clone();
	}

	static boolean contains(int x, int y)
	{
		return x >= X0 && x < X1 && y >= Y0 && y < Y1;
	}

	static int index(int x, int y)
	{
		return (y - Y0) * WIDTH + x - X0;
	}
}
