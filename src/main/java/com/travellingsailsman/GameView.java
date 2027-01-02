package com.travellingsailsman;

import com.google.common.primitives.Ints;
import java.awt.geom.Point2D;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.Perspective;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;

/** Places in the game view, also in the extra map around the normal area that the GPU plugin and others like it can load. */
final class GameView
{
	/** Nothing closer to the camera than this is drawn. */
	private static final int NEAR = 50;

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

	/** Where to draw a place on the world map, or null when it isn't loaded or is behind the camera. */
	static Point2D onCanvas(Client client, double x, double y)
	{
		LocalPoint at = local(client, x, y);
		if (at == null)
		{
			return null;
		}
		WorldView top = client.getTopLevelWorldView();
		return project(client, (x - top.getBaseX()) * Perspective.LOCAL_TILE_SIZE, (y - top.getBaseY()) * Perspective.LOCAL_TILE_SIZE, height(client, top, at));
	}

	/**
	 * Where to draw something, or null when it is behind the camera.
	 *
	 * @param up how far above the ground
	 */
	static Point2D onCanvas(Client client, WorldView top, LocalPoint p, int up)
	{
		return project(client, p.getX(), p.getY(), height(client, top, p) - up);
	}

	private static int height(Client client, WorldView top, LocalPoint p)
	{
		// the height is only known inside the normal area, and the sea is level
		LocalPoint known = new LocalPoint(Ints.constrainToRange(p.getX(), 0, top.getSizeX() * Perspective.LOCAL_TILE_SIZE - 1),
			Ints.constrainToRange(p.getY(), 0, top.getSizeY() * Perspective.LOCAL_TILE_SIZE - 1), top);
		return Perspective.getTileHeight(client, known, top.getPlane());
	}

	/** Like {@link Perspective#localToCanvas}, but that rounds to whole pixels, which puts bends in a line that is straight. */
	private static Point2D project(Client client, double x, double y, double z)
	{
		boolean gpu = client.isGpu();
		double pitch = gpu ? client.getCameraFpPitch() : client.getCameraPitch() * Perspective.UNIT14;
		double yaw = gpu ? client.getCameraFpYaw() : client.getCameraYaw() * Perspective.UNIT14;
		double dx = x - (gpu ? client.getCameraFpX() : client.getCameraX());
		double dy = y - (gpu ? client.getCameraFpY() : client.getCameraY());
		double dz = z - (gpu ? client.getCameraFpZ() : client.getCameraZ());
		double right = dx * Math.cos(yaw) + dy * Math.sin(yaw);
		double ahead = dy * Math.cos(yaw) - dx * Math.sin(yaw);
		double down = dz * Math.cos(pitch) - ahead * Math.sin(pitch);
		double depth = ahead * Math.cos(pitch) + dz * Math.sin(pitch);
		return depth < NEAR ? null : new Point2D.Double(client.getViewportXOffset() + client.getViewportWidth() / 2.0 + right * client.getScale() / depth,
			client.getViewportYOffset() + client.getViewportHeight() / 2.0 + down * client.getScale() / depth);
	}
}
