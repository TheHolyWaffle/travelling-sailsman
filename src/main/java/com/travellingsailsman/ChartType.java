package com.travellingsailsman;

import java.awt.Color;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Quest;
import net.runelite.api.gameval.ItemID;

@Getter
@RequiredArgsConstructor
enum ChartType
{
	GENERIC("Oddities", "Click the oddity to chart it", 35, 10, ItemID.SAILING_LOG_INITIAL, Quest.PANDEMONIUM, new Color(0xE8B54A)),
	SPYGLASS("Spyglass", "Stop on the bubbles and use your spyglass", 50, 5, ItemID.SAILING_CHARTING_SPYGLASS, Quest.PANDEMONIUM, new Color(0x5AA9E6)),
	DRINK_CRATE("Crates", "Pry the crate open and sample the drink", 75, 10, ItemID.SAILING_CHARTING_CROWBAR, Quest.PRYING_TIMES, new Color(0xD9774A)),
	CURRENT_DUCK("Ducks", "Release the duck on the ripples, then meet it at the end point", 125, 3, ItemID.SAILING_CHARTING_CURRENT_DUCK, Quest.CURRENT_AFFAIRS, new Color(0xF2E05C)),
	MERMAID_GUIDE("Diving", "Answer the mermaid's riddle and dive", 175, 10, ItemID.HUNDRED_PIRATE_DIVING_HELMET, Quest.RECIPE_FOR_DISASTER__PIRATE_PETE, new Color(0x5FD0B5)),
	WEATHER("Weather", "Collect the weather station, take a reading, bring it back", 250, 10, ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY, Quest.PANDEMONIUM, new Color(0xB79CED));

	private final String label;
	private final String instruction;
	private final int xp;
	/** From how many tiles away it can be charted, see {@link Reach}. Mermaids and weather trolls are assumed to be like other things you click. */
	private final int reach;
	private final int icon;
	private final Quest quest;
	private final Color color;
}
