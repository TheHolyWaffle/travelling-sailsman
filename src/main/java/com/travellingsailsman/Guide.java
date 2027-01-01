package com.travellingsailsman;

import java.util.Collections;
import java.util.Set;
import lombok.Value;

/** Says what to do right now at a stop, going by what the player carries and wears. */
@Value
class Guide
{
	/** The dialogue choices to pick, exactly as the game writes them. */
	static final String ASK_TO_DIVE = "Can I dive to the sea floor with you?";
	static final String ASK_TO_HELP = "Can I help you with collecting weather data?";

	static final Guide UNKNOWN = new Guide(null, null);

	/** Item ids; null while unknown. */
	Set<Integer> inventory;
	Set<Integer> worn;

	private Set<Integer> with()
	{
		Set<Integer> all = new java.util.HashSet<>(inventory);
		all.addAll(worn);
		return all;
	}

	/** Whether the tool for this kind of chart is missing; false when we can't tell. */
	boolean lacks(Tool tool)
	{
		return tool != null && inventory != null && !tool.isIn(with());
	}

	/** What is missing for this stop, or null. */
	String missing(Stop stop, ChartData data)
	{
		if (stop.isSwitch())
		{
			return null;
		}
		Tool tool = Tool.of(stop.getChart().getType());
		if (stop.getKind() == Stop.Kind.DUCK_END || !lacks(tool) || hasBottle(stop, data))
		{
			return null;
		}
		return "You don't have your " + tool.getLabel() + ". Take it from the cargo hold of your boat";
	}

	private boolean hasBottle(Stop stop, ChartData data)
	{
		return inventory != null && stop.getChart().getType() == ChartType.DRINK_CRATE && !Collections.disjoint(inventory, data.itemsFor(stop));
	}

	String step(Stop stop, ChartData data, boolean showAnswers)
	{
		Chart c = stop.getChart();
		switch (stop.getKind())
		{
			case SWITCH:
				return stop.getSwap().step();
			case COLLECT:
				return "Step 1 of 3: " + (c.onFoot() ? "dock, walk to the Meaty Aura Logist" : "talk to the Meaty Aura Logist") + " and offer to help";
			case READING:
				return "Step 2 of 3: use Take-reading on the weather station at the marked spot. If it won't work, reverse your boat into it";
			case RETURN:
				return "Step 3 of 3: bring the weather station back to the Meaty Aura Logist";
			case DUCK:
				return "Step 1 of 2: stop on the ripples and use Track-current on your duck";
			case DUCK_END:
				return "Step 2 of 2: sail straight to where your duck will stop. You don't have to follow it";
			default:
		}
		if (c.isInCave())
		{
			return "Dock at the Pandemonium, enter the cave and use Look-through on your spyglass";
		}
		String walk = c.onFoot() ? "Dock and go on foot. " : "";
		switch (c.getType())
		{
			case SPYGLASS:
				return walk + "Stop on the bubbles and use Look-through on your spyglass";
			case DRINK_CRATE:
				return hasBottle(stop, data) ? "Drink the bottle in your inventory" : walk + "Stop next to the crate, let go of the helm, pry it open and sample the drink";
			case MERMAID_GUIDE:
				boolean dressed = worn == null || Tool.DIVING_GEAR.isIn(worn);
				return walk + (dressed || lacks(Tool.DIVING_GEAR) ? "Ask the mermaid to dive, then answer her riddle" : "Put on your diving gear, then talk to the mermaid")
					+ (showAnswers ? ". Answer: " + c.getAnswer() : "");
			default:
				return walk + c.getType().getInstruction();
		}
	}
}
