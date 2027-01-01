package com.travellingsailsman;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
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

	/** The same route with another first leg. */
	Route withNext(Leg leg)
	{
		List<Leg> changed = new ArrayList<>(legs);
		changed.set(0, leg);
		return new Route(Collections.unmodifiableList(changed));
	}

	double tiles()
	{
		return legs.stream().mapToDouble(Leg::getTiles).sum();
	}

	/** Every chart on the route once, in order. */
	Stream<Chart> chartList()
	{
		return legs.stream().map(Leg::getStop).filter(s -> !s.isSwitch()).map(Stop::getChart).distinct();
	}

	long charts()
	{
		return chartList().count();
	}
}
