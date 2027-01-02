package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.DBTableID.SailingBoatKeel;
import net.runelite.api.gameval.DBTableID.SailingChartingCore;
import net.runelite.api.gameval.DBTableID.SailingDock;
import net.runelite.api.gameval.DBTableID.SailingSea;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;

public class ChartDataTest
{
	@Test
	public void hasEveryChartInItsRegion()
	{
		assertEquals(358, TestWorld.DATA.getCharts().size());
		assertEquals(358, TestWorld.DATA.getByVarbit().size());
		assertEquals(7, TestWorld.DATA.getRegions().size());
		assertEquals(33, TestWorld.DATA.getRegions().get("Miscellaneous").values().stream().mapToInt(java.util.List::size).sum());
		TestWorld.DATA.getRegions().forEach((ocean, g) ->
		{
			assertTrue(ocean, TestWorld.DATA.xp(ocean) > 0);
			g.keySet().forEach(k -> assertTrue(k, TestWorld.DATA.xp(k) > 0));
		});
		Chart c = TestWorld.DATA.getByVarbit().get(VarbitID.SAILING_CHARTING_WEATHER_TROLL_RIMMINGTON_STRAIT_COMPLETE);
		assertEquals(NpcID.SAILING_CHARTING_WEATHER_TROLL, c.getNpcId());
		assertNotNull(c.getSecond());
	}

	@Test
	public void drinksPointAtCrates()
	{
		for (Drink d : Drink.values())
		{
			Chart c = TestWorld.DATA.getCharts().get(d.getChart());
			assertEquals(d.name(), ChartType.DRINK_CRATE, c.getType());
			assertEquals(d.name(), c.getName().toUpperCase().replace(' ', '_'));
		}
	}

	@Test
	public void knowsWhichItemToClick()
	{
		for (Stop s : TestWorld.stops(TestWorld.maxed().build(), c -> true))
		{
			boolean clicksItem = s.getKind() == Stop.Kind.DUCK || s.getKind() == Stop.Kind.READING
				|| s.getKind() == Stop.Kind.CHART && s.getChart().getType() != ChartType.GENERIC;
			assertEquals(s.toString(), clicksItem, !TestWorld.DATA.itemsFor(s).isEmpty());
		}
		Stop slug = TestWorld.stops(TestWorld.maxed().build(), c -> c.getName().equals("Slug Balm")).get(0);
		assertEquals(java.util.Set.of(net.runelite.api.gameval.ItemID.SAILING_CHARTING_DRINK_CRATE_SLUG_BALM), TestWorld.DATA.itemsFor(slug));
	}

	@Test
	public void locksOnlyWhatCannotBeUsed()
	{
		Filter f = TestWorld.everything().build();
		java.util.Set<net.runelite.api.Quest> quests = java.util.EnumSet.of(net.runelite.api.Quest.PANDEMONIUM);
		PlayerState p = TestWorld.maxed().level(30).finished(quests).conchAccess(false).unsafe(Hazard.ALL).build();
		Overview o = Overview.of(Overview.Status.READY, p, f, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true);
		assertEquals(java.util.EnumSet.complementOf(java.util.EnumSet.of(ChartType.GENERIC, ChartType.SPYGLASS)), o.getLockedTypes().keySet());
		assertEquals("Locked: needs the quest Prying Times", o.getLockedTypes().get(ChartType.DRINK_CRATE));
		org.junit.Assert.assertFalse(o.getLockedRegions().containsKey("Bay of Sarim"));
		assertTrue(o.getLockedRegions().containsKey("Bonus weather"));
		// everything done is finished, not locked
		PlayerState done = TestWorld.maxed().completed(TestWorld.DATA.getCharts().stream().map(Chart::getId).collect(java.util.stream.Collectors.toSet())).build();
		assertTrue(Overview.of(Overview.Status.READY, done, f, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true).getLockedRegions().isEmpty());
		// hazards only lock a sea once the boat has been seen
		PlayerState unseen = TestWorld.maxed().unsafe(Hazard.ALL).gearKnown(false).build();
		assertTrue(Overview.of(Overview.Status.READY, unseen, f, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true).getLockedRegions().isEmpty());
	}

	@Test
	public void filterExplainsWhatIsLeftOut()
	{
		Chart ice = TestWorld.DATA.getCharts().stream().filter(c -> c.getHazard() == Hazard.ICE && c.getType() == ChartType.GENERIC).findFirst().get();
		Filter f = TestWorld.everything().build();
		assertNull(f.check(ice, TestWorld.maxed().build()));
		assertEquals(Filter.Reason.GEAR, f.check(ice, TestWorld.maxed().unsafe(Hazard.ICE.bit()).build()));
		assertEquals(Filter.Reason.LEVEL, f.check(ice, TestWorld.maxed().level(20).build()));
		assertEquals(Filter.Reason.DONE, f.check(ice, TestWorld.maxed().completed(Set.of(ice.getId())).build()));
		assertEquals(Filter.Reason.REGION, TestWorld.everything().excludedRegions(Set.of(ice.getGroup())).build().check(ice, TestWorld.maxed().build()));

		Set<Integer> raftOnly = TestWorld.DATA.getCharts().stream()
			.filter(c -> f.check(c, TestWorld.maxed().boat(BoatSize.SLOOP).build()) == Filter.Reason.BOAT).map(Chart::getId).collect(Collectors.toSet());
		assertEquals(Set.of(170, 210, 261), raftOnly);
		assertTrue(TestWorld.DATA.getCharts().stream().filter(c -> f.check(c, TestWorld.maxed().boat(BoatSize.SKIFF).build()) == Filter.Reason.BOAT).count() == 2);

		long jumps = TestWorld.DATA.getCharts().stream()
			.filter(c -> TestWorld.everything().drinks(DrinkPolicy.SKIP).build().check(c, TestWorld.maxed().build()) == Filter.Reason.DRINK).count();
		assertEquals(9, jumps);
	}

	/** The charts when one value in the game's tables is different. */
	private static ChartData with(int table, int row, int column, Object value)
	{
		List<String[]> lines = new ArrayList<>(TestWorld.TABLES);
		lines.removeIf(f -> f[0].equals(table + "") && f[1].equals(row + "") && f[2].equals(column + ""));
		lines.add(new String[]{table + "", row + "", column + "", (value instanceof String ? "s" : "n") + value});
		return TestWorld.data(lines);
	}

	/** The row with this number or text in a column. */
	private static int row(int table, int column, Object value)
	{
		return TestWorld.TABLES.stream().filter(f -> f[0].equals(table + "") && f[2].equals(column + "") && f.length > 3 && f[3].substring(1).equals(value + ""))
			.map(f -> Integer.valueOf(f[1])).findFirst().get();
	}

	@Test
	public void followsWhatTheGameSays()
	{
		int keel = row(SailingBoatKeel.ID, SailingBoatKeel.COL_NAME, "Adamant keel");
		Upgrade crystal = TestWorld.DATA.getUpgrades().get(Hazard.CRYSTAL);
		assertEquals("an adamant keel or better", crystal.getName());
		assertEquals(66, crystal.getSailing());
		// there is one for each size of boat, and the easiest counts
		assertEquals(60, with(SailingBoatKeel.ID, keel, SailingBoatKeel.COL_SAILING_REQUIREMENT, 60).getUpgrades().get(Hazard.CRYSTAL).getSailing());

		int lunar = row(SailingDock.ID, SailingDock.COL_NICE_NAME, "Lunar Isle");
		assertEquals(80, with(SailingDock.ID, lunar, SailingDock.COL_LEVEL_REQUIRED, 80).getDocks().get(31).getLevel());
		assertFalse("a quest that is newer than RuneLite", with(SailingDock.ID, lunar, SailingDock.COL_QUEST_REQUIRED, 9999).getDocks().get(31).isOpen(TestWorld.maxed().build()));

		int sarim = row(SailingSea.ID, SailingSea.COL_NAME, "Bay of Sarim");
		assertEquals(190, TestWorld.DATA.xp("Bay of Sarim"));
		assertEquals(1710, with(SailingSea.ID, sarim, SailingSea.COL_REQUIRED_LEVEL, 38).xp("Bay of Sarim"));
		assertEquals("unknown", 0, with(SailingSea.ID, sarim, SailingSea.COL_REQUIRED_LEVEL, 39).xp("Bay of Sarim"));

		int board = row(SailingChartingCore.ID, SailingChartingCore.COL_UNIQUE_ID, 0);
		assertEquals("the red board", with(SailingChartingCore.ID, board, SailingChartingCore.COL_HINT, "Find the red board.").getChart(0).getPlace());
	}

	@Test
	public void leavesOutWhatItDoesNotKnow()
	{
		int board = row(SailingChartingCore.ID, SailingChartingCore.COL_UNIQUE_ID, 0);
		ChartData renumbered = with(SailingChartingCore.ID, board, SailingChartingCore.COL_UNIQUE_ID, 999);
		assertEquals(357, renumbered.getCharts().size());
		assertNull(renumbered.getChart(0));
		assertNull(renumbered.getChart(999));
		assertEquals("Salvage Station Port Sarim", renumbered.getChart(1).getName());
		assertNull("another kind of chart", with(SailingChartingCore.ID, board, SailingChartingCore.COL_CHARTING_TYPE, 999).getChart(0));
	}

	@Test
	public void promisesNoBonusWhenAChartIsLeftOut()
	{
		PlayerState p = TestWorld.maxed().completed(TestWorld.DATA.getCharts().stream().map(Chart::getId).filter(i -> i > 1).collect(Collectors.toSet())).build();
		int board = row(SailingChartingCore.ID, SailingChartingCore.COL_UNIQUE_ID, 0);
		assertEquals(35, xp(with(SailingChartingCore.ID, board, SailingChartingCore.COL_CHARTING_TYPE, 999), p));
		assertEquals("newer than this version", 35, xp(with(SailingChartingCore.ID, board, SailingChartingCore.COL_UNIQUE_ID, 999), p));
		PlayerState last = p.toBuilder().completed(Stream.concat(p.getCompleted().stream(), Stream.of(0)).collect(Collectors.toSet())).build();
		assertTrue(xp(TestWorld.DATA, last) > 100_000);
	}

	/** For going to the second chart only. */
	private static int xp(ChartData data, PlayerState p)
	{
		Stop stop = Stop.of(data.getChart(1), Stop.Stage.NONE, p).get(0);
		return Overview.xp(new Route(List.of(new Route.Leg(stop, List.of(), 0))), p, data);
	}

	/** Otherwise boats would be sent into it. */
	@Test
	public void refusesWaterItCannotTellApart()
	{
		byte[] tiles = TestWorld.WATER.toBytes();
		for (int i = 0; i < tiles.length; i++)
		{
			tiles[i] = (byte) ((tiles[i] & 0x7F) == Hazard.KELP.ordinal() + 2 ? 1 : tiles[i] & 0x7F);
		}
		assertThrows(IllegalStateException.class, () -> new ChartData(new GameTables(TestWorld.source(TestWorld.TABLES)), TestWorld.OBJECTS, new Water(tiles)));
	}

	@Test
	public void findsObjectsOnTheMap()
	{
		MapObjects objects = new MapObjects();
		objects.size(5, 1, 3);
		WorldPoint bundled = new WorldPoint(100, 100, 0);
		assertNull(objects.find(5, null));
		assertEquals("not on the map", 3, objects.find(5, bundled).getHeight());
		objects.add(5, 300, 300, 3, 1);
		assertEquals("moved", 300, objects.find(5, bundled).getX());
		assertEquals(3, objects.find(5, null).getWidth());
		objects.add(5, 101, 100, 3, 1);
		assertEquals(101, objects.find(5, bundled).getX());
		assertNull("could be either", objects.find(5, null));
	}
}
