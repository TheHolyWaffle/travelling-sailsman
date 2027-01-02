package com.travellingsailsman;

import java.util.Arrays;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.gameval.DBTableID.SailingBoatBrazier;
import net.runelite.api.gameval.DBTableID.SailingBoatFacility;
import net.runelite.api.gameval.DBTableID.SailingBoatFacilityStats;
import net.runelite.api.gameval.DBTableID.SailingBoatKeel;
import net.runelite.api.gameval.DBTableID.SailingBoatSail;
import net.runelite.api.gameval.DBTableID.SailingBoatSteering;
import net.runelite.api.gameval.VarbitID;

/** Dangerous water. {@link Water#kind} numbers them in this order. */
@Getter
@RequiredArgsConstructor
enum Hazard
{
	ICE("Icy seas", SailingBoatBrazier.ID, SailingBoatFacilityStats.COL_BOAT_ICY_SEAS_RESISTANT, VarbitID.SAILING_SIDEPANEL_BOAT_ICYSEAS_RESISTANT,
		", after reading its schematic from Buccaneers' Haven"),
	CRYSTAL("Crystal-flecked waters", SailingBoatKeel.ID, SailingBoatFacilityStats.COL_BOAT_CRYSTAL_FLECKED_RESISTANT, VarbitID.SAILING_SIDEPANEL_BOAT_CRYSTALFLECKED_RESISTANT,
		". Rafts have no keel, so this takes a skiff or sloop"),
	FETID("Fetid waters", SailingBoatFacility.ID, SailingBoatFacilityStats.COL_BOAT_FETID_WATER_RESISTANT, VarbitID.SAILING_SIDEPANEL_BOAT_FETIDWATER_RESISTANT,
		". Rafts have no room for it, so this takes a skiff or sloop"),
	KELP("Tangled kelp", SailingBoatSteering.ID, SailingBoatFacilityStats.COL_BOAT_TANGLED_KELP_RESISTANT, VarbitID.SAILING_SIDEPANEL_BOAT_TANGLEDKELP_RESISTANT, ""),
	STORM("Stormy seas", SailingBoatSail.ID, SailingBoatFacilityStats.COL_BOAT_STORMRESISTANCE, VarbitID.SAILING_SIDEPANEL_BOAT_STORMRESISTANCE, "");

	static final int COUNT = values().length;
	/** Every hazard at once, as a bit set. */
	static final int ALL = (1 << COUNT) - 1;

	private static final int KEELS = 8;

	/** The name in the game's table of hazards. */
	private final String label;
	/** The game's table with the parts of a boat that help, and the column that says which ones do. */
	private final int parts;
	private final int resistance;
	private final int varbit;
	/** What the game's tables don't say about that part. */
	private final String note;

	/**
	 * Aggressive sea creatures, in the bits after the hazards: one for each keel it can take to not be hurt by them.
	 *
	 * @param keel 0 for none, 1 for bronze up to 7 for dragon
	 */
	static int creatures(int keel)
	{
		return (1 << KEELS) - (1 << keel) << COUNT;
	}

	/** The bit for creatures that are harmless from this keel on: 1 for bronze up to 8 for none that will do. */
	static int creature(int harmless)
	{
		return 1 << COUNT + harmless - 1;
	}

	/** Null for one we don't know, or none. */
	static Hazard of(String label)
	{
		return Arrays.stream(values()).filter(h -> h.label.equals(label)).findFirst().orElse(null);
	}

	int bit()
	{
		return 1 << ordinal();
	}
}
