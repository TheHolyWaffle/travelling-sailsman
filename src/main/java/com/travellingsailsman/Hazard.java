package com.travellingsailsman;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.gameval.VarbitID;

/** Dangerous water. The order matches the hazard index stored in seagraph.bin (0 = calm). */
@Getter
@RequiredArgsConstructor
enum Hazard
{
	ICE("Icy seas", "an eternal brazier", "Read its schematic from Buccaneers' Haven, then build it at a shipyard with Sailing 78 and Construction 72", VarbitID.SAILING_SIDEPANEL_BOAT_ICYSEAS_RESISTANT),
	CRYSTAL("Crystal-flecked waters", "an adamant keel or better", "Build it at a shipyard with Sailing 66 and Construction 62. Rafts have no keel, so this takes a skiff or sloop", VarbitID.SAILING_SIDEPANEL_BOAT_CRYSTALFLECKED_RESISTANT),
	FETID("Fetid waters", "an inoculation station", "Build it on your boat with Sailing 40 and Construction 37. Rafts have no room for it, so this takes a skiff or sloop", VarbitID.SAILING_SIDEPANEL_BOAT_FETIDWATER_RESISTANT),
	KELP("Tangled kelp", "an adamant helm or better", "Build it at a shipyard with Sailing 72 and Construction 59", VarbitID.SAILING_SIDEPANEL_BOAT_TANGLEDKELP_RESISTANT),
	STORM("Stormy seas", "an oak mast or better", "Build it at a shipyard with Sailing 24 (50 for a sloop) and Construction 11", VarbitID.SAILING_SIDEPANEL_BOAT_STORMRESISTANCE);

	/** Every hazard at once, as a bit set. */
	static final int ALL = (1 << values().length) - 1;

	private final String label;
	/** The least that will do. */
	private final String gear;
	/** How to get it; levels are from the OSRS Wiki. */
	private final String how;
	private final int varbit;

	int bit()
	{
		return 1 << ordinal();
	}
}
