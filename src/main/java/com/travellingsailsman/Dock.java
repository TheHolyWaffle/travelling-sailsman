package com.travellingsailsman;

import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** A place where a boat can be moored. */
@Value
class Dock
{
	String name;
	WorldPoint mooring;
	/** Where the player boards. */
	WorldPoint gangplank;
	/** The object there to click on for leaving and boarding: a gangplank, or a mooring post at small docks. */
	int object;
}
