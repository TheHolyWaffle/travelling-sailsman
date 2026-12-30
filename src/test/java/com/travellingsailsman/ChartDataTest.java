package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Set;
import java.util.stream.Collectors;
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
		TestWorld.DATA.getRegions().values().forEach(g -> g.keySet().forEach(k -> assertNotNull(k, TestWorld.DATA.getGroupXp().get(k))));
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
		PlayerState p = TestWorld.maxed().level(30).finished(quests).conchAccess(false).unsafe(TestWorld.ALL_HAZARDS).build();
		Overview o = Overview.of(Overview.Status.READY, p, f, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true);
		assertEquals(java.util.EnumSet.complementOf(java.util.EnumSet.of(ChartType.GENERIC, ChartType.SPYGLASS)), o.getLockedTypes().keySet());
		assertEquals("Locked: needs the quest Prying Times", o.getLockedTypes().get(ChartType.DRINK_CRATE));
		org.junit.Assert.assertFalse(o.getLockedRegions().containsKey("Bay of Sarim"));
		assertTrue(o.getLockedRegions().containsKey("Bonus weather"));
		// everything done is finished, not locked
		PlayerState done = TestWorld.maxed().completed(TestWorld.DATA.getCharts().stream().map(Chart::getId).collect(java.util.stream.Collectors.toSet())).build();
		assertTrue(Overview.of(Overview.Status.READY, done, f, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true).getLockedRegions().isEmpty());
		// hazards only lock a sea once the boat has been seen
		PlayerState unseen = TestWorld.maxed().unsafe(TestWorld.ALL_HAZARDS).gearKnown(false).build();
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
}
