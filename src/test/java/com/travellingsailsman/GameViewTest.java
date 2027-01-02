package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.when;

import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import org.junit.Test;

public class GameViewTest
{
	private static final int X = 2600;
	private static final int Y = 2800;

	private final TestCamera camera = new TestCamera(X, Y);

	/** @param pitch and yaw as the game has them, 16384 for a full turn */
	private void look(boolean gpu, int pitch, int yaw)
	{
		when(camera.client.isGpu()).thenReturn(gpu);
		when(camera.client.getCameraPitch()).thenReturn(pitch);
		when(camera.client.getCameraYaw()).thenReturn(yaw);
		when(camera.client.getCameraFpPitch()).thenReturn((float) (pitch * Perspective.UNIT14));
		when(camera.client.getCameraFpYaw()).thenReturn((float) (yaw * Perspective.UNIT14));
		when(camera.client.getCameraFpX()).thenReturn((float) TestCamera.SIZE * 64);
		when(camera.client.getCameraFpY()).thenReturn((float) TestCamera.SIZE * 64);
		when(camera.client.getCameraFpZ()).thenReturn(-9000f);
		when(camera.client.getViewportXOffset()).thenReturn(4);
		when(camera.client.getViewportYOffset()).thenReturn(7);
	}

	@Test
	public void isWhereTheGameDrawsIt()
	{
		int seen = 0;
		for (int i = 0; i < 64; i++)
		{
			look(i % 2 == 0, 1000 + i * 40, i * 256);
			for (int x = 0; x < TestCamera.SIZE; x += 7)
			{
				for (int y = 0; y < TestCamera.SIZE; y += 7)
				{
					Point game = camera.onCanvas(x, y);
					if (!camera.isVisible(game))
					{
						continue;
					}
					Point2D ours = GameView.onCanvas(camera.client, X + x, Y + y);
					assertNotNull(x + "," + y, ours);
					seen++;
					assertEquals(game.getX(), ours.getX(), 1.5);
					assertEquals(game.getY(), ours.getY(), 1.5);
				}
			}
		}
		assertTrue(seen + " places", seen > 2000);
	}

	@Test
	public void whatIsStraightLooksStraight()
	{
		int[] lines = new int[2];
		for (int i = 0; i < 64; i++)
		{
			look(i % 2 == 0, 1000, i * 256);
			Point2D from = GameView.onCanvas(camera.client, X + 47.25, Y + 40.5);
			Point2D to = GameView.onCanvas(camera.client, X + 60.75, Y + 71);
			lines[i % 2] += from != null && to != null ? 1 : 0;
			for (double t = 0; t < 1 && from != null && to != null; t += 1 / 33.0)
			{
				Point2D p = GameView.onCanvas(camera.client, X + 47.25 + 13.5 * t, Y + 40.5 + 30.5 * t);
				assertEquals(0, Line2D.ptLineDist(from.getX(), from.getY(), to.getX(), to.getY(), p.getX(), p.getY()), 0.001);
			}
		}
		assertTrue(lines[0] + " and " + lines[1] + " lines", lines[0] > 5 && lines[1] > 5);
	}
}
