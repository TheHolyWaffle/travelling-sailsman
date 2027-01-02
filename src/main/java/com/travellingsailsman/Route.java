package com.travellingsailsman;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AllArgsConstructor;
import lombok.Value;
import lombok.With;
import net.runelite.api.coords.WorldPoint;

/** An ordered, immutable list of legs. */
@Value
class Route
{
	static final Route EMPTY = new Route(Collections.emptyList());

	@Value
	@AllArgsConstructor
	static class Leg
	{
		Stop stop;
		/** The way to the stop, which still has to be turned into something a boat can sail; for a duck it continues to where the duck ends up. */
		List<WorldPoint> path;
		double tiles;
		/** The line to sail, for the first few legs; null for the others, and while it isn't there yet. */
		@With Course course;

		Leg(Stop stop, List<WorldPoint> path, double tiles)
		{
			this(stop, path, tiles, null);
		}

		/** What to draw on a map. */
		List<WorldPoint> line()
		{
			return course == null ? path : course.points();
		}
	}

	List<Leg> legs;

	Route(List<Leg> legs)
	{
		this.legs = Collections.unmodifiableList(legs);
	}

	boolean isEmpty()
	{
		return legs.isEmpty();
	}

	Leg next()
	{
		return legs.isEmpty() ? null : legs.get(0);
	}

	/** Null when there is none. */
	Stop nextStop()
	{
		return legs.isEmpty() ? null : legs.get(0).getStop();
	}

	Stream<Stop> stops()
	{
		return legs.stream().map(Leg::getStop);
	}

	/** The same route with another first leg. */
	Route withNext(Leg leg)
	{
		List<Leg> changed = new ArrayList<>(legs);
		changed.set(0, leg);
		return new Route(changed);
	}

	/** The same route, without lines to sail. */
	Route withoutCourses()
	{
		return new Route(legs.stream().map(l -> l.withCourse(null)).collect(Collectors.toList()));
	}

	/** The first legs, as far as there is a line to sail. @param ahead how far past the next stop, in tiles */
	List<Leg> laid(double ahead)
	{
		int count = 0;
		double start = 0;
		while (count < legs.size() && start < ahead && legs.get(count).getCourse() != null)
		{
			start += count == 0 ? 0 : legs.get(count).getCourse().length();
			count++;
		}
		return legs.subList(0, count);
	}

	double tiles()
	{
		return legs.stream().mapToDouble(Leg::getTiles).sum();
	}

	/** Every chart on the route once, in order. */
	Stream<Chart> chartList()
	{
		return stops().filter(s -> !s.isSwitch()).map(Stop::getChart).distinct();
	}

	long charts()
	{
		return chartList().count();
	}
}
