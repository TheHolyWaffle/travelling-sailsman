package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

public class SeaMapTest
{
	private static final SeaMap MAP = TestWorld.MAP;

	@Test
	public void everyStopIsReachableAndCloseToWater()
	{
		int[] nodes = TestWorld.DATA.getCharts().stream().mapToInt(c -> MAP.nearest(c.getBoat())).toArray();
		float[] d = MAP.distances(MAP.nearest(PlayerState.PORT_SARIM), nodes, Hazard.ALL);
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

	/** How many tiles of a path are really in danger: paths often run right along the edge. */
	private static int danger(List<WorldPoint> path, int hazards)
	{
		assertFalse("no way there", path.isEmpty());
		int tiles = 0;
		for (int i = 1; i < path.size(); i++)
		{
			WorldPoint a = path.get(i - 1);
			WorldPoint b = path.get(i);
			int length = (int) Math.hypot(b.getX() - a.getX(), b.getY() - a.getY());
			for (int at = 0; at < length; at++)
			{
				WorldPoint p = a.dx((b.getX() - a.getX()) * at / length).dy((b.getY() - a.getY()) * at / length);
				tiles += TestWorld.isSafe(p, 2, hazards) ? 0 : 1;
			}
		}
		return tiles;
	}

	@Test
	public void goesAroundFetidWater()
	{
		WorldPoint a = new WorldPoint(2634, 2882, 0);
		WorldPoint b = new WorldPoint(2089, 2797, 0);
		int fetid = Hazard.FETID.bit();
		assertTrue(danger(MAP.path(a, b, 0), fetid) > 200);
		assertEquals(0, danger(MAP.path(a, b, fetid), fetid));
		// the border is where the water changes, not halfway between charts
		assertTrue(TestWorld.isSafe(new WorldPoint(2590, 2850, 0), 0, fetid));
		assertEquals(1, MAP.toll(2590, 2850, fetid), 0);
		assertTrue(MAP.path(a, b, 0).stream().anyMatch(p -> MAP.toll(p.getX(), p.getY(), fetid) > 50));
		assertTrue(MAP.path(a, b, fetid).stream().allMatch(p -> MAP.toll(p.getX(), p.getY(), fetid) == 1));
	}

	@Test
	public void leavesRoomForAWideBoat()
	{
		// out of a maze of rocks: a raft gets through a strait that is too narrow for a sloop
		WorldPoint a = new WorldPoint(2199, 3484, 0);
		WorldPoint b = new WorldPoint(2101, 3702, 0);
		assertNotEquals(MAP.path(a, b, 0), MAP.path(a, b, 0, 2));
		assertEquals(MAP.path(a, b, 0), MAP.path(a, b, 0, 0));
	}

	@Test
	public void goesAroundCreaturesThatHurt()
	{
		// past the hammerhead sharks north of Crash Island
		WorldPoint a = new WorldPoint(2870, 2745, 0);
		WorldPoint b = new WorldPoint(2945, 2810, 0);
		int wooden = Hazard.creatures(0);
		List<WorldPoint> bold = MAP.path(a, b, 0);
		List<WorldPoint> wary = MAP.path(a, b, wooden);
		System.out.println("sharks: " + danger(bold, wooden) + " tiles, avoiding them " + danger(wary, wooden));
		assertTrue(danger(bold, wooden) > 40);
		assertEquals(0, danger(wary, wooden));
		// a rune keel is enough for them
		assertEquals(0, danger(bold, Hazard.creatures(6)));
		assertEquals(bold, MAP.path(a, b, Hazard.creatures(6)));
		assertEquals("nothing in common with the hazards", 0, wooden & Hazard.ALL);
	}

	/** What the boat can't handle is left out, so what is left must not lead through it. */
	@Test
	public void everyOtherChartHasASafeWay()
	{
		for (Hazard h : Hazard.values())
		{
			safeWay(h.bit());
		}
		safeWay(Hazard.ALL);
	}

	@Test
	public void passesCreaturesOnlyWhenThereIsNoWayAround()
	{
		int creatures = Hazard.creatures(0);
		// the last stretch is unavoidable for a chart that lies among them
		List<String> passing = TestWorld.DATA.getCharts().parallelStream().filter(c -> TestWorld.isSafe(c.getBoat(), 0, creatures))
			.filter(c -> danger(MAP.path(PlayerState.PORT_SARIM, c.getBoat(), creatures), creatures) > 0).map(Chart::getName).collect(Collectors.toList());
		System.out.println("passing creatures: " + passing);
		assertTrue(passing + "", passing.size() <= 3);
	}

	private static void safeWay(int hazards)
	{
		List<Chart> charts = TestWorld.DATA.getCharts().stream().filter(c -> c.getHazard() == null || (hazards & c.getHazard().bit()) == 0).collect(Collectors.toList());
		int[] to = charts.stream().mapToInt(c -> MAP.nearest(c.getBoat())).toArray();
		float[] sailing = MAP.distances(MAP.nearest(PlayerState.PORT_SARIM), to, hazards);
		IntStream.range(0, to.length).parallel().forEach(i ->
		{
			// a chart can lie in the margin that the map keeps
			int danger = danger(MAP.path(PlayerState.PORT_SARIM, charts.get(i).getBoat(), hazards), hazards);
			assertTrue(charts.get(i).getName() + " takes " + danger + " tiles of dangerous water", danger <= 16);
			assertTrue(sailing[i] < SeaMap.UNREACHABLE);
		});
	}
}
