package com.travellingsailsman;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;

/** One place to sail to. Weather charts take three stops, everything else takes one. Changing boats is a stop too. */
@Value
@AllArgsConstructor
class Stop
{
	enum Kind
	{
		CHART, DUCK, DUCK_END, COLLECT, READING, RETURN, SWITCH
	}

	/** Null when changing boats. */
	Chart chart;
	Kind kind;
	/** Where to sail. */
	WorldPoint target;
	/** Where the boat is afterwards; the next leg starts here. */
	WorldPoint end;
	/** Only when changing boats, otherwise null. */
	Swap swap;

	Stop(Chart chart, Kind kind, WorldPoint target, WorldPoint end)
	{
		this(chart, kind, target, end, null);
	}

	static Stop change(Swap swap)
	{
		return new Stop(null, Kind.SWITCH, swap.getDock().getMooring(), swap.getDock().getMooring(), swap);
	}

	boolean isSwitch()
	{
		return kind == Kind.SWITCH;
	}

	/** Changing to another boat, and not back to the one the route started with. */
	boolean isOutward()
	{
		return isSwitch() && !swap.isBack();
	}

	String title()
	{
		return isSwitch() ? "Switch to your " + swap.name() : chart.getName();
	}

	String describe()
	{
		return isSwitch() ? "At " + swap.getDock().getName() : chart.describe();
	}

	/** What to know before sampling the drink here, or null. */
	String warning()
	{
		return kind == Kind.CHART && chart.getDrink() != null ? chart.getDrink().getWarning() : null;
	}

	Color color()
	{
		return isSwitch() ? Color.LIGHT_GRAY : chart.getType().getColor();
	}

	int icon()
	{
		return isSwitch() ? ItemID.AHOY_TOY_BOAT_REPAIRED : chart.getType().getIcon();
	}

	/** The drink at this stop moves the boat elsewhere. */
	boolean isJump()
	{
		return kind == Kind.CHART && !end.equals(target);
	}

	/** This stop means leaving the boat at the target and walking to the chart. */
	boolean isOnFoot()
	{
		return !isSwitch() && chart.onFoot() && kind != Kind.READING;
	}

	/** Just a place at sea, without an object or NPC of its own. */
	boolean isSpot()
	{
		return kind == Kind.READING || kind == Kind.DUCK_END;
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
		if (c.getType() == ChartType.WEATHER)
		{
			if (stage == Stage.NONE)
			{
				stops.add(new Stop(c, Kind.COLLECT, boat, boat));
			}
			if (stage != Stage.STATION_FULL)
			{
				stops.add(new Stop(c, Kind.READING, c.getSecond(), c.getSecond()));
			}
			stops.add(new Stop(c, Kind.RETURN, boat, boat));
		}
		else if (c.getSecond() != null)
		{
			boolean released = stage == Stage.DUCK_RELEASED;
			stops.add(new Stop(c, released ? Kind.DUCK_END : Kind.DUCK, released ? c.getSecond() : boat, c.getSecond()));
		}
		else if (c.getPort() != null)
		{
			stops.add(new Stop(c, Kind.CHART, boat, player.portAfter(c)));
		}
		else
		{
			stops.add(new Stop(c, Kind.CHART, boat, boat));
		}
		return stops;
	}
}
