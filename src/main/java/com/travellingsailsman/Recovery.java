package com.travellingsailsman;

import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** Getting back a boat that isn't at any dock, before the trip can start. */
@Value
class Recovery
{
	Boat boat;
	Shipwright shipwright;
	/** The dock of that shipwright, where the boat will be. */
	Dock dock;

	/** Where to walk to; a bottle can be emptied at the dock itself. */
	WorldPoint getSpot()
	{
		return boat.getPort() == Boat.BOTTLED ? dock.getGangplank() : shipwright.getLocation();
	}

	String step()
	{
		String name = "Your " + boat.name();
		if (boat.getPort() == Boat.BOTTLED)
		{
			return name + " is in a bottle. Release it at " + dock.getName();
		}
		return name + (boat.getPort() == Boat.CAPSIZED ? " has capsized" : " is lost at sea") + ". Recover it from the shipwright at " + dock.getName();
	}
}
