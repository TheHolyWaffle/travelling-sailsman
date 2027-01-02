package com.travellingsailsman;

import lombok.Value;
import net.runelite.api.Quest;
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
	/** The Sailing level it takes to dock here. */
	int level;
	/** Null when none is needed. */
	Quest quest;

	boolean isOpen(PlayerState p)
	{
		return p.getLevel() >= level && (quest == null || p.getFinished().contains(quest));
	}
}
