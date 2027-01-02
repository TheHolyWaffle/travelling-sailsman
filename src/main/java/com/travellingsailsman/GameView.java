package com.travellingsailsman;

import com.google.common.primitives.Ints;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;

/** Places in the game view, also in the extra map around the normal area that the GPU plugin and others like it can load. */
final class GameView
{
	private GameView()
	{
	}

	/** How much extra map is loaded on each side of the normal area, in tiles. Depends on the settings of the GPU plugin. */
	static int beyond(Client client)
	{
		return client.getExpandedMapLoading() * Constants.CHUNK_SIZE;
	}

	/** A place on the world map, where whole numbers are the corners of tiles. Null when that part of the map isn't loaded. */
	static LocalPoint local(Client client, double x, double y)
	{
		WorldView top = client.getTopLevelWorldView();
		if (top == null || top.isInstance())
		{
			return null;
		}
		int beyond = beyond(client);
		double sceneX = x - top.getBaseX();
		double sceneY = y - top.getBaseY();
		return sceneX < -beyond || sceneY < -beyond || sceneX > top.getSizeX() + beyond || sceneY > top.getSizeY() + beyond ? null
			: new LocalPoint((int) (sceneX * Perspective.LOCAL_TILE_SIZE), (int) (sceneY * Perspective.LOCAL_TILE_SIZE), top);
	}

	/**
	 * Where to draw something, or null when it is behind the camera.
	 *
	 * @param up how far above the ground
	 */
	static Point onCanvas(Client client, WorldView top, LocalPoint p, int up)
	{
		// the height is only known inside the normal area, and the sea is level
		LocalPoint known = new LocalPoint(Ints.constrainToRange(p.getX(), 0, top.getSizeX() * Perspective.LOCAL_TILE_SIZE - 1),
			Ints.constrainToRange(p.getY(), 0, top.getSizeY() * Perspective.LOCAL_TILE_SIZE - 1), top);
		return Perspective.localToCanvas(client, p.getX(), p.getY(), Perspective.getTileHeight(client, known, top.getPlane()) - up);
	}
}
