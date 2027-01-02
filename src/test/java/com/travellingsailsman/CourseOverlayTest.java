package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.List;
import net.runelite.api.Constants;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.client.callback.RenderCallbackManager;
import org.junit.Before;
import org.junit.Test;

public class CourseOverlayTest
{
	private static final int X = 2600;
	private static final int Y = 2800;

	private final TestCamera camera = new TestCamera(X, Y);
	private final TravellingSailsmanPlugin plugin = mock(TravellingSailsmanPlugin.class);
	private final TravellingSailsmanConfig config = mock(TravellingSailsmanConfig.class, CALLS_REAL_METHODS);
	private final SeaLayer layer = new SeaLayer(camera.client, new RenderCallbackManager());
	private long now;
	private final CourseOverlay overlay = new CourseOverlay(camera.client, plugin, config, layer)
	{
		@Override
		long now()
		{
			return now;
		}
	};
	/** East, and then north; the next leg goes on to the east. */
	private final Course first = new Course(new double[]{X + 30.5, X + 50.5, X + 50.5}, new double[]{Y + 40.5, Y + 40.5, Y + 60.5}, 8);
	private final Course second = new Course(new double[]{X + 50.5, X + 75.5}, new double[]{Y + 60.5, Y + 60.5}, 12);

	@Before
	public void sail()
	{
		when(config.nextColor()).thenReturn(Color.RED);
		when(config.routeColor()).thenReturn(Color.BLUE);
		when(plugin.getHull()).thenReturn(Hull.of(BoatSize.SKIFF));
		when(plugin.boatAsDrawn()).thenReturn(new Pilot.Pose(X + 33.5, Y + 40.5, 12));
		Stop stop = TestWorld.stop(TestWorld.DATA.getCharts().get(0));
		when(plugin.getRoute()).thenReturn(new Route(List.of(new Route.Leg(stop, List.of(), 40, first), new Route.Leg(stop, List.of(), 25, second), new Route.Leg(stop, List.of(), 25))));
	}

	private Color at(BufferedImage image, double x, double y)
	{
		Point2D p = GameView.onCanvas(camera.client, x, y);
		return new Color(image.getRGB((int) p.getX(), (int) p.getY()), true);
	}

	@Test
	public void drawsOneLineFromTheBow()
	{
		BufferedImage image = TestCamera.draw(overlay);
		for (int x = 37; x < 50; x++)
		{
			assertEquals("at " + x, Color.RED, at(image, X + x, Y + 40.5));
		}
		assertEquals(Color.RED, at(image, X + 50.5, Y + 55));
		assertEquals(Color.BLUE, at(image, X + 60, Y + 60.5));
		assertEquals("not under the boat", 0, at(image, X + 34, Y + 40.5).getAlpha());
	}

	@Test
	public void looksTheSameBehindThingsWhenThereAreNone()
	{
		Scene sea = TestCamera.scene(new Tile[4][Constants.EXTENDED_SCENE_SIZE][Constants.EXTENDED_SCENE_SIZE], new int[4][][]);
		when(camera.top.getScene()).thenReturn(sea);
		for (TravellingSailsmanConfig.CourseStyle style : TravellingSailsmanConfig.CourseStyle.values())
		{
			when(config.courseStyle()).thenReturn(style);
			when(config.courseBehind()).thenReturn(false);
			int[] plain = TestCamera.pixels(overlay);
			when(config.courseBehind()).thenReturn(true);
			int[] behind = TestCamera.pixels(overlay);
			for (int i = 0; i < plain.length; i++)
			{
				assertEquals(new Color(plain[i], true).getAlpha(), new Color(behind[i], true).getAlpha(), 3);
			}
		}
	}

	/** The lights cut corners in other places than the line, which are far apart when zoomed in. */
	@Test
	public void lightsInBendsAreCompleteBehindThings()
	{
		Scene sea = TestCamera.scene(new Tile[4][Constants.EXTENDED_SCENE_SIZE][Constants.EXTENDED_SCENE_SIZE], new int[4][][]);
		when(camera.top.getScene()).thenReturn(sea);
		when(camera.client.getScale()).thenReturn(5000);
		when(config.courseStyle()).thenReturn(TravellingSailsmanConfig.CourseStyle.TRACER);
		Course bend = new Course(new double[]{X + 40.5, X + 52, X + 52}, new double[]{Y + 52, Y + 52, Y + 62.5}, 8);
		when(plugin.boatAsDrawn()).thenReturn(new Pilot.Pose(X + 42, Y + 52, 12));
		Stop stop = TestWorld.stop(TestWorld.DATA.getCharts().get(0));
		when(plugin.getRoute()).thenReturn(new Route(List.of(new Route.Leg(stop, List.of(), 22, bend))));
		for (int frame = 0; frame < 50; frame++)
		{
			now = frame * 20_000_000L;
			when(config.courseBehind()).thenReturn(false);
			int[] plain = TestCamera.pixels(overlay);
			when(config.courseBehind()).thenReturn(true);
			int[] behind = TestCamera.pixels(overlay);
			// turning it off drops the picture, and something could be left in it
			int[] again = TestCamera.pixels(overlay);
			for (int i = 0; i < plain.length; i++)
			{
				assertEquals("frame " + frame, plain[i] >>> 24, behind[i] >>> 24, 3);
				assertEquals("left over in frame " + frame, behind[i], again[i]);
			}
		}
	}

	@Test
	public void drawsNothingWhenThereIsNothingToFollow()
	{
		when(plugin.boatAsDrawn()).thenReturn(null);
		assertTrue("ashore", TestCamera.isEmpty(overlay));
		sail();
		when(config.showCourse()).thenReturn(false);
		assertTrue("turned off", TestCamera.isEmpty(overlay));
		when(config.showCourse()).thenReturn(true);
		when(plugin.getRoute()).thenReturn(Route.EMPTY);
		assertTrue("no route", TestCamera.isEmpty(overlay));
	}

	/** Where the line is brightest. */
	private double light(BufferedImage image)
	{
		double best = 0;
		int most = 0;
		for (double x = 36.5; x < 50; x += 0.25)
		{
			Color c = at(image, X + x, Y + 40.5);
			if (c.getAlpha() > most)
			{
				most = c.getAlpha();
				best = x;
			}
		}
		return most < 200 ? 0 : best;
	}

	@Test
	public void lightsRunAlongTheLineAheadOfTheBoat() throws Exception
	{
		when(config.courseStyle()).thenReturn(TravellingSailsmanConfig.CourseStyle.TRACER);
		double before = 0;
		int moved = 0;
		for (int frame = 0; frame < 50; frame++)
		{
			// 30 tiles per second
			now = frame * 20_000_000L;
			BufferedImage image = TestCamera.draw(overlay);
			assertTrue("the rest of the line stays visible", at(image, X + 48, Y + 40.5).getAlpha() > 60);
			double light = light(image);
			if (light > 0 && before > 0 && light > before)
			{
				moved++;
				assertEquals(0.6, light - before, 0.8);
			}
			before = light;
		}
		assertTrue(moved + " steps ahead", moved > 8);

		// sailing on doesn't move the lights
		now = 400_000_000L;
		BufferedImage image = TestCamera.draw(overlay);
		assertFalse(TestCamera.isEmpty(overlay));
		Route route = plugin.getRoute();
		when(plugin.getRoute()).thenReturn(route.withNext(route.next().withCourse(first.after(2))));
		BufferedImage later = TestCamera.draw(overlay);
		assertEquals(at(image, X + 50.5, Y + 50), at(later, X + 50.5, Y + 50));
		assertEquals(light(image), light(later), 0.3);
		PreviewTest.save(image, "tracer");
	}
}
