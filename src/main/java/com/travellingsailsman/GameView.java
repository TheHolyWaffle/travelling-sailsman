package com.travellingsailsman;

import com.google.common.primitives.Ints;
import java.awt.geom.Point2D;
import lombok.Getter;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.Perspective;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;

/** Places in the game view, also in the extra map around the normal area that the GPU plugin and others like it can load. */
final class GameView
{
	/** Nothing closer to the camera than this is drawn. */
	static final int NEAR = 50;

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

	/** How high the ground or the sea is; less is higher. */
	static int height(Client client, WorldView top, LocalPoint p)
	{
		// the height is only known inside the normal area, and the sea is level
		LocalPoint known = new LocalPoint(Ints.constrainToRange(p.getX(), 0, top.getSizeX() * Perspective.LOCAL_TILE_SIZE - 1),
			Ints.constrainToRange(p.getY(), 0, top.getSizeY() * Perspective.LOCAL_TILE_SIZE - 1), top);
		return Perspective.getTileHeight(client, known, top.getPlane());
	}

	private static Point2D project(Client client, double x, double y, double z)
	{
		double[] at = new double[2];
		return new Camera(client).project(x, y, z, at) ? new Point2D.Double(client.getViewportXOffset() + at[0], client.getViewportYOffset() + at[1]) : null;
	}

	/** Where the camera is during one frame. */
	static final class Camera
	{
		@Getter
		private final double x;
		@Getter
		private final double y;
		private final double z;
		private final double pitchSin;
		private final double pitchCos;
		private final double yawSin;
		private final double yawCos;
		private final double middleX;
		private final double middleY;
		private final double scale;

		Camera(Client client)
		{
			boolean gpu = client.isGpu();
			double pitch = gpu ? client.getCameraFpPitch() : client.getCameraPitch() * Perspective.UNIT14;
			double yaw = gpu ? client.getCameraFpYaw() : client.getCameraYaw() * Perspective.UNIT14;
			x = gpu ? client.getCameraFpX() : client.getCameraX();
			y = gpu ? client.getCameraFpY() : client.getCameraY();
			z = gpu ? client.getCameraFpZ() : client.getCameraZ();
			pitchSin = Math.sin(pitch);
			pitchCos = Math.cos(pitch);
			yawSin = Math.sin(yaw);
			yawCos = Math.cos(yaw);
			middleX = client.getViewportWidth() / 2.0;
			middleY = client.getViewportHeight() / 2.0;
			scale = client.getScale();
		}

		/**
		 * Like {@link Perspective#localToCanvas}, but that rounds to whole pixels, which puts bends in a line that is straight.
		 *
		 * @param at gets where it is in the game view
		 * @return false when it is behind the camera
		 */
		boolean project(double px, double py, double pz, double[] at)
		{
			double dx = px - x;
			double dy = py - y;
			double dz = pz - z;
			double right = dx * yawCos + dy * yawSin;
			double ahead = dy * yawCos - dx * yawSin;
			double down = dz * pitchCos - ahead * pitchSin;
			double depth = depth(px, py, pz);
			at[0] = middleX + right * scale / depth;
			at[1] = middleY + down * scale / depth;
			return depth >= NEAR;
		}

		/** How far in front of the camera this is. */
		double depth(double px, double py, double pz)
		{
			return ((py - y) * yawCos - (px - x) * yawSin) * pitchCos + (pz - z) * pitchSin;
		}
	}
}
