package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import net.runelite.api.coords.LocalPoint;
import org.junit.Test;

public class ReachTest
{
	private static final LocalPoint CENTER = new LocalPoint(51 * 128, 51 * 128, -1);

	/** @param x and y in tiles from the middle of the object */
	private static LocalPoint at(double x, double y)
	{
		return CENTER.plus((int) (x * 128), (int) (y * 128));
	}

	private static boolean charts(ChartType type, double x, double y)
	{
		return new Reach(CENTER, 2, 2, type.getReach()).contains(at(x, y));
	}

	/** Where the game did and didn't allow it, measured while sailing up to them. */
	@Test
	public void matchesTheGame()
	{
		assertTrue(charts(ChartType.DRINK_CRATE, 1.5, -10.75));
		assertFalse(charts(ChartType.DRINK_CRATE, 1.49, -11.75));
		assertTrue(charts(ChartType.DRINK_CRATE, 7.7, -7.96));
		assertFalse(charts(ChartType.DRINK_CRATE, 8.2, -8.46));
		assertTrue(charts(ChartType.SPYGLASS, -0.25, 5.5));
		assertTrue(charts(ChartType.SPYGLASS, 4.45, -4.46));
		assertFalse(charts(ChartType.SPYGLASS, 4.7, -4.71));
		assertFalse(charts(ChartType.CURRENT_DUCK, 4.7, -4.96));
		assertFalse(charts(ChartType.CURRENT_DUCK, 5.24, -4.75));
		assertFalse(charts(ChartType.CURRENT_DUCK, -1.38, 4.92));
		assertTrue(charts(ChartType.CURRENT_DUCK, -0.13, 1.92));
		assertFalse("not known where the player is", new Reach(CENTER, 2, 2, 5).contains(null));
	}

	@Test
	public void drawsTheBorder()
	{
		Reach reach = new Reach(CENTER, 3, 1, 4);
		for (LocalPoint p : reach.outline())
		{
			int dx = p.getX() - CENTER.getX();
			int dy = p.getY() - CENTER.getY();
			assertTrue("just inside", reach.contains(CENTER.plus(dx * 98 / 100, dy * 98 / 100)));
			assertFalse("just outside", reach.contains(CENTER.plus(dx * 102 / 100, dy * 102 / 100)));
		}
	}

	@Test
	public void onLandYouWalkUpToAChart()
	{
		assertEquals(1, Reach.of(TestWorld.DATA.getCharts().get(99)));
		assertEquals(ChartType.SPYGLASS.getReach(), Reach.of(TestWorld.DATA.getCharts().get(81)));
	}
}
