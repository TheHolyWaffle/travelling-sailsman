package com.travellingsailsman;

import lombok.EqualsAndHashCode;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** A sea chart. */
@Value
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
class Chart
{
	@EqualsAndHashCode.Include
	int id;
	String name;
	ChartType type;
	/** The object or NPC itself; the south-western tile of a bigger object. */
	WorldPoint location;
	/** Weather: calm spot. Duck: where it stops. Otherwise null. */
	WorldPoint second;
	/** Where to bring the boat; differs from the location for charts reached on foot. */
	WorldPoint boat;
	int level;
	String ocean;
	/** The set this chart counts towards for completion XP: a sea, or a bonus category. */
	String group;
	/** Where it physically is. */
	String sea;
	Hazard hazard;
	/** What the boat needs for that, or null. */
	Upgrade upgrade;
	BoatSize maxBoat;
	/** False when the boat limit is only a recommendation. */
	boolean boatRequired;
	int varbit;
	int objectId;
	int npcId;
	/** Size of the object in tiles, the way it is turned. */
	int width;
	int height;
	/** Null when there is nothing to know about it. */
	Drink drink;
	/** Where the drink sends the boat, otherwise null. */
	Dock port;
	/** In words, to follow "crate", "mermaid" and so on. */
	String place;
	/** The answer to the mermaid's riddle, otherwise empty. */
	String answer;

	/** What to look for and where. */
	String describe()
	{
		switch (type)
		{
			case GENERIC:
				return "Find " + place;
			case DRINK_CRATE:
				return "Crate " + place;
			case CURRENT_DUCK:
				return "Current " + place;
			case MERMAID_GUIDE:
				return "Mermaid " + place;
			case WEATHER:
				return "Weather station " + place;
			default:
				return Character.toUpperCase(place.charAt(0)) + place.substring(1);
		}
	}

	boolean isInCave()
	{
		return location.getY() > 5000;
	}

	/** @param unsafe bit set of the hazards a boat can't handle */
	boolean isSafe(int unsafe)
	{
		return hazard == null || (unsafe & hazard.bit()) == 0;
	}

	boolean onFoot()
	{
		return !boat.equals(location);
	}
}
