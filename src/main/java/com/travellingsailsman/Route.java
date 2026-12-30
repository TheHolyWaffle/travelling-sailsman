package com.travellingsailsman;

import java.util.Collections;
import java.util.List;
import lombok.Value;
import net.runelite.api.coords.WorldPoint;

/** An ordered, immutable list of legs. */
@Value
class Route
{
	static final Route EMPTY = new Route(Collections.emptyList());

	@Value
	static class Leg
	{
		Stop stop;
		/** Course to the stop; for a duck it continues to where the duck ends up. */
		List<WorldPoint> path;
		double tiles;
	}

	List<Leg> legs;

	boolean isEmpty()
	{
		return legs.isEmpty();
	}

	Leg next()
	{
		return legs.isEmpty() ? null : legs.get(0);
	}

	double tiles()
	{
		return legs.stream().mapToDouble(Leg::getTiles).sum();
	}

	long charts()
	{
		return legs.stream().map(l -> l.getStop().getChart()).distinct().count();
	}
}
