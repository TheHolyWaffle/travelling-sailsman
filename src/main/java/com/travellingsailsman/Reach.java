package com.travellingsailsman;

import java.util.ArrayList;
import java.util.List;
import lombok.Value;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;

/**
 * The area from which something can be charted: everywhere the player is within range of its edge, in a straight line.
 * The game doesn't tell the ranges. They were measured with the "Reach" lines in the debug log.
 */
@Value
class Reach
{
	private static final int CALM_SPOT = 2;
	static final int DUCK_END = 10;
	private static final int CORNER_STEPS = 8;

	LocalPoint center;
	/** Size of the object itself, in tiles. */
	int sizeX;
	int sizeY;
	/** In tiles. */
	int range;

	static Reach of(GameObject object, Chart chart)
	{
		return new Reach(object.getLocalLocation(), object.sizeX(), object.sizeY(), of(chart));
	}

	static Reach of(NPC npc, Chart chart)
	{
		return new Reach(npc.getLocalLocation(), 1, 1, of(chart));
	}

	/** From what is known beforehand, so also while the object or NPC isn't loaded. Null when it is too far away to see. */
	static Reach of(Client client, Chart chart)
	{
		WorldPoint at = chart.getLocation();
		LocalPoint center = GameView.local(client, at.getX() + chart.getWidth() / 2.0, at.getY() + chart.getHeight() / 2.0);
		return center == null ? null : new Reach(center, chart.getWidth(), chart.getHeight(), of(chart));
	}

	/** For stops that are just a place at sea. Null when it is too far away to see. */
	static Reach of(Client client, Stop stop)
	{
		LocalPoint center = GameView.local(client, stop.getTarget().getX() + 0.5, stop.getTarget().getY() + 0.5);
		return center == null ? null : new Reach(center, 1, 1, of(stop));
	}

	/** How far to reach for a stop that is just a place at sea. */
	static int of(Stop spot)
	{
		return spot.getKind() == Stop.Kind.DUCK_END ? DUCK_END : CALM_SPOT;
	}

	/** How far to reach for this chart. Ashore you simply walk up to it, except that a spyglass works from a distance. */
	static int of(Chart chart)
	{
		return chart.onFoot() && chart.getType() != ChartType.SPYGLASS ? 1 : chart.getType().getReach();
	}

	/** @param player in the same world view as the center; null when unknown */
	boolean contains(LocalPoint player)
	{
		if (player == null)
		{
			return false;
		}
		int half = Perspective.LOCAL_HALF_TILE_SIZE;
		int dx = Math.max(0, Math.abs(player.getX() - center.getX()) - sizeX * half);
		int dy = Math.max(0, Math.abs(player.getY() - center.getY()) - sizeY * half);
		return Math.hypot(dx, dy) <= range * Perspective.LOCAL_TILE_SIZE;
	}

	/** The border of the area: the object's own tiles, grown by the range, with round corners. */
	List<LocalPoint> outline()
	{
		List<LocalPoint> points = new ArrayList<>();
		int half = Perspective.LOCAL_HALF_TILE_SIZE;
		int radius = range * Perspective.LOCAL_TILE_SIZE;
		int[][] corners = {{1, 1}, {-1, 1}, {-1, -1}, {1, -1}};
		for (int c = 0; c < corners.length; c++)
		{
			for (int i = 0; i <= CORNER_STEPS; i++)
			{
				double angle = Math.PI / 2 * (c + (double) i / CORNER_STEPS);
				points.add(center.plus(corners[c][0] * sizeX * half + (int) Math.round(radius * Math.cos(angle)),
					corners[c][1] * sizeY * half + (int) Math.round(radius * Math.sin(angle))));
			}
		}
		return points;
	}
}
