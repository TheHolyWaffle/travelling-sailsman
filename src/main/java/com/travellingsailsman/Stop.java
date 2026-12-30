package com.travellingsailsman;

import java.util.ArrayList;
import java.util.List;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** One place to sail to. Weather charts take three stops, everything else takes one. */
@Value
class Stop
{
	enum Kind
	{
		CHART, DUCK, DUCK_END, COLLECT, READING, RETURN
	}

	Chart chart;
	Kind kind;
	/** Where to sail. */
	WorldPoint target;
	/** Where the boat is afterwards; the next leg starts here. */
	WorldPoint end;
	/** Extra cost in tiles: getting back to the boat, or walking to a chart on land. */
	int detour;

	/** The drink at this stop moves the boat elsewhere. */
	boolean isJump()
	{
		return kind == Kind.CHART && !end.equals(target);
	}

	/** Progress on a chart that takes several steps. */
	enum Stage
	{
		NONE, DUCK_RELEASED, STATION_EMPTY, STATION_FULL
	}

	static List<Stop> of(Chart c, Stage stage, PlayerState player)
	{
		List<Stop> stops = new ArrayList<>();
		WorldPoint boat = c.getBoat();
		int walk = c.onFoot() && c.getLocation().getY() < 5000 ? 3 * c.getLocation().distanceTo2D(boat) : 0;
		Drink drink = c.getDrink();
		if (c.getType() == ChartType.WEATHER)
		{
			if (stage == Stage.NONE)
			{
				stops.add(new Stop(c, Kind.COLLECT, boat, boat, walk));
			}
			if (stage != Stage.STATION_FULL)
			{
				stops.add(new Stop(c, Kind.READING, c.getSecond(), c.getSecond(), 0));
			}
			stops.add(new Stop(c, Kind.RETURN, boat, boat, walk));
		}
		else if (c.getSecond() != null)
		{
			boolean released = stage == Stage.DUCK_RELEASED;
			stops.add(new Stop(c, released ? Kind.DUCK_END : Kind.DUCK, released ? c.getSecond() : boat, c.getSecond(), 0));
		}
		else if (drink != null && drink.movesBoat())
		{
			stops.add(new Stop(c, Kind.CHART, boat, player.portAfter(drink), drink.getDetour()));
		}
		else
		{
			stops.add(new Stop(c, Kind.CHART, boat, boat, walk));
		}
		return stops;
	}
}
