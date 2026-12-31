package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

public class RoutePlannerTest
{
	private static final RoutePlanner PLANNER = new RoutePlanner(TestWorld.MAP, TestWorld.DATA);
	private static final WorldPoint START = PlayerState.PORT_SARIM;
	private final PlayerState player = TestWorld.maxed().build();

	private List<Stop> plan(List<Stop> stops, DrinkPolicy drinks, boolean carry, int millis)
	{
		return PLANNER.order(START, stops, 0, drinks, carry, false, millis, () -> false);
	}

	@Test
	public void coversEveryChartAndBeatsNearestFirst()
	{
		List<Stop> stops = TestWorld.stops(player, c -> true);
		long t = System.nanoTime();
		List<Stop> route = plan(stops, DrinkPolicy.SHORTCUT, true, 2000);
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
			System.out.printf("teleport drinks %-18s %.0f tiles%n", p, PLANNER.build(START, plan(s, p, true, 2000), 0).tiles());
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
		checkRules(plan(stops, DrinkPolicy.SHORTCUT, false, 600), false);
		List<Stop> last = plan(stops, DrinkPolicy.LAST, true, 600);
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
		assertEquals(PlayerState.PORT_SARIM, TestWorld.maxed().level(50).build().portAfter(Drink.FISHIER_STOUT));
	}

	/** Both are reached from the same landing; the village is on the way to the tree. */
	@Test
	public void walksToTheNearestChartFirst()
	{
		Chart village = TestWorld.DATA.getCharts().get(81);
		Chart tree = TestWorld.DATA.getCharts().get(99);
		List<Stop> stops = List.of(Stop.of(tree, Stop.Stage.NONE, player).get(0), Stop.of(village, Stop.Stage.NONE, player).get(0));
		List<Stop> order = PLANNER.order(village.getBoat(), stops, 0, DrinkPolicy.SHORTCUT, true, false, 100, () -> false);
		assertEquals(List.of(village, tree), order.stream().map(Stop::getChart).collect(java.util.stream.Collectors.toList()));
	}

	@Test
	public void picksUpAWeatherChartHalfway()
	{
		Chart w = TestWorld.DATA.getCharts().stream().filter(c -> c.getType() == ChartType.WEATHER).findFirst().get();
		List<Stop> stops = TestWorld.stops(player, c -> c != w && c.getId() < 40);
		stops.addAll(Stop.of(w, Stop.Stage.STATION_EMPTY, player));
		List<Stop> route = plan(stops, DrinkPolicy.SHORTCUT, true, 200);
		assertEquals(stops.size(), route.size());
		int read = route.indexOf(route.stream().filter(s -> s.getChart() == w && s.getKind() == Stop.Kind.READING).findFirst().get());
		int back = route.indexOf(route.stream().filter(s -> s.getChart() == w && s.getKind() == Stop.Kind.RETURN).findFirst().get());
		assertTrue(read < back);
	}

	@Test
	public void warmPlanStaysClose()
	{
		List<Stop> route = plan(TestWorld.stops(player, c -> c.getId() < 200), DrinkPolicy.SHORTCUT, true, 1500);
		double before = PLANNER.build(START, route, 0).tiles();
		List<Stop> again = PLANNER.order(START, route, 0, DrinkPolicy.SHORTCUT, true, true, 300, () -> false);
		assertTrue(PLANNER.build(START, again, 0).tiles() < before * 1.02);
	}
}
