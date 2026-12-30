package com.travellingsailsman;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.gameval.ItemID;

/** What you need with you. Everything here can be taken from the cargo hold of your boat. */
@Getter
@RequiredArgsConstructor
enum Tool
{
	SPYGLASS("spyglass", ChartType.SPYGLASS),
	CROWBAR("crowbar", ChartType.DRINK_CRATE),
	DUCK("current duck", ChartType.CURRENT_DUCK),
	DIVING_GEAR("diving gear", ChartType.MERMAID_GUIDE);

	private final String label;
	private final ChartType type;

	/** @param items everything carried or worn */
	boolean isIn(Set<Integer> items)
	{
		switch (this)
		{
			case SPYGLASS:
				return items.contains(ItemID.SAILING_CHARTING_SPYGLASS);
			case CROWBAR:
				return items.contains(ItemID.SAILING_CHARTING_CROWBAR);
			case DUCK:
				return items.contains(ItemID.SAILING_CHARTING_CURRENT_DUCK);
			default:
				return items.contains(ItemID.MEDALLION_OF_THE_DEEP)
					|| items.contains(ItemID.HUNDRED_PIRATE_DIVING_HELMET) && items.contains(ItemID.HUNDRED_PIRATE_DIVING_BACKPACK);
		}
	}

	/** Every item that can count as a tool. */
	static final Set<Integer> ITEMS = Set.of(ItemID.SAILING_CHARTING_SPYGLASS, ItemID.SAILING_CHARTING_CROWBAR, ItemID.SAILING_CHARTING_CURRENT_DUCK,
		ItemID.MEDALLION_OF_THE_DEEP, ItemID.HUNDRED_PIRATE_DIVING_HELMET, ItemID.HUNDRED_PIRATE_DIVING_BACKPACK);

	static Tool of(ChartType type)
	{
		for (Tool t : values())
		{
			if (t.type == type)
			{
				return t;
			}
		}
		return null;
	}

	/** The tools for these charts, in a fixed order. */
	static Set<Tool> neededFor(Collection<Chart> charts)
	{
		Set<Tool> tools = EnumSet.noneOf(Tool.class);
		charts.forEach(c ->
		{
			Tool t = of(c.getType());
			if (t != null)
			{
				tools.add(t);
			}
		});
		return tools;
	}
}
