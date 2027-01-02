package com.travellingsailsman;

import lombok.Value;
import net.runelite.api.Perspective;
import net.runelite.api.WorldEntityConfig;

/** The outline of a boat: a rectangle around the point it turns on, which is not always its middle. In tiles. */
@Value
class Hull
{
	/** The angles the game has for which way something faces, per heading. South is 0, west a quarter turn further. */
	static final int ANGLE = 128;
	/** The ways a boat can sail. */
	static final int HEADINGS = 16;
	private static final double TILE = Perspective.LOCAL_TILE_SIZE;

	/** Sideways from the point it turns on to the middle. */
	double offset;
	/** From that point to the middle along the boat; less than 0 is towards the bow. */
	double back;
	double width;
	double length;

	/** By what the game has for a boat of the player. */
	static Hull of(WorldEntityConfig c)
	{
		return new Hull(c.getBoundsX() / TILE, c.getBoundsY() / TILE, c.getBoundsWidth() / TILE, c.getBoundsHeight() / TILE);
	}

	/** A boat of this size, or the largest when it isn't known. */
	static Hull of(BoatSize size)
	{
		return size == BoatSize.RAFT ? new Hull(0, 0, 1, 3) : size == BoatSize.SKIFF ? new Hull(0, 0, 2, 5) : new Hull(0, -2, 3, 10);
	}

	/** From the point it turns on to the bow. */
	double front()
	{
		return length / 2 - back;
	}

	/** From the point it turns on to its furthest corner. */
	double reach()
	{
		return Math.hypot(Math.abs(offset) + width / 2, Math.abs(back) + length / 2);
	}

	/** Points all over the boat and a bit around it, close enough together to not miss a tile: x and y in turns. */
	double[] points(double heading, double margin)
	{
		double angle = heading * Math.PI * 2 / HEADINGS;
		double cos = Math.cos(angle);
		double sin = Math.sin(angle);
		double w = width + 2 * margin;
		double l = length + 2 * margin;
		int across = (int) Math.ceil(w / 0.75) + 1;
		int along = (int) Math.ceil(l / 0.75) + 1;
		double[] points = new double[across * along * 2];
		for (int i = 0, n = 0; i < across; i++)
		{
			for (int j = 0; j < along; j++)
			{
				double x = offset + w * ((double) i / (across - 1) - 0.5);
				double y = back + l * ((double) j / (along - 1) - 0.5);
				points[n++] = cos * x + sin * y;
				points[n++] = cos * y - sin * x;
			}
		}
		return points;
	}

	/** The nearest heading to the way a boat faces. */
	static int heading(int orientation)
	{
		return Math.floorMod(Math.round((float) orientation / ANGLE), HEADINGS);
	}

	/**
	 * How far a boat gets in a tick, in quarter tiles. The game rounds to those, so the direction isn't exactly that of
	 * the heading, and changes a little with the speed.
	 *
	 * @param speed in tiles per tick
	 */
	static int[] step(int heading, double speed)
	{
		double angle = heading * Math.PI * 2 / HEADINGS;
		return new int[]{quarters(-Math.sin(angle) * speed), quarters(-Math.cos(angle) * speed)};
	}

	private static int quarters(double tiles)
	{
		return (int) (Math.signum(tiles) * Math.round(Math.round(Math.abs(tiles) * TILE) * 4 / TILE));
	}
}
