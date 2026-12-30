package com.travellingsailsman;

import static org.junit.Assert.assertEquals;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;

public class SelectionTest
{
	private static final String SEA = "Arrow Passage";
	private static final Set<String> SEAS = TestWorld.DATA.getRegions().values().stream().flatMap(m -> m.keySet().stream()).collect(Collectors.toSet());
	private static final Selection NONE = new Selection(SEAS, Set.of());
	private static final Selection ALL = new Selection(Set.of(), Set.of());

	private static Set<Chart> planned(Selection s)
	{
		Filter f = TestWorld.everything().excludedRegions(s.getExcludedRegions()).skipped(s.getSkipped()).build();
		return TestWorld.DATA.getCharts().stream().filter(c -> f.check(c, TestWorld.maxed().build()) == null).collect(Collectors.toSet());
	}

	@Test
	public void picksSingleCharts()
	{
		List<Chart> sea = TestWorld.DATA.getRegions().get("Ardent Ocean").get(SEA);
		Selection one = NONE.withChart(sea.get(0), true, TestWorld.DATA);
		assertEquals(Set.of(sea.get(0)), planned(one));
		Selection two = one.withChart(sea.get(1), true, TestWorld.DATA);
		assertEquals(Set.of(sea.get(0), sea.get(1)), planned(two));
		assertEquals("unticking the last ones is the same as no sea", NONE, two.withChart(sea.get(0), false, TestWorld.DATA).withChart(sea.get(1), false, TestWorld.DATA));
		assertEquals("ticking a sea takes all of it", Set.copyOf(sea), planned(one.withSeas(Set.of(SEA), true, TestWorld.DATA)));
		assertEquals(NONE, one.withSeas(Set.of(SEA), false, TestWorld.DATA));
		assertEquals(357, planned(ALL.withChart(sea.get(0), false, TestWorld.DATA)).size());
		assertEquals(ALL, ALL.withChart(sea.get(0), false, TestWorld.DATA).withChart(sea.get(0), true, TestWorld.DATA));
	}
}
