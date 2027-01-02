package com.travellingsailsman;

import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** Changing to another boat of the player at a dock. */
@Value
class Swap
{
	Dock dock;
	/** The boat to board, as it was when this was planned. */
	Boat boat;
	/** Slot of the boat that is left behind. */
	int from;
	/** Who has to bring the boat to this dock; null when it is there already, or in a bottle. */
	Shipwright shipwright;
	/** Returning to the boat the route started with. */
	boolean back;

	/** Back to the main boat, where it was left. */
	static Swap back(PlayerState p, Dock dock, Boat from)
	{
		return new Swap(dock, new Boat(p.getSlot(), p.getBoat(), 0, p.getUnsafe()), from.getSlot(), null, true);
	}

	String name()
	{
		return boat.name();
	}

	/** Where to walk to after docking. */
	WorldPoint getSpot()
	{
		return shipwright == null ? dock.getGangplank() : shipwright.getLocation();
	}

	String step()
	{
		String fetch = boat.getPort() == Boat.CAPSIZED ? "recover your capsized " + name()
			: boat.getPort() == Boat.LOST ? "recover your " + name() + ", which is lost at sea"
			: "bring your " + name() + " here";
		return "Dock at " + dock.getName() + (boat.getPort() == Boat.BOTTLED ? ", release your " + name() + " from its bottle, then board it"
			: shipwright == null ? " and board your " + name() : ", pay the shipwright to " + fetch + ", then board it");
	}
}
