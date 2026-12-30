package com.travellingsailsman;

import java.util.Set;
import lombok.Builder;
import lombok.Value;
import net.runelite.api.Quest;
import net.runelite.api.coords.WorldPoint;

/** Snapshot of everything about the player that decides which charts they can do. */
@Value
@Builder
class PlayerState
{
	static final WorldPoint PORT_SARIM = new WorldPoint(3056, 3194, 0);

	int level;
	Set<Quest> finished;
	boolean conchAccess;
	/** Charts already done, by id. */
	Set<Integer> completed;
	/** Bit set of the hazards the boat cannot handle. */
	int unsafe;
	/** Null when unknown. */
	BoatSize boat;
	/** False until the boat's gear has been read or configured. */
	boolean gearKnown;

	WorldPoint portAfter(Drink drink)
	{
		boolean unlocked = level >= drink.getPortLevel() && (drink != Drink.EXILES_WELCOME || finished.contains(Quest.LUNAR_DIPLOMACY));
		return unlocked ? new WorldPoint(drink.getPortX(), drink.getPortY(), 0) : PORT_SARIM;
	}
}
