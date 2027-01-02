package com.travellingsailsman;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Getter;
import net.runelite.api.gameval.ItemID;

/** What you need with you. Everything here can be taken from the cargo hold of your boat. */
@Getter
enum Tool
{
	SPYGLASS("spyglass", ChartType.SPYGLASS, Set.of(ItemID.SAILING_CHARTING_SPYGLASS)),
	CROWBAR("crowbar", ChartType.DRINK_CRATE, Set.of(ItemID.SAILING_CHARTING_CROWBAR)),
	DUCK("current duck", ChartType.CURRENT_DUCK, Set.of(ItemID.SAILING_CHARTING_CURRENT_DUCK)),
	DIVING_GEAR("diving gear", ChartType.MERMAID_GUIDE, Set.of(ItemID.MEDALLION_OF_THE_DEEP), Set.of(ItemID.HUNDRED_PIRATE_DIVING_HELMET, ItemID.HUNDRED_PIRATE_DIVING_BACKPACK));

	private final String label;
	private final ChartType type;
	/** Having all items of one of these sets is enough. */
	private final List<Set<Integer>> sets;

	@SafeVarargs
	Tool(String label, ChartType type, Set<Integer>... sets)
	{
		this.label = label;
		this.type = type;
		this.sets = List.of(sets);
	}

	/** @param items everything carried or worn */
	boolean isIn(Set<Integer> items)
	{
		return sets.stream().anyMatch(items::containsAll);
	}

	/** Every item that can count as this tool. */
	Set<Integer> items()
	{
		return sets.stream().flatMap(Set::stream).collect(Collectors.toSet());
	}

	static boolean isTool(int item)
	{
		return Arrays.stream(values()).flatMap(t -> t.sets.stream()).anyMatch(s -> s.contains(item));
	}

	/** Null when no tool is needed. */
	static Tool of(ChartType type)
	{
		return Arrays.stream(values()).filter(t -> t.type == type).findFirst().orElse(null);
	}

	/** The tools for these charts, in a fixed order. */
	static Set<Tool> neededFor(Collection<Chart> charts)
	{
		return charts.stream().map(c -> of(c.getType())).filter(Objects::nonNull).collect(Collectors.toCollection(() -> EnumSet.noneOf(Tool.class)));
	}
}
