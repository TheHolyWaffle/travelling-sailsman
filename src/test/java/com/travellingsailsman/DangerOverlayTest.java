package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import net.runelite.api.Point;
import org.junit.Before;
import org.junit.Test;

public class DangerOverlayTest
{
	/** Where calm water turns fetid. */
	private static final int X = 2544;
	private static final int Y = 2800;

	private final TestCamera camera = new TestCamera(X, Y);
	private final TravellingSailsmanPlugin plugin = mock(TravellingSailsmanPlugin.class);
	private final DangerOverlay overlay = new DangerOverlay(camera.client, plugin, new TravellingSailsmanConfig()
	{
	});

	@Before
	public void sailWhereItIsFetid()
	{
		when(plugin.isAboard()).thenReturn(true);
		when(plugin.isAvoided(anyInt(), anyInt())).thenAnswer(i -> TestWorld.MAP.isDangerous(i.getArgument(0), i.getArgument(1), Hazard.FETID.bit()));
	}

	@Test
	public void shadesExactlyWhatRoutesAvoid()
	{
		BufferedImage image = TestCamera.draw(overlay);
		int shaded = 0;
		int seen = 0;
		// also past the loaded area
		for (int x = -20; x < TestCamera.SIZE + 20; x++)
		{
			for (int y = -20; y < TestCamera.SIZE + 20; y++)
			{
				Point p = camera.onCanvas(x + 0.5, y + 0.5);
				if (p == null || p.getX() < 0 || p.getY() < 0 || p.getX() >= TestCamera.WIDTH || p.getY() >= TestCamera.WIDTH)
				{
					continue;
				}
				seen++;
				boolean drawn = image.getRGB(p.getX(), p.getY()) != 0;
				assertEquals((X + x) + "," + (Y + y), TestWorld.MAP.isDangerous(X + x, Y + y, Hazard.FETID.bit()), drawn);
				shaded += drawn ? 1 : 0;
			}
		}
		System.out.println("shaded " + shaded + " of " + seen + " tiles");
		assertTrue(shaded > 500 && shaded < seen - 500);
	}

	@Test
	public void showsNothingAshore()
	{
		when(plugin.isAboard()).thenReturn(false);
		for (int rgb : TestCamera.pixels(TestCamera.draw(overlay)))
		{
			assertEquals(0, rgb);
		}
	}
}
