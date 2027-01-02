package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.CameraFocusableEntity;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.SpriteID;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetInfo;
import net.runelite.client.game.SpriteManager;
import org.junit.Before;
import org.junit.Test;

public class MinimapOverlayTest
{
	private static final int X = 2600;
	private static final int Y = 2800;
	/** Of the minimap, and its middle on the screen. */
	private static final int SIZE = 152;
	private static final int MIDDLE_X = 500;
	private static final int MIDDLE_Y = 200;

	private final TestCamera camera = new TestCamera(X, Y);
	private final TravellingSailsmanPlugin plugin = mock(TravellingSailsmanPlugin.class);
	private final TravellingSailsmanConfig config = mock(TravellingSailsmanConfig.class, CALLS_REAL_METHODS);
	private final SpriteManager sprites = mock(SpriteManager.class);
	private final MinimapOverlay overlay = new MinimapOverlay(camera.client, plugin, config, sprites);
	private final CameraFocusableEntity focus = mock(CameraFocusableEntity.class);
	private final Widget map = mock(Widget.class);
	/** East, and then north; the next leg goes on to the east. */
	private final Course first = new Course(new double[]{X + 46.5, X + 60.5, X + 60.5}, new double[]{Y + 50.5, Y + 50.5, Y + 58.5}, 8);
	private final Course second = new Course(new double[]{X + 60.5, X + 99.5}, new double[]{Y + 58.5, Y + 58.5}, 12);

	@Before
	public void sail()
	{
		when(config.nextColor()).thenReturn(Color.RED);
		when(config.routeColor()).thenReturn(Color.BLUE);
		when(plugin.getHull()).thenReturn(Hull.of(BoatSize.SKIFF));
		when(plugin.boatAsDrawn()).thenReturn(new Pilot.Pose(X + 50.5, Y + 50.5, 12));
		Stop stop = TestWorld.stop(TestWorld.DATA.getCharts().get(0));
		when(plugin.getRoute()).thenReturn(new Route(List.of(new Route.Leg(stop, List.of(), 22, first), new Route.Leg(stop, List.of(), 39, second), new Route.Leg(stop, List.of(), 25))));

		LocalPoint middle = at(50.5, 50.5);
		when(focus.getCameraFocus()).thenReturn(middle);
		when(focus.getWorldView()).thenReturn(camera.top);
		when(camera.client.getCameraFocusEntity()).thenReturn(focus);
		when(camera.client.getMinimapZoom()).thenReturn(4.0);
		when(camera.client.isResized()).thenReturn(true);
		when(camera.client.getWidget(InterfaceID.ToplevelOsrsStretch.MINIMAP)).thenReturn(map);
		when(camera.client.getWidget(WidgetInfo.RESIZABLE_MINIMAP_STONES_DRAW_AREA)).thenReturn(map);
		when(map.getCanvasLocation()).thenReturn(new Point(MIDDLE_X - SIZE / 2, MIDDLE_Y - SIZE / 2));
		when(map.getWidth()).thenReturn(SIZE);
		when(map.getHeight()).thenReturn(SIZE);
	}

	private static LocalPoint at(double x, double y)
	{
		return new LocalPoint((int) (x * 128), (int) (y * 128), WorldView.TOPLEVEL);
	}

	/** @param x and y in tiles from the south-western corner of the loaded area */
	private Color color(BufferedImage image, double x, double y)
	{
		Point p = Perspective.localToMinimap(camera.client, at(x, y));
		// that rounds in both directions, so look around it
		int best = 0;
		for (int i = -1; i <= 1; i++)
		{
			for (int j = -1; j <= 1; j++)
			{
				int c = image.getRGB(p.getX() + i, p.getY() + j);
				best = (c & 0xFFFFFF) != 0 && new Color(c).getRed() + new Color(c).getBlue() > new Color(best).getRed() + new Color(best).getBlue() ? c : best;
			}
		}
		Color c = new Color(best);
		return c.getRed() > 180 ? Color.RED : c.getBlue() > 180 ? Color.BLUE : null;
	}

	@Test
	public void isWhereTheGamePutsIt() throws Exception
	{
		for (int yaw = 0; yaw < 16384; yaw += 1111)
		{
			when(camera.client.getCameraYawTarget()).thenReturn(yaw);
			for (double zoom : new double[]{2, 4, 6})
			{
				when(camera.client.getMinimapZoom()).thenReturn(zoom);
				BufferedImage image = TestCamera.draw(overlay);
				String when = "turned " + yaw + ", zoom " + zoom;
				assertEquals(when, Color.RED, color(image, 56.5, 50.5));
				assertEquals(when, Color.RED, color(image, 60.5, 54.5));
				assertEquals(when, null, color(image, 50.5, 56.5));
				assertEquals("not under the boat", null, color(image, 48, 50.5));
				if (zoom < 6)
				{
					assertEquals(when, Color.BLUE, color(image, 64.5, 58.5));
				}
				PreviewTest.save(image, "minimap");
			}
		}
	}

	@Test
	public void isCentredOnTheBoatThatThePlayerIsOn()
	{
		WorldView deck = mock(WorldView.class);
		when(deck.getId()).thenReturn(5);
		WorldEntity boat = mock(WorldEntity.class);
		LocalPoint there = at(50.5, 50.5);
		when(boat.transformToMainWorld(any())).thenReturn(there);
		IndexedObjectSet<WorldEntity> boats = TestCamera.set(List.of(boat));
		when(boats.byIndex(5)).thenAnswer(i -> boat);
		when(camera.top.worldEntities()).thenAnswer(i -> boats);
		BufferedImage ashore = TestCamera.draw(overlay);
		when(focus.getWorldView()).thenReturn(deck);
		when(focus.getCameraFocus()).thenReturn(new LocalPoint(300, 300, 5));
		assertTrue(Arrays.equals(TestCamera.pixels(ashore), TestCamera.pixels(TestCamera.draw(overlay))));
	}

	@Test
	public void staysInsideTheMinimap()
	{
		for (boolean loaded : new boolean[]{false, true})
		{
			if (loaded)
			{
				BufferedImage mask = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
				for (int i = 0; i < SIZE * SIZE; i++)
				{
					mask.setRGB(i % SIZE, i / SIZE, Math.hypot(i % SIZE - 75.5, i / SIZE - 75.5) < 30 ? 0 : 0xFF000001);
				}
				when(sprites.getSprite(SpriteID.RESIZEABLE_MODE_MINIMAP_ALPHA_MASK, 0)).thenReturn(mask);
			}
			BufferedImage image = TestCamera.draw(overlay);
			double furthest = 0;
			for (int i = 0; i < TestCamera.WIDTH * TestCamera.WIDTH; i++)
			{
				int x = i % TestCamera.WIDTH;
				int y = i / TestCamera.WIDTH;
				if (image.getRGB(x, y) != 0)
				{
					furthest = Math.max(furthest, Math.hypot(x + 0.5 - MIDDLE_X, y + 0.5 - MIDDLE_Y));
				}
			}
			assertEquals(loaded ? 30 : 76, furthest, 1.5);
		}
	}

	@Test
	public void drawsNothingWhenThereIsNothingToFollow()
	{
		assertFalse(TestCamera.isEmpty(TestCamera.draw(overlay)));
		when(config.showCourse()).thenReturn(false);
		assertFalse("has its own setting", TestCamera.isEmpty(TestCamera.draw(overlay)));
		when(config.courseMinimap()).thenReturn(false);
		assertTrue("turned off", TestCamera.isEmpty(TestCamera.draw(overlay)));
		when(config.courseMinimap()).thenReturn(true);
		when(map.isHidden()).thenReturn(true);
		assertTrue("no minimap", TestCamera.isEmpty(TestCamera.draw(overlay)));
		when(map.isHidden()).thenReturn(false);
		when(plugin.boatAsDrawn()).thenReturn(null);
		assertTrue("ashore", TestCamera.isEmpty(TestCamera.draw(overlay)));
		sail();
		when(plugin.getRoute()).thenReturn(Route.EMPTY);
		assertTrue("no route", TestCamera.isEmpty(TestCamera.draw(overlay)));
	}
}
