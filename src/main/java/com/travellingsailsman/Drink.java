package com.travellingsailsman;

import java.util.HashMap;
import java.util.Map;
import lombok.Getter;

/**
 * Sealed crate drinks that do something you want to know about before sampling them.
 * Drinks with a port also send your boat to that port, so the route has to continue from there.
 */
@Getter
enum Drink
{
	// Drinks that move the boat.
	SLUG_BALM(41, "Teleports you and your boat to Witchaven", 11, true),
	WAY_HOME(65, "Teleports you home; your boat goes to Port Sarim", 0, false),
	ELVEN_WINE(166, "You wake up in Isafdar; your boat goes to Port Tyras", 25, false),
	FISHIER_STOUT(253, "Teleports you into a fight with three trolls; your boat goes to Rellekka", 23, true),
	EXILES_WELCOME(258, "Teleports you to a random Lunar teleport; your boat goes to Lunar Isle", 31, true),
	WINTER_SUN(260, "Teleports you near Pollnivneach; your boat goes to the Ruins of Unkah", 19, false),
	KGP_MARTINI(263, "Teleports you to the Rellekka Hunter area; your boat goes to Rellekka", 23, false),
	PORTAL_PERRY(291, "Teleports you to the Abyss; your boat goes to Port Sarim", 0, false),
	SEA_SHANDY(333, "Teleports you and your boat to Port Sarim", 0, false),

	BANKERS_DRAUGHT(182, "Banks everything you carry and wear"),
	ALONE_AT_SEA(281, "75 second cutscene while your boat keeps moving: stop in open water"),
	ALCO_SOL(290, "Knocks you out: stop in open water first"),
	MANGO_GIN(162, "Moves you around at random"),
	BARRACUDA_BREW(61, "Knocks you back: you can fall off a raft"),
	BLUE_LAGOON(255, "Spawns a level 100 dagannoth"),
	CORPSE_REVIVER(264, "Spawns a level 103 corpse"),
	SNAKE_GRAVY(163, "Spawns a level 90 snakeling"),
	POSSIBLE_ALBUMEN(280, "Spawns a level 81 tortugan"),
	MONKFISH_STOUT(334, "Spawns a level 217 troll that can capsize your boat"),
	FISH_STOUTIER(293, "Spawns a drink troll"),
	SOUL_BOTTLE(123, "With Soul juice this hits for 90% of your HP"),
	SOUL_JUICE(184, "With Soul bottle this hits for 90% of your HP"),
	UNDERGROUND_MILK(165, "Hits for two thirds of your HP"),
	OGRE_PRAYER(115, "Hits for half of your HP"),
	ROBERTS_PORT(332, "Hits for 10% of your HP, five times"),
	CREATORS_COCKTAIL(122, "Hits for a third of your HP"),
	DESTRUCTORS_COCKTAIL(120, "Hits for a third of your HP"),
	WEISS_MELTWATER(265, "Hits for a third of your HP without 4 warm items"),
	MYTHS_MIXER(118, "Hits for a quarter of your HP without dragonfire protection"),
	CRYSTAL_VODKA(294, "Hits for 20% of your HP"),
	CROCODILE_TEARS(195, "Desert heat: bring a waterskin"),
	ZOGRES_KISS(121, "Poisons and diseases you"),
	ZUL_RYE(124, "Venoms you"),
	SPINNERS_GASP(60, "Poisons you"),
	DWARVERN_WIZARD(262, "Drains your melee stats to 0"),
	BLACK_LOBSTER(261, "Drains Cooking and Fishing to 0");

	private static final Map<Integer, Drink> BY_CHART = new HashMap<>();

	static
	{
		for (Drink d : values())
		{
			BY_CHART.put(d.chart, d);
		}
	}

	private final int chart;
	private final String warning;
	/** The dock the boat goes to, by the id the game uses; -1 when it stays where it is. */
	private final int port;
	/** Below the Sailing level for that dock, the boat goes to Port Sarim instead. */
	private final boolean needsLevel;

	Drink(int chart, String warning)
	{
		this(chart, warning, -1, false);
	}

	Drink(int chart, String warning, int port, boolean needsLevel)
	{
		this.chart = chart;
		this.warning = warning;
		this.port = port;
		this.needsLevel = needsLevel;
	}

	boolean movesBoat()
	{
		return port >= 0;
	}

	static Drink of(int chart)
	{
		return BY_CHART.get(chart);
	}
}
