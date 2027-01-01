package com.travellingsailsman;

import lombok.Value;

/** One of the boats of the player. */
@Value
class Boat
{
	/** What the game has for the port of a boat that isn't in one. */
	static final int CAPSIZED = 254;
	static final int LOST = 255;

	/** Counted from 1, like the game does. */
	int slot;
	BoatSize size;
	/** Id of the dock, or one of the above. */
	int port;
	/** Bit set of the hazards it cannot handle; all of them until it has been boarded once. */
	int unsafe;

	/** Whether this boat is small enough for a chart, and can handle the water there. */
	boolean canChart(Chart c)
	{
		return (!c.isBoatRequired() || size.compareTo(c.getMaxBoat()) <= 0) && (c.getHazard() == null || (unsafe & c.getHazard().bit()) == 0);
	}
}
