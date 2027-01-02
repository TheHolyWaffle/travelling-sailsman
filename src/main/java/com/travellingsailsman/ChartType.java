package com.travellingsailsman;

import java.awt.Color;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Quest;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.ObjectID;

@Getter
@RequiredArgsConstructor
enum ChartType
{
	GENERIC(155, 0, "(?:Find|Look at|Interact with) (.*?)", "Oddities", "Click the oddity to chart it", 35, 10, ItemID.SAILING_LOG_INITIAL, Quest.PANDEMONIUM, new Color(0xE8B54A)),
	SPYGLASS(156, ObjectID.SAILING_CHARTING_HINT_MARKER_SPYGLASS, "spyglass to (.*?)", "Spyglass", "Stop on the bubbles and use your spyglass", 50, 5, ItemID.SAILING_CHARTING_SPYGLASS, Quest.PANDEMONIUM, new Color(0x5AA9E6)),
	DRINK_CRATE(158, ObjectID.SAILING_CHARTING_DRINK_CRATE, "[Ss]ealed crate (.*?)(?: and sample.*?)?", "Crates", "Pry the crate open and sample the drink", 75, 10, ItemID.SAILING_CHARTING_CROWBAR, Quest.PRYING_TIMES, new Color(0xD9774A)),
	CURRENT_DUCK(157, ObjectID.SAILING_CHARTING_HINT_MARKER_DUCK, "[Tt]est the currents? (.*?)", "Ducks", "Release the duck on the ripples, then meet it at the end point", 125, 3, ItemID.SAILING_CHARTING_CURRENT_DUCK, Quest.CURRENT_AFFAIRS, new Color(0xF2E05C)),
	MERMAID_GUIDE(160, 0, "water depth (.*?)", "Diving", "Answer the mermaid's riddle and dive", 175, 10, ItemID.HUNDRED_PIRATE_DIVING_HELMET, Quest.RECIPE_FOR_DISASTER__PIRATE_PETE, new Color(0x5FD0B5)),
	WEATHER(159, NpcID.SAILING_CHARTING_WEATHER_TROLL, "local weather (.*?)", "Weather", "Collect the weather station, take a reading, bring it back", 250, 10, ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY, Quest.PANDEMONIUM, new Color(0xB79CED));

	/** How the game's table of charts calls it. */
	private final int code;
	/** The object or NPC that all of them have in common, 0 when every one has its own. */
	private final int marker;
	/** The place in the game's directions. */
	private final String directions;
	private final String label;
	private final String instruction;
	private final int xp;
	/** From how many tiles away it can be charted, see {@link Reach}. Mermaids and weather trolls are assumed to be like other things you click. */
	private final int reach;
	private final int icon;
	private final Quest quest;
	private final Color color;

	/** Null for one we don't know. */
	static ChartType of(int code)
	{
		return Arrays.stream(values()).filter(t -> t.code == code).findFirst().orElse(null);
	}

	boolean isNpc()
	{
		return this == MERMAID_GUIDE || this == WEATHER;
	}

	/** In words, to follow "crate", "mermaid" and so on. */
	String place(String hint)
	{
		Matcher m = Pattern.compile(directions + "\\.(?: |$)").matcher(hint);
		return m.find() ? m.group(1) : hint;
	}
}
