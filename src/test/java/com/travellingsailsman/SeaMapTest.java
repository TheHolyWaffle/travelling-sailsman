package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

public class SeaMapTest
{
	private static final SeaMap MAP = TestWorld.MAP;

	@Test
	public void everyStopIsReachableAndCloseToWater()
	{
		int[] nodes = TestWorld.DATA.getCharts().stream().mapToInt(c -> MAP.nearest(c.getBoat())).toArray();
		float[] d = MAP.distances(MAP.nearest(PlayerState.PORT_SARIM), nodes, TestWorld.ALL_HAZARDS);
		for (int i = 0; i < nodes.length; i++)
		{
			Chart c = TestWorld.DATA.getCharts().get(i);
			assertTrue("unreachable " + c, d[i] < SeaMap.UNREACHABLE);
			int gap = MAP.point(nodes[i]).distanceTo2D(c.getBoat());
			assertTrue(gap + " tiles from water: " + c, gap <= 14);
		}
	}

	@Test
	public void pathsStayOnWater()
	{
		// Catherby to Port Khazard has to go around Ardougne
		WorldPoint a = new WorldPoint(2796, 3408, 0);
		WorldPoint b = new WorldPoint(2300, 3689, 0);
		List<WorldPoint> path = MAP.path(a, b, 0);
		double length = 0;
		int dry = 0;
		int samples = 0;
		for (int i = 1; i < path.size(); i++)
		{
			WorldPoint p = path.get(i - 1);
			WorldPoint q = path.get(i);
			double l = Math.hypot(p.getX() - q.getX(), p.getY() - q.getY());
			length += l;
			for (int s = 0; s <= l; s++, samples++)
			{
				if (!MAP.isSea((int) (p.getX() + (q.getX() - p.getX()) * s / l), (int) (p.getY() + (q.getY() - p.getY()) * s / l)))
				{
					dry++;
				}
			}
		}
		assertTrue("Kandarin is in the way: " + length, length > 1200);
		assertTrue(dry + " of " + samples + " on land", dry <= samples / 100);
		assertFalse(MAP.isSea(3222, 3218));
		assertFalse(MAP.isSea(3212, 3424));
	}

	@Test
	public void avoidsWaterTheBoatCannotHandle()
	{
		// between two calm seas either side of the icy north
		WorldPoint a = new WorldPoint(2142, 3874, 0);
		WorldPoint b = new WorldPoint(2689, 3732, 0);
		int[] to = {MAP.nearest(b)};
		float free = MAP.distances(MAP.nearest(a), to, 0)[0];
		float wary = MAP.distances(MAP.nearest(a), to, Hazard.ICE.bit())[0];
		assertTrue(wary >= free);
		assertEquals(free, MAP.distances(MAP.nearest(a), to, Hazard.KELP.bit())[0], 0.01);
	}
}
