package com.travellingsailsman;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.inject.Singleton;
import lombok.Getter;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;

/** The static chart tables. Built by tools/UpdateData.java. */
@Getter
@Singleton
class ChartData
{
	/** In the order players unlock them. */
	static final String[] OCEANS = {"Ardent Ocean", "Sunset Ocean", "Unquiet Ocean", "Miscellaneous", "Western Ocean", "Shrouded Ocean", "Northern Ocean"};
	static final Map<String, Integer> OCEAN_XP = Map.of("Ardent Ocean", 5000, "Sunset Ocean", 2000, "Unquiet Ocean", 6000,
		"Miscellaneous", 15000, "Western Ocean", 20000, "Shrouded Ocean", 30000, "Northern Ocean", 35000);

	private final List<Chart> charts;
	private final Map<Integer, Chart> byVarbit = new HashMap<>();
	/** ocean -> group -> charts */
	private final Map<String, Map<String, List<Chart>>> regions = new LinkedHashMap<>();
	private final Map<String, Integer> groupXp = new HashMap<>();
	/** The bottles in a drink crate, by chart. */
	private final Map<Integer, Set<Integer>> bottles = new HashMap<>();
	/** Moorings by the id the game uses for the port of a boat. */
	private final Map<Integer, Dock> docks = new HashMap<>();

	/** Sea creatures that attack boats: the keel it takes to not be hurt by them, by NPC id. */
	private final Map<Integer, Integer> creatures = new HashMap<>();
	/** Where they live: x, y and the keel it takes. */
	private final List<int[]> spawns = new ArrayList<>();

	ChartData()
	{
		List<Chart> list = new ArrayList<>();
		for (String ocean : OCEANS)
		{
			regions.put(ocean, new TreeMap<>());
		}
		Map<String, String[]> guide = new HashMap<>();
		read("guide.tsv").forEach(f -> guide.put(f[0], f));
		for (String[] f : read("charts.tsv"))
		{
			WorldPoint second = f[5].equals("-1") ? null : point(f[5], f[6]);
			boolean limited = !f[14].equals("-");
			Chart c = new Chart(Integer.parseInt(f[0]), f[1], ChartType.valueOf(f[2]), point(f[3], f[4]), second, point(f[7], f[8]),
				Integer.parseInt(f[9]), f[10], f[11], f[12], f[13].equals("-") ? null : Hazard.valueOf(f[13]),
				limited ? BoatSize.valueOf(f[14].toUpperCase()) : null, limited && Character.isUpperCase(f[14].charAt(0)),
				Integer.parseInt(f[15]), Integer.parseInt(f[16]), Integer.parseInt(f[17]), Integer.parseInt(f[18]), Integer.parseInt(f[19]),
				guide.get(f[0])[1], guide.get(f[0]).length > 2 ? guide.get(f[0])[2] : "");
			list.add(c);
			byVarbit.put(c.getVarbit(), c);
			regions.get(c.getOcean()).computeIfAbsent(c.getGroup(), g -> new ArrayList<>()).add(c);
		}
		for (String[] f : read("seas.tsv"))
		{
			groupXp.put(f[1], Integer.parseInt(f[2]));
		}
		for (String[] f : read("bottles.tsv"))
		{
			bottles.put(Integer.parseInt(f[0]), Arrays.stream(f[1].split(",")).map(Integer::valueOf).collect(Collectors.toSet()));
		}
		for (String[] f : read("docks.tsv"))
		{
			docks.put(Integer.parseInt(f[0]), new Dock(f[1], point(f[2], f[3]), point(f[4], f[5]), Integer.parseInt(f[6])));
		}
		for (String[] f : read("creatures.tsv"))
		{
			int keel = Integer.parseInt(f[2]);
			creatures.put(Integer.parseInt(f[0]), keel);
			for (String at : f[3].split(" "))
			{
				String[] xy = at.split(",");
				spawns.add(new int[]{Integer.parseInt(xy[0]), Integer.parseInt(xy[1]), keel});
			}
		}
		charts = Collections.unmodifiableList(list);
	}

	/** The dock with its gangplank here, or null. */
	private Dock dockAt(WorldPoint gangplank)
	{
		return docks.values().stream().filter(d -> d.getGangplank().equals(gangplank)).findFirst().orElse(null);
	}

	/** Where to leave the boat at this stop, or null. */
	Dock dockFor(Stop stop)
	{
		return stop.isSwitch() ? stop.getSwap().getDock() : stop.isOnFoot() ? dockAt(stop.getTarget()) : null;
	}

	/** Puts the charts that stand in the water in the way of boats. Bubbles and ripples are harmless, and the others aren't objects. */
	void block(Water water)
	{
		for (Chart c : charts)
		{
			if (c.getType() == ChartType.GENERIC || c.getType() == ChartType.DRINK_CRATE)
			{
				water.block(c.getLocation().getX(), c.getLocation().getY(), c.getWidth(), c.getHeight());
			}
		}
	}

	boolean isBottle(int item)
	{
		return bottles.values().stream().anyMatch(b -> b.contains(item));
	}

	/** What to click in the inventory at this stop; empty when only the object or NPC matters. */
	Set<Integer> itemsFor(Stop stop)
	{
		if (stop.getKind() == Stop.Kind.READING)
		{
			return Set.of(ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY);
		}
		if (stop.getKind() == Stop.Kind.DUCK)
		{
			return Set.of(ItemID.SAILING_CHARTING_CURRENT_DUCK);
		}
		if (stop.getKind() != Stop.Kind.CHART)
		{
			return Set.of();
		}
		switch (stop.getChart().getType())
		{
			case SPYGLASS:
				return Set.of(ItemID.SAILING_CHARTING_SPYGLASS);
			case DRINK_CRATE:
				return bottles.get(stop.getChart().getId());
			case MERMAID_GUIDE:
				return Set.of(ItemID.HUNDRED_PIRATE_DIVING_HELMET, ItemID.HUNDRED_PIRATE_DIVING_BACKPACK, ItemID.MEDALLION_OF_THE_DEEP);
			default:
				return Set.of();
		}
	}

	private static WorldPoint point(String x, String y)
	{
		return new WorldPoint(Integer.parseInt(x), Integer.parseInt(y), 0);
	}

	private static List<String[]> read(String name)
	{
		List<String[]> rows = new ArrayList<>();
		try (BufferedReader in = new BufferedReader(new InputStreamReader(ChartData.class.getResourceAsStream(name), StandardCharsets.UTF_8)))
		{
			for (String line = in.readLine(); line != null; line = in.readLine())
			{
				if (!line.startsWith("#"))
				{
					rows.add(line.split("\t"));
				}
			}
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
		return rows;
	}
}
