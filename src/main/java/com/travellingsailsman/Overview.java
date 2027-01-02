package com.travellingsailsman;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Value;

/** Everything the side panel shows; immutable so it can cross from the client thread to Swing. */
@Value
class Overview
{
	enum Status
	{
		LOGGED_OUT, READY, PLANNING, FOLLOWING
	}

	Status status;
	PlayerState player;
	/** Region group to number of charts done. */
	Map<String, Integer> done;
	/** Charts that would be in a new route. */
	int ready;
	/** Charts that are picked but not in the route, by why. */
	Map<Filter.Reason, List<Chart>> leftOut;
	Route route;
	int xp;
	/** Tiles per tick. */
	double speed;
	/** The filters changed since the route was planned. */
	boolean outdated;
	String message;
	/** How to get aboard, null when not needed. */
	String boarding;
	/** Why a sea can't be used yet, only for those that can't. */
	Map<String, String> lockedRegions;
	Map<ChartType, String> lockedTypes;
	Map<Integer, String> lockedCharts;
	Guide guide;
	boolean showAnswers;

	static Overview of(Status status, PlayerState player, Filter filter, ChartData data, Route route, double speed, boolean outdated, String message, String boarding, Guide guide, boolean showAnswers)
	{
		Map<String, Integer> done = new HashMap<>();
		Map<Filter.Reason, List<Chart>> leftOut = new EnumMap<>(Filter.Reason.class);
		Map<String, String> lockedRegions = new HashMap<>();
		Map<ChartType, String> lockedTypes = new EnumMap<>(ChartType.class);
		Map<Integer, String> lockedCharts = new HashMap<>();
		int ready = 0;
		if (player != null)
		{
			data.getRegions().values().forEach(seas -> seas.forEach((sea, charts) ->
			{
				String why = filter.locked(charts, player);
				if (why != null)
				{
					lockedRegions.put(sea, why);
				}
			}));
			for (ChartType t : ChartType.values())
			{
				String why = filter.locked(data.getCharts().stream().filter(c -> c.getType() == t).collect(Collectors.toList()), player);
				if (why != null)
				{
					lockedTypes.put(t, why);
				}
			}
			for (Chart c : data.getCharts())
			{
				String lock = filter.locked(List.of(c), player);
				if (lock != null)
				{
					lockedCharts.put(c.getId(), lock);
				}
				Filter.Reason r = filter.check(c, player);
				if (r == null)
				{
					ready++;
				}
				else if (r == Filter.Reason.DONE)
				{
					done.merge(c.getGroup(), 1, Integer::sum);
				}
				else
				{
					leftOut.computeIfAbsent(r, k -> new ArrayList<>()).add(c);
				}
			}
		}
		return new Overview(status, player, done, ready, leftOut, route, player == null ? 0 : xp(route, player, data), speed, outdated, message, boarding, lockedRegions, lockedTypes, lockedCharts, guide, showAnswers);
	}

	/** XP for the charts on the route, plus every completion bonus the route finishes. */
	static int xp(Route route, PlayerState player, ChartData data)
	{
		Set<Integer> planned = route.chartList().map(Chart::getId).collect(Collectors.toSet());
		if (planned.isEmpty())
		{
			return 0;
		}
		Set<Integer> after = new HashSet<>(player.getCompleted());
		after.addAll(planned);
		int xp = planned.stream().mapToInt(id -> data.getChart(id).getType().getXp()).sum();
		boolean everything = data.getIncomplete().isEmpty();
		for (Map.Entry<String, Map<String, List<Chart>>> ocean : data.getRegions().entrySet())
		{
			boolean whole = !data.getIncomplete().contains(ocean.getKey());
			boolean touched = false;
			for (Map.Entry<String, List<Chart>> group : ocean.getValue().entrySet())
			{
				boolean finished = !data.getIncomplete().contains(group.getKey()) && group.getValue().stream().allMatch(c -> after.contains(c.getId()));
				boolean mine = group.getValue().stream().anyMatch(c -> planned.contains(c.getId()));
				whole &= finished;
				touched |= mine;
				if (finished && mine)
				{
					xp += data.xp(group.getKey());
				}
			}
			everything &= whole;
			if (whole && touched)
			{
				xp += data.xp(ocean.getKey());
			}
		}
		return everything ? xp + 100_000 : xp;
	}

	/** How long it takes to sail, in steps of five seconds up to ten minutes: most stops are less than two minutes apart. */
	static String time(double tiles, double speed)
	{
		double exact = tiles / speed * 0.6;
		int seconds = (int) Math.round(exact / 5) * 5;
		if (seconds < 60)
		{
			return seconds < 5 ? "<5s" : seconds + "s";
		}
		if (seconds < 600)
		{
			return seconds / 60 + "m" + (seconds % 60 == 0 ? "" : " " + seconds % 60 + "s");
		}
		int minutes = (int) Math.round(exact / 60);
		return minutes < 60 ? minutes + "m" : minutes / 60 + "h " + minutes % 60 + "m";
	}
}
