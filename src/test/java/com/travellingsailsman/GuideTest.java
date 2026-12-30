package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Set;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;

public class GuideTest
{
	private static final Guide NOTHING = new Guide(Set.of(), Set.of());

	private static Stop stop(ChartType type)
	{
		return TestWorld.stops(TestWorld.maxed().build(), c -> c.getType() == type && !c.onFoot()).get(0);
	}

	@Test
	public void everyChartHasDirections()
	{
		for (Stop s : TestWorld.stops(TestWorld.maxed().build(), c -> true))
		{
			Chart c = s.getChart();
			assertFalse(c.toString(), c.getPlace().isEmpty() || c.getPlace().contains("["));
			assertEquals(c.toString(), c.getType() == ChartType.MERMAID_GUIDE, !c.getAnswer().isEmpty());
			assertFalse(NOTHING.step(s, TestWorld.DATA, true).contains("null"));
			assertFalse(Guide.UNKNOWN.step(s, TestWorld.DATA, true).isEmpty());
			assertNull("can't tell, so no warning", Guide.UNKNOWN.missing(s, TestWorld.DATA));
		}
	}

	@Test
	public void followsWhatYouCarry()
	{
		Stop crate = stop(ChartType.DRINK_CRATE);
		assertTrue(NOTHING.missing(crate, TestWorld.DATA).contains("crowbar"));
		Guide bottle = new Guide(TestWorld.DATA.itemsFor(crate), Set.of());
		assertEquals("Drink the bottle in your inventory", bottle.step(crate, TestWorld.DATA, true));
		assertNull("the crate is already open", bottle.missing(crate, TestWorld.DATA));

		Stop dive = stop(ChartType.MERMAID_GUIDE);
		Set<Integer> gear = Set.of(ItemID.HUNDRED_PIRATE_DIVING_HELMET, ItemID.HUNDRED_PIRATE_DIVING_BACKPACK);
		assertTrue(new Guide(gear, Set.of()).step(dive, TestWorld.DATA, true).startsWith("Put on your diving gear"));
		assertTrue(new Guide(Set.of(), gear).step(dive, TestWorld.DATA, true).startsWith("Ask the mermaid"));
		assertNull(new Guide(Set.of(), Set.of(ItemID.MEDALLION_OF_THE_DEEP)).missing(dive, TestWorld.DATA));
		assertNotNull("half the gear is not enough", new Guide(Set.of(ItemID.HUNDRED_PIRATE_DIVING_HELMET), Set.of()).missing(dive, TestWorld.DATA));
		assertTrue(NOTHING.step(dive, TestWorld.DATA, true).contains(dive.getChart().getAnswer()));
		assertFalse(NOTHING.step(dive, TestWorld.DATA, false).contains(dive.getChart().getAnswer()));
	}
}
