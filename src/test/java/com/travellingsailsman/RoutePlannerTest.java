package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

public class RoutePlannerTest
{
	private static final RoutePlanner PLANNER = TestWorld.PLANNER;
	private static final WorldPoint START = PlayerState.PORT_SARIM;
	private final PlayerState player = TestWorld.maxed().build();

	private List<Stop> plan(List<Stop> stops, DrinkPolicy drinks, boolean carry)
	{
		return PLANNER.order(START, stops, player, drinks, carry, false, TestWorld.STEPS, () -> false, percent -> { });
	}

	@Test
	public void coversEveryChartAndBeatsNearestFirst()
	{
		List<Stop> stops = TestWorld.stops(player, c -> true);
		long t = System.nanoTime();
		List<Stop> route = plan(stops, DrinkPolicy.SHORTCUT, true);
		long planned = System.nanoTime();
		Route built = PLANNER.build(START, route, 0);
		long done = System.nanoTime();
		assertEquals(new HashSet<>(stops), new HashSet<>(route));
		assertEquals(stops.size(), route.size());
		assertEquals(358, built.charts());
		checkRules(route, true);

		Route nearest = PLANNER.build(START, nearestFirst(stops), 0);
		System.out.printf("all charts: %.0f tiles, nearest first %.0f tiles (%.0f%% shorter); planned in %.1fs, drawn in %.1fs%n", built.tiles(), nearest.tiles(),
			100 - 100 * built.tiles() / nearest.tiles(), (planned - t) / 1e9, (done - planned) / 1e9);
		assertTrue(built.tiles() < nearest.tiles() * 0.9);

		for (DrinkPolicy p : new DrinkPolicy[]{DrinkPolicy.LAST, DrinkPolicy.SKIP})
		{
			List<Stop> s = p == DrinkPolicy.SKIP ? TestWorld.stops(player, c -> c.getDrink() == null || !c.getDrink().movesBoat()) : stops;
			System.out.printf("teleport drinks %-18s %.0f tiles%n", p, PLANNER.build(START, plan(s, p, true), 0).tiles());
		}
	}

	private static List<Stop> nearestFirst(List<Stop> stops)
	{
		List<Chart> left = new ArrayList<>();
		stops.stream().map(Stop::getChart).distinct().forEach(left::add);
		List<Stop> out = new ArrayList<>();
		WorldPoint at = START;
		while (!left.isEmpty())
		{
			WorldPoint from = at;
			Chart c = left.stream().min(java.util.Comparator.comparingInt(x -> x.getBoat().distanceTo2D(from))).get();
			left.remove(c);
			stops.stream().filter(s -> s.getChart() == c).forEach(out::add);
			at = out.get(out.size() - 1).getEnd();
		}
		return out;
	}

	private static void checkRules(List<Stop> route, boolean carry)
	{
		Chart station = null;
		int step = 0;
		for (Stop s : route)
		{
			switch (s.getKind())
			{
				case COLLECT:
					assertEquals(null, station);
					station = s.getChart();
					step = 1;
					break;
				case READING:
					assertEquals(station, s.getChart());
					assertEquals(1, step++);
					break;
				case RETURN:
					assertEquals(station, s.getChart());
					assertEquals(2, step);
					station = null;
					break;
				default:
					assertFalse("teleported with a weather station: " + s, s.isJump() && station != null);
					assertTrue(carry || station == null);
			}
		}
	}

	@Test
	public void respectsStationAndDrinkSettings()
	{
		List<Stop> stops = TestWorld.stops(player, c -> c.getId() % 2 == 0 || c.getDrink() != null || c.getType() == ChartType.WEATHER);
		checkRules(plan(stops, DrinkPolicy.SHORTCUT, false), false);
		List<Stop> last = plan(stops, DrinkPolicy.LAST, true);
		checkRules(last, true);
		boolean jumped = false;
		for (Stop s : last)
		{
			assertFalse(jumped && !s.isJump());
			jumped |= s.isJump();
		}
		assertTrue(jumped);
	}

	@Test
	public void continuesFromTheDrinksPort()
	{
		Chart martini = TestWorld.DATA.getCharts().get(Drink.KGP_MARTINI.getChart());
		Stop s = Stop.of(martini, Stop.Stage.NONE, player).get(0);
		assertTrue(s.isJump());
		Chart near = TestWorld.DATA.getCharts().stream().min(java.util.Comparator.comparingInt(c -> c.getBoat().distanceTo2D(s.getEnd()))).get();
		List<Stop> two = new ArrayList<>(List.of(s));
		two.addAll(Stop.of(near, Stop.Stage.NONE, player));
		Route r = PLANNER.build(martini.getBoat(), two, 0);
		assertTrue("second leg should start at Rellekka: " + r.getLegs().get(1).getTiles(), r.getLegs().get(1).getTiles() < 150);
		assertEquals(PlayerState.PORT_SARIM, TestWorld.maxed().level(50).build().portAfter(TestWorld.DATA.getChart(Drink.FISHIER_STOUT.getChart())));
	}

	/** Both are reached from the same landing; the village is on the way to the tree. */
	@Test
	public void walksToTheNearestChartFirst()
	{
		Chart village = TestWorld.DATA.getCharts().get(81);
		Chart tree = TestWorld.DATA.getCharts().get(99);
		List<Stop> stops = List.of(Stop.of(tree, Stop.Stage.NONE, player).get(0), Stop.of(village, Stop.Stage.NONE, player).get(0));
		List<Stop> order = TestWorld.order(PLANNER, village.getBoat(), stops, player, false);
		assertEquals(List.of(village, tree), order.stream().map(Stop::getChart).collect(java.util.stream.Collectors.toList()));
	}

	/** Leaving it for the way back would save a few tiles. */
	@Test
	public void chartsWhatItPassesInsteadOfComingBack()
	{
		// next to the boat, then a duck to the west and the rest to the east
		int kraken = 340;
		Set<Integer> ids = Set.of(kraken, 328, 158, 163);
		WorldPoint beside = new WorldPoint(1858, 3181, 0);
		List<Stop> route = TestWorld.order(PLANNER, beside, TestWorld.stops(player, c -> ids.contains(c.getId())), player, false);
		assertEquals(List.of(kraken, 328, 158, 163), route.stream().map(s -> s.getChart().getId()).collect(Collectors.toList()));

		List<Stop> later = List.of(route.get(1), route.get(0), route.get(2), route.get(3));
		double saved = PLANNER.build(beside, route, 0).tiles() - PLANNER.build(beside, later, 0).tiles();
		assertTrue(saved + " tiles", saved > 0 && saved < 30);
		// also when a route that leaves it for later is improved
		assertEquals(route, TestWorld.order(PLANNER, beside, later, player, true));
	}

	@Test
	public void picksUpAWeatherChartHalfway()
	{
		Chart w = TestWorld.DATA.getCharts().stream().filter(c -> c.getType() == ChartType.WEATHER).findFirst().get();
		List<Stop> stops = TestWorld.stops(player, c -> c != w && c.getId() < 40);
		stops.addAll(Stop.of(w, Stop.Stage.STATION_EMPTY, player));
		List<Stop> route = plan(stops, DrinkPolicy.SHORTCUT, true);
		assertEquals(stops.size(), route.size());
		int read = route.indexOf(route.stream().filter(s -> s.getChart() == w && s.getKind() == Stop.Kind.READING).findFirst().get());
		int back = route.indexOf(route.stream().filter(s -> s.getChart() == w && s.getKind() == Stop.Kind.RETURN).findFirst().get());
		assertTrue(read < back);
	}

	/** Sails whole legs: what is left of the line is as good as a new one. */
	@Test
	public void trimsTheLineWhileOnCourse()
	{
		int trims = 0;
		int searches = 0;
		for (int id : new int[]{20, 57, 150, 210, 261, 300})
		{
			Chart c = TestWorld.DATA.getCharts().get(id);
			Route route = PLANNER.build(START, Stop.of(c, Stop.Stage.NONE, player).subList(0, 1), 0);
			List<WorldPoint> course = route.next().getPath();
			WorldPoint end = course.get(course.size() - 1);
			for (int i = 1; i < course.size() && !course.get(i - 1).equals(TestWorld.MAP.point(TestWorld.MAP.nearest(c.getBoat()))); i++)
			{
				WorldPoint a = course.get(i - 1);
				WorldPoint b = course.get(i);
				double length = Math.hypot(b.getX() - a.getX(), b.getY() - a.getY());
				for (double at = 7; at < length; at += 7)
				{
					// not exactly on the line
					WorldPoint boat = new WorldPoint((int) (a.getX() + (b.getX() - a.getX()) * at / length) + 2, (int) (a.getY() + (b.getY() - a.getY()) * at / length) - 1, 0);
					Route trimmed = PLANNER.trim(boat, route, 0);
					if (trimmed == null)
					{
						searches++;
						continue;
					}
					trims++;
					assertEquals(boat, trimmed.next().getPath().get(0));
					assertEquals(end, trimmed.next().getPath().get(trimmed.next().getPath().size() - 1));
					assertTrue(trimmed.tiles() < route.tiles());
					if (trims % 10 == 0)
					{
						double fresh = PLANNER.from(boat, route, 0).tiles();
						assertTrue(c.getName() + ": " + trimmed.tiles() + " instead of " + fresh, trimmed.tiles() < fresh * 1.03 + 12);
					}
					route = trimmed;
				}
			}
			assertEquals("off course", null, PLANNER.trim(START.dx(-400), PLANNER.build(START, List.of(route.next().getStop()), 0), 0));
		}
		System.out.println("line trimmed " + trims + " times, searched again " + searches + " times");
		// close to the shore there is not always a straight line ahead
		assertTrue(trims > 8 * searches);
	}

	/** Whatever was planned before. The planner never looks at the time, so a busy computer makes no difference either. */
	@Test
	public void findsTheSameRouteEveryTime()
	{
		List<Stop> stops = TestWorld.stops(player, c -> c.getId() < 60);
		RoutePlanner fresh = new RoutePlanner(TestWorld.MAP, TestWorld.DATA);
		assertEquals(plan(stops, DrinkPolicy.SHORTCUT, true), TestWorld.order(fresh, START, stops, player, false));
	}

	@Test
	public void tellsHowFarItIs()
	{
		List<Integer> percent = Collections.synchronizedList(new ArrayList<>());
		RoutePlanner fresh = new RoutePlanner(TestWorld.MAP, TestWorld.DATA);
		List<Stop> stops = TestWorld.stops(player, c -> c.getId() < 30);
		List<Stop> route = fresh.order(START, stops, player, DrinkPolicy.SHORTCUT, true, false, 20_000, () -> false, percent::add);
		assertEquals("only goes up", new ArrayList<>(new TreeSet<>(percent)), percent);
		assertTrue(percent + "", percent.size() > 50 && percent.get(0) < 10 && percent.get(percent.size() - 1) == 99);
		// nothing left to calculate, and fewer steps
		percent.clear();
		fresh.order(START, route, player, DrinkPolicy.SHORTCUT, true, true, 20_000, () -> false, percent::add);
		assertTrue(percent + "", percent.size() > 50 && percent.get(percent.size() - 1) == 99);
	}

	@Test
	public void warmPlanStaysClose()
	{
		List<Stop> route = plan(TestWorld.stops(player, c -> c.getId() < 200), DrinkPolicy.SHORTCUT, true);
		double before = PLANNER.build(START, route, 0).tiles();
		List<Stop> again = TestWorld.order(PLANNER, START, route, player, true);
		assertTrue(PLANNER.build(START, again, 0).tiles() < before * 1.02);
	}

	private static Boat raft(int port)
	{
		return new Boat(1, BoatSize.RAFT, port, Hazard.ALL);
	}

	private static PlayerState.PlayerStateBuilder skiffAnd(Boat raft)
	{
		return TestWorld.maxed().boat(BoatSize.SKIFF).slot(2).dock(TestWorld.DATA.getDocks().get(1)).spare(raft);
	}

	private static List<Stop> order(PlayerState p, WorldPoint start, java.util.function.Predicate<Chart> which)
	{
		return TestWorld.order(PLANNER, start, TestWorld.stops(p, which), p, false);
	}

	private static List<Stop> switches(List<Stop> route)
	{
		return route.stream().filter(Stop::isSwitch).collect(java.util.stream.Collectors.toList());
	}

	/** Only the charts that need the raft are between the switches, and it ends up at the same dock. */
	@Test
	public void switchesToTheRaftAndBack()
	{
		PlayerState p = skiffAnd(raft(30)).build();
		List<Stop> route = order(p, START, c -> c.getId() % 5 == 0 || p.isTooBig(c));
		List<Stop> switches = switches(route);
		boolean raft = false;
		int small = 0;
		for (Stop s : route)
		{
			if (s.isSwitch())
			{
				raft = !s.getSwap().isBack();
				continue;
			}
			assertEquals(s.getChart().getName(), raft, p.isTooBig(s.getChart()));
			small += raft ? 1 : 0;
		}
		assertEquals(2, small);
		assertEquals("Piscatoris", switches.get(0).getSwap().getDock().getName());
		assertEquals(null, switches.get(0).getSwap().getShipwright());
		if (switches.size() > 1)
		{
			assertEquals(switches.get(0).getSwap().getDock(), switches.get(1).getSwap().getDock());
			assertEquals(BoatSize.SKIFF, switches.get(1).getSwap().getBoat().getSize());
		}
		Route built = PLANNER.build(START, route, p);
		assertEquals(route.size(), built.getLegs().size());
		assertEquals(TestWorld.DATA.getCharts().stream().filter(c -> c.getId() % 5 == 0 || p.isTooBig(c)).count(), built.charts());
		assertTrue(built.getLegs().stream().allMatch(l -> !l.getPath().isEmpty()));
	}

	@Test
	public void fetchesTheRaftFromAShipwright()
	{
		for (int port : new int[]{Boat.LOST, Boat.CAPSIZED})
		{
			PlayerState p = skiffAnd(raft(port)).build();
			Swap swap = switches(order(p, START, p::isTooBig)).get(0).getSwap();
			assertTrue(swap.step(), swap.getShipwright() != null && swap.step().contains("pay the shipwright"));
			// too low for anything but the first two shipwrights
			PlayerState low = skiffAnd(raft(port)).level(9).build();
			assertTrue(List.of("Port Sarim", "The Pandemonium").contains(switches(order(low, START, low::isTooBig)).get(0).getSwap().getDock().getName()));
		}
		// the shipwright has nothing to do with a bottle
		PlayerState bottled = skiffAnd(raft(Boat.BOTTLED)).build();
		Swap release = switches(order(bottled, START, bottled::isTooBig)).get(0).getSwap();
		assertTrue(release.step(), release.step().endsWith(", release your raft from its bottle, then board it"));
		assertEquals(release.getDock().getGangplank(), release.getSpot());
		// docked on the other side of the world, a fee saves a lot of sailing with the raft
		PlayerState far = skiffAnd(raft(1)).build();
		List<Stop> route = order(far, START, far::isTooBig);
		System.out.println("raft at the Pandemonium: " + route.get(0).getSwap().step());
		assertEquals("nothing left to go back for", 1, switches(route).size());
		// docked close to the charts there is nothing to gain
		PlayerState near = skiffAnd(raft(30)).build();
		assertEquals(null, order(near, START, near::isTooBig).get(0).getSwap().getShipwright());
	}

	/** A raft is small enough for Porth Gwenith, but can't have the keel for its water. */
	@Test
	public void leavesOutWhatTheRaftCannotHandle()
	{
		PlayerState sloop = skiffAnd(raft(30)).boat(BoatSize.SLOOP).build();
		Chart gwenith = TestWorld.DATA.getCharts().get(170);
		assertEquals(Filter.Reason.BOAT, TestWorld.everything().build().check(gwenith, sloop));
		assertEquals(null, TestWorld.everything().build().check(TestWorld.DATA.getCharts().get(210), sloop));
	}

	/** Each chart goes to a boat that can do it, and of two rafts the one that is closest. */
	@Test
	public void usesSeveralSmallerBoats()
	{
		Boat skiff = new Boat(3, BoatSize.SKIFF, 29, Hazard.ALL & ~Hazard.CRYSTAL.bit());
		PlayerState p = TestWorld.maxed().boat(BoatSize.SLOOP).slot(2).dock(TestWorld.DATA.getDocks().get(1))
			.spare(raft(1)).spare(skiff).spare(new Boat(4, BoatSize.RAFT, 30, Hazard.ALL)).build();
		for (boolean alone : new boolean[]{true, false})
		{
			List<Stop> route = order(p, START, c -> p.isTooBig(c) || !alone && c.getId() % 9 == 0);
			int boat = 2;
			java.util.Map<Integer, Integer> by = new java.util.HashMap<>();
			for (Stop s : route)
			{
				if (s.isSwitch())
				{
					assertEquals(boat, s.getSwap().getFrom());
					boat = s.getSwap().getBoat().getSlot();
					assertEquals(s.getSwap().isBack(), boat == 2);
				}
				else if (p.isTooBig(s.getChart()))
				{
					by.put(s.getChart().getId(), boat);
				}
				else
				{
					assertEquals(2, boat);
				}
			}
			assertEquals(java.util.Map.of(170, 3, 210, 4, 261, 4), by);
			assertEquals(route.size(), PLANNER.build(START, route, p).getLegs().size());
		}
	}

	@Test
	public void finishesTheTripBeforeReturningToTheMainBoat()
	{
		PlayerState p = skiffAnd(raft(30)).away(raft(30)).build();
		List<Stop> route = order(p, new WorldPoint(2369, 3507, 0), c -> c.getId() < 5 || p.isTooBig(c));
		assertTrue(p.isTooBig(route.get(0).getChart()) && p.isTooBig(route.get(1).getChart()));
		assertTrue(route.get(2).isSwitch() && route.get(2).getSwap().isBack());
		assertEquals(1, switches(route).size());
	}
}
