package com.travellingsailsman;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Value;

/**
 * Which charts are ticked. Stored as what is left out: whole seas, plus single charts in the seas that are in.
 * Every change makes a new one.
 */
@Value
class Selection
{
	Set<String> excludedRegions;
	Set<Integer> skipped;

	boolean contains(Chart c)
	{
		return !excludedRegions.contains(c.getGroup()) && !skipped.contains(c.getId());
	}

	/** Ticks or unticks whole seas. */
	Selection withSeas(Collection<String> seas, boolean on, ChartData data)
	{
		Set<String> regions = new HashSet<>(excludedRegions);
		Set<Integer> charts = new HashSet<>(skipped);
		if (on)
		{
			regions.removeAll(seas);
		}
		else
		{
			regions.addAll(seas);
		}
		data.getCharts().stream().filter(c -> seas.contains(c.getGroup())).forEach(c -> charts.remove(c.getId()));
		return new Selection(regions, charts);
	}

	/** Ticks or unticks one chart. */
	Selection withChart(Chart chart, boolean on, ChartData data)
	{
		Set<String> regions = new HashSet<>(excludedRegions);
		Set<Integer> charts = new HashSet<>(skipped);
		Set<Integer> sea = data.getCharts().stream().filter(c -> c.getGroup().equals(chart.getGroup())).map(Chart::getId).collect(Collectors.toSet());
		if (on)
		{
			if (regions.remove(chart.getGroup()))
			{
				// only this one, not the sea that was off until now
				charts.addAll(sea);
			}
			charts.remove(chart.getId());
		}
		else if (!regions.contains(chart.getGroup()))
		{
			charts.add(chart.getId());
			if (charts.containsAll(sea))
			{
				charts.removeAll(sea);
				regions.add(chart.getGroup());
			}
		}
		return new Selection(regions, charts);
	}
}
