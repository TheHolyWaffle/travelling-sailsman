package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

public class PilotTest
{
	private static final Pilot PILOT = new Pilot(TestWorld.WATER, TestWorld.MAP, TestWorld.DATA);
	private static final Pilot.Pose START = new Pilot.Pose(3049.5, 3180.5, 0);

	private static Course course(Route.Leg leg, Pilot.Pose from, BoatSize size, double speed, int hazards)
	{
		return PILOT.chart(new Route(List.of(leg)), from, new Pilot.Sailing(Hull.of(size), speed, hazards), () -> false).next().getCourse();
	}

	private static Route.Leg leg(WorldPoint from, Stop stop, int hazards)
	{
		return TestWorld.PLANNER.build(from, List.of(stop), hazards).next();
	}

	/** Whether part of a boat that sails this way is on land, for a boat that is a little slimmer so that rounding doesn't matter. */
	private static boolean aground(Hull h, double x, double y, double dx, double dy)
	{
		for (double along = h.front() - 0.5; along >= h.front() - h.getLength() + 0.5; along -= 0.5)
		{
			for (double side = -h.getWidth() / 2 + 0.4; side <= h.getWidth() / 2 - 0.4; side += 0.1)
			{
				if (!TestWorld.WATER.isOpen((int) Math.floor(x + dx * along - dy * side), (int) Math.floor(y + dy * along + dx * side)))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Sails all kinds of legs with each boat, and looks at every place along the line whether the boat really fits there. */
	@Test
	public void everyBoatFitsAlongItsLine()
	{
		Stream.of(BoatSize.values()).parallel().forEach(size ->
		{
			Hull hull = Hull.of(size);
			double speed = size == BoatSize.RAFT ? 1.5 : size == BoatSize.SKIFF ? 2 : 3;
			PlayerState p = TestWorld.maxed().boat(size).build();
			List<Stop> stops = TestWorld.stops(p, c -> c.getId() % 5 == 0 && (c.getMaxBoat() == null || size.ordinal() <= c.getMaxBoat().ordinal()));
			Route route = TestWorld.PLANNER.build(PlayerState.PORT_SARIM, TestWorld.order(TestWorld.PLANNER, PlayerState.PORT_SARIM, stops, p, false), 0);
			Pilot.Pose at = START;
			// at a dock the boat lies next to the buoy, but nobody knows how
			boolean docked = false;
			double planned = 0;
			double sailed = 0;
			int places = 0;
			int bends = 0;
			int sharp = 0;
			List<String> aground = new ArrayList<>();
			for (Route.Leg leg : route.getLegs())
			{
				Course c = course(leg, at, size, speed, 0);
				assertNotNull(leg.getStop().title(), c);
				assertTrue("doesn't start at the boat", Math.hypot(c.point(0)[0] - at.getX(), c.point(0)[1] - at.getY()) < 2);
				planned += leg.getTiles();
				sailed += c.length();
				int wrong = 0;
				double[] before = null;
				for (double d = docked ? hull.getLength() : 4; d < c.length() - 0.5; d += 0.5, places++)
				{
					double[] a = c.point(d);
					double[] b = c.point(d + 0.5);
					double length = Math.hypot(b[0] - a[0], b[1] - a[1]);
					if (length < 0.49)
					{
						// around a bend
						continue;
					}
					double dx = (b[0] - a[0]) / length;
					double dy = (b[1] - a[1]) / length;
					// it may be going backwards
					wrong += aground(hull, a[0], a[1], dx, dy) && aground(hull, a[0], a[1], -dx, -dy) ? 1 : 0;
					if (before != null)
					{
						double turn = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dx * before[0] + dy * before[1]))));
						bends += turn > 1 ? 1 : 0;
						sharp += turn > 50 ? 1 : 0;
					}
					before = new double[]{dx, dy};
				}
				if (wrong > 0)
				{
					aground.add(leg.getStop().title() + " " + wrong);
				}
				Stop s = leg.getStop();
				docked = s.isJump();
				at = s.isJump() ? Pilot.Pose.at(s.getEnd()) : c.end();
			}
			System.out.printf("%s: %d legs of %.0f tiles, planned %.0f; aground %s; %d of %d bends are sharp%n", size, route.getLegs().size(), sailed, planned, aground, sharp, bends);
			assertTrue(size + " aground: " + aground, aground.isEmpty());
			assertTrue(sailed + " tiles instead of " + planned, sailed < planned * 1.12);
			assertTrue(sharp + " sharp bends of " + bends, sharp < bends / 10);
		});
	}

	/** The raft only just fits through the river there. */
	@Test
	public void findsTheWayUpARiver()
	{
		Stop duck = TestWorld.stop(TestWorld.DATA.getCharts().get(210));
		WorldPoint sea = new WorldPoint(2404, 3600, 0);
		Course c = course(leg(sea, duck, 0), Pilot.Pose.at(sea), BoatSize.RAFT, 1.5, 0);
		double[] release = c.point(0);
		double least = Double.MAX_VALUE;
		for (double d = 0; d < c.length(); d++)
		{
			double away = Math.hypot(c.point(d)[0] - duck.getTarget().getX(), c.point(d)[1] - duck.getTarget().getY());
			if (away < least)
			{
				least = away;
				release = c.point(d);
			}
		}
		assertTrue("only gets to " + release[0] + ", " + release[1], least < 5);
		assertTrue("and then follows the duck out", c.end().getY() > 3570);
	}

	/** Around the fetid waters to a chart on the other side of them. */
	private static final WorldPoint NEAR_FETID = new WorldPoint(2634, 2882, 0);
	private static final int FETID = Hazard.FETID.bit();

	private static Stop pastFetid()
	{
		return TestWorld.stop(TestWorld.DATA.getCharts().stream().filter(c -> c.getSea().equals("Soul Bay") && c.getHazard() == null).findFirst().get());
	}

	private static void assertSafe(Course c)
	{
		for (WorldPoint p : c.points())
		{
			assertTrue("in fetid water at " + p, TestWorld.isSafe(p, 2, FETID));
		}
	}

	@Test
	public void staysOutOfDanger()
	{
		assertSafe(course(leg(NEAR_FETID, pastFetid(), FETID), new Pilot.Pose(2634.5, 2882.5, 4), BoatSize.SLOOP, 3, FETID));
	}

	/** The line for the sloop may go through water that the raft can't handle, but not once the player is on the raft. */
	@Test
	public void staysOutOfWhatTheNextBoatCannotHandle()
	{
		Boat raft = new Boat(2, BoatSize.RAFT, 1, FETID);
		Stop change = Stop.change(new Swap(new Dock("here", NEAR_FETID, NEAR_FETID, 0, 1, null), raft, 1, null, false));
		// as if the planner knew no better, so that it is up to the pilot
		Route plan = TestWorld.PLANNER.build(NEAR_FETID, List.of(change, pastFetid()), 0);
		Pilot.Pose here = Pilot.Pose.at(NEAR_FETID);
		Course line = PILOT.chart(plan, here, new Pilot.Sailing(Hull.of(BoatSize.SLOOP), 3, 0), () -> false).getLegs().get(1).getCourse();
		assertEquals(course(plan.getLegs().get(1), here, BoatSize.RAFT, 3, FETID).points(), line.points());
		assertNotEquals(course(plan.getLegs().get(1), here, BoatSize.RAFT, 3, 0).points(), line.points());
	}

	/** One line: each leg goes on where the last one ended, without turning around there. */
	@Test
	public void legsJoinUp()
	{
		List<Stop> stops = TestWorld.order(TestWorld.PLANNER, PlayerState.PORT_SARIM, TestWorld.stops(TestWorld.maxed().build(), c -> c.getOcean().equals("Ardent Ocean") && c.getDrink() == null), TestWorld.maxed().build(), false);
		Route plain = TestWorld.PLANNER.build(PlayerState.PORT_SARIM, stops, 0);
		Pilot.Sailing skiff = new Pilot.Sailing(Hull.of(BoatSize.SKIFF), 2, 0);
		Route some = PILOT.chart(plain, START, skiff, () -> false);
		assertTrue("a few at a time", Pilot.isShort(some) && some.getLegs().get(0).getCourse() != null);
		Route route = some;
		while (Pilot.isShort(route))
		{
			route = PILOT.chart(route, null, skiff, () -> false);
		}
		assertSame(some.next().getCourse(), route.next().getCourse());
		List<Course> courses = route.getLegs().stream().map(Route.Leg::getCourse).collect(Collectors.toList());
		for (int i = 1; i < courses.size(); i++)
		{
			assertEquals(courses.get(i - 1).end().getX(), courses.get(i).point(0)[0], 0.001);
			assertEquals(courses.get(i - 1).end().getY(), courses.get(i).point(0)[1], 0.001);
		}

		// back to the same line soon after leaving it, so nothing further on changes
		double[] near = courses.get(0).point(10);
		Route again = PILOT.chart(route, new Pilot.Pose(near[0] + 5, near[1], 0), skiff, () -> false);
		assertFalse(again.next().getCourse() == courses.get(0));
		assertSame(courses.get(courses.size() - 1), again.getLegs().get(courses.size() - 1).getCourse());
		for (int i = 1; i < courses.size(); i++)
		{
			Pilot.Pose before = again.getLegs().get(i - 1).getCourse().end();
			double[] start = again.getLegs().get(i).getCourse().point(0);
			assertEquals("leg " + i, 0, Math.hypot(start[0] - before.getX(), start[1] - before.getY()), 1.5);
		}
	}

	@Test
	public void sailsInTheDirectionsOfTheGame()
	{
		// south is 0, and then clockwise
		assertEquals(0, Hull.heading(0));
		assertEquals(4, Hull.heading(512));
		assertEquals(0, Hull.heading(2047));
		org.junit.Assert.assertArrayEquals(new int[]{0, -8}, Hull.step(0, 2));
		org.junit.Assert.assertArrayEquals(new int[]{-8, 0}, Hull.step(4, 2));
		org.junit.Assert.assertArrayEquals(new int[]{6, 6}, Hull.step(10, 2));
		// the sloop turns near its stern, so most of it is in front
		assertEquals(7, Hull.of(BoatSize.SLOOP).front(), 0);
	}

	@Test
	public void keepsWhatIsLeftOfALine()
	{
		Course c = new Course(new double[]{0, 10, 10, 0, 0}, new double[]{0, 0, 10, 10, -10}, 3);
		assertEquals(50, c.length(), 0);
		assertEquals(13, c.along(11, 3), 0.001);
		assertEquals(1, c.off(11, 3), 0.001);
		assertEquals("it crosses itself there, but the boat has only just started", 0.5, c.along(0.5, 0), 0.001);
		Course left = c.after(13);
		assertEquals(37, left.length(), 0.001);
		org.junit.Assert.assertArrayEquals(c.point(30), left.point(17), 0.001);
		assertEquals(3, left.end().getHeading());
		assertEquals("past the end", 0, c.after(60).length(), 0.001);
	}
}
