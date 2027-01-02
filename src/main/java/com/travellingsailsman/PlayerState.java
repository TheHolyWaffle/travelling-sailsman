package com.travellingsailsman;

import java.util.List;
import java.util.Set;
import lombok.Builder;
import lombok.Singular;
import lombok.Value;
import net.runelite.api.Quest;
import net.runelite.api.coords.WorldPoint;

/** Snapshot of everything about the player that decides which charts they can do. */
@Value
@Builder(toBuilder = true)
class PlayerState
{
	static final WorldPoint PORT_SARIM = new WorldPoint(3056, 3194, 0);

	int level;
	Set<Quest> finished;
	boolean conchAccess;
	/** Charts already done, by id. */
	Set<Integer> completed;
	/** Bit set of the hazards the boat cannot handle, and the creatures that can hurt it. */
	int unsafe;
	/** Null when unknown. */
	BoatSize boat;
	/** False until the boat's gear has been read or configured. */
	boolean gearKnown;
	/** The smaller boats of the player, to change to for charts where this one doesn't fit. */
	@Singular
	List<Boat> spares;
	/** The one of those the player is out with, or null. Everything above is still about the boat they left behind. */
	Boat away;
	/** Slot of the main boat, counted from 1; 0 when unknown. */
	int slot;
	/** Where the main boat is docked, or null. */
	Dock dock;

	/** This chart can't be done with the main boat. */
	boolean isTooBig(Chart c)
	{
		return c.isBoatRequired() && boat != null && boat.compareTo(c.getMaxBoat()) > 0;
	}

	/** This chart is for one of the smaller boats. */
	boolean needsSpare(Chart c)
	{
		return isTooBig(c) && spares.stream().anyMatch(b -> b.canChart(c));
	}

	/** Hazards for the boat that is sailed right now. */
	int unsafeNow()
	{
		return away == null ? unsafe : away.getUnsafe();
	}

	/** Size of the boat that is sailed right now, null when unknown. */
	BoatSize boatNow()
	{
		return away == null ? boat : away.getSize();
	}

	/** Where the boat is after sampling the drink of this chart. */
	WorldPoint portAfter(Chart c)
	{
		Dock port = c.getPort();
		// nobody gets to Lunar Isle without its quest either
		boolean unlocked = c.getDrink() == Drink.EXILES_WELCOME ? port.isOpen(this) : !c.getDrink().isNeedsLevel() || level >= port.getLevel();
		return unlocked ? port.getMooring() : PORT_SARIM;
	}
}
