package com.travellingsailsman;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.runelite.api.Quest;
import net.runelite.api.gameval.ItemID;

/** Shared fixtures. */
class TestWorld
{
	static final ChartData DATA = new ChartData();
	static final SeaMap MAP = new SeaMap();
	/** Carries everything but the crowbar. */
	static final Guide GUIDE = new Guide(Set.of(ItemID.SAILING_CHARTING_SPYGLASS, ItemID.SAILING_CHARTING_CURRENT_DUCK, ItemID.MEDALLION_OF_THE_DEEP), Set.of());
	static final int ALL_HAZARDS = 31;

	static PlayerState.PlayerStateBuilder maxed()
	{
		return PlayerState.builder().level(99).finished(EnumSet.allOf(Quest.class)).conchAccess(true)
			.completed(Collections.emptySet()).unsafe(0).boat(BoatSize.RAFT).gearKnown(true);
	}

	static Filter.FilterBuilder everything()
	{
		return Filter.builder().excludedRegions(Set.of()).types(EnumSet.allOf(ChartType.class)).skipped(Set.of())
			.boost(0).drinks(DrinkPolicy.SHORTCUT).harmfulDrinks(true);
	}

	static List<Stop> stops(PlayerState p, Predicate<Chart> which)
	{
		List<Stop> out = new ArrayList<>();
		DATA.getCharts().stream().filter(which).forEach(c -> out.addAll(Stop.of(c, Stop.Stage.NONE, p)));
		return out;
	}
}
