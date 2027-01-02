package com.travellingsailsman;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Quest;
import net.runelite.api.coords.WorldArea;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.DBTableID.SailingBoatFacilityStats;
import net.runelite.api.gameval.DBTableID.SailingChartingCore;
import net.runelite.api.gameval.DBTableID.SailingDock;
import net.runelite.api.gameval.DBTableID.SailingSea;
import net.runelite.api.gameval.DBTableID.SailingSeaHazard;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;

/**
 * Everything about the charts. Most of it comes from the client, so it changes along with the game. What the client doesn't
 * know is in files that are built by tools/UpdateData.java.
 */
@Slf4j
@Getter
class ChartData
{
	private static final Map<String, Integer> OCEAN_XP = Map.of("Ardent Ocean", 5000, "Sunset Ocean", 2000, "Unquiet Ocean", 6000,
		"Miscellaneous", 15000, "Western Ocean", 20000, "Shrouded Ocean", 30000, "Northern Ocean", 35000);
	/** The flag that says whether a chart is done; that of the other charts follow in the order of their ids. */
	private static final int FIRST_FLAG = VarbitID.SAILING_CHARTING_GENERIC_BOARD_PORT_SARIM_COMPLETE;
	/** The type of the groups of charts that aren't a sea, like all crates together. */
	private static final int BONUS = 2;
	/** How close a boat should be able to get to a chart, in tiles. Most can be charted from a little further. */
	private static final int CHART_FROM = 8;

	/** What there is before the game has been read. */
	static final ChartData NONE = new ChartData();

	private final List<Chart> charts = new ArrayList<>();
	@Getter(AccessLevel.NONE)
	private final Map<Integer, Chart> byId = new HashMap<>();
	private final Map<Integer, Chart> byVarbit = new HashMap<>();
	/** ocean -> group -> charts, in the order players unlock the oceans */
	private final Map<String, Map<String, List<Chart>>> regions = new LinkedHashMap<>();
	/** For completing an ocean or a group. */
	@Getter(AccessLevel.NONE)
	private final Map<String, Integer> xp = new HashMap<>(OCEAN_XP);
	/** Seas, oceans and types with charts that were left out or are newer than this version. */
	private final Set<String> incomplete = new HashSet<>();
	/** The bottles in a drink crate, by chart. */
	private final Map<Integer, Set<Integer>> bottles = new HashMap<>();
	/** By the id the game uses for the port of a boat. */
	private final Map<Integer, Dock> docks = new HashMap<>();
	private final Map<Hazard, Upgrade> upgrades = new EnumMap<>(Hazard.class);

	/** Sea creatures that attack boats: the keel it takes to not be hurt by them, by NPC id. */
	private final Map<Integer, Integer> creatures = new HashMap<>();
	/** Where they live: x, y and the keel it takes. */
	private final List<int[]> spawns = new ArrayList<>();

	private ChartData()
	{
	}

	/**
	 * @param objects has the places of {@link #objects()}
	 * @throws IllegalStateException when the game has changed so much that this can't be right
	 */
	ChartData(GameTables game, MapObjects objects, Water water)
	{
		for (Hazard h : Hazard.values())
		{
			upgrades.put(h, upgrade(h, game));
		}
		Map<Integer, Dock> dockRows = docks(game, objects);
		charts(game, objects, water, dockRows);
		block(water);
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
	}

	/** The objects whose place on the map we need. */
	static Set<Integer> objects()
	{
		Set<Integer> all = new HashSet<>();
		read("docks.tsv").forEach(f -> all.addAll(List.of(Integer.valueOf(f[1]), Integer.valueOf(f[2]))));
		read("charts.tsv").stream().filter(f -> !f[OBJECT].equals("-")).forEach(f -> all.add(Integer.valueOf(f[OBJECT])));
		Arrays.stream(ChartType.values()).filter(t -> !t.isNpc() && t.getMarker() > 0).forEach(t -> all.add(t.getMarker()));
		return all;
	}

	/** The cheapest part that helps against this. */
	private static Upgrade upgrade(Hazard h, GameTables game)
	{
		Map<Integer, GameTables.Row> stats = game.table(SailingBoatFacilityStats.ID);
		int[] columns = GameTables.COLUMNS.get(h.getParts());
		int sailing = columns[GameTables.SAILING];
		List<GameTables.Row> parts = game.table(h.getParts()).values().stream()
			.filter(p -> Arrays.stream(p.numbers(columns[GameTables.STATS])).mapToObj(stats::get).anyMatch(s -> s != null && s.number(h.getResistance()) > 0))
			.sorted(Comparator.comparingInt(p -> p.number(sailing))).collect(Collectors.toList());
		if (parts.isEmpty())
		{
			throw new IllegalStateException("nothing helps against " + h);
		}
		GameTables.Row least = parts.get(0);
		// "Oak mast and linen sails" is called an oak mast
		String name = least.text(columns[GameTables.NAME]).toLowerCase().split(" and ")[0];
		boolean better = parts.get(parts.size() - 1).number(sailing) > least.number(sailing);
		return new Upgrade(("aeiou".indexOf(name.charAt(0)) < 0 ? "a " : "an ") + name + (better ? " or better" : ""),
			least.number(sailing), least.number(columns[GameTables.CONSTRUCTION]), h.getNote());
	}

	/** @return the same docks, by the number the game's tables use for them */
	private Map<Integer, Dock> docks(GameTables game, MapObjects objects)
	{
		Map<Integer, String[]> files = new HashMap<>();
		read("docks.tsv").forEach(f -> files.put(Integer.valueOf(f[0]), f));
		Map<Integer, Quest> quests = Arrays.stream(Quest.values()).collect(Collectors.toMap(Quest::getId, q -> q));
		Map<Integer, Dock> rows = new HashMap<>();
		game.table(SailingDock.ID).forEach((id, row) ->
		{
			int dock = row.number(SailingDock.COL_DOCK_ID);
			String name = row.text(SailingDock.COL_NICE_NAME);
			String[] f = files.get(dock);
			WorldArea buoy = f == null ? null : objects.find(Integer.parseInt(f[1]), point(f[3], f[4]));
			WorldArea plank = f == null ? null : objects.find(Integer.parseInt(f[2]), point(f[5], f[6]));
			if (buoy == null || plank == null)
			{
				log.warn("Left out the dock {} {}, because it isn't on the map", dock, name);
				return;
			}
			int quest = row.number(SailingDock.COL_QUEST_REQUIRED);
			// nobody has finished a quest that we don't know
			int level = quest < 0 || quests.containsKey(quest) ? row.number(SailingDock.COL_LEVEL_REQUIRED) : Integer.MAX_VALUE;
			Dock d = new Dock(name, middle(buoy), middle(plank), Integer.parseInt(f[2]), level, quests.get(quest));
			docks.put(dock, d);
			rows.put(id, d);
		});
		return rows;
	}

	private static WorldPoint middle(WorldArea a)
	{
		return new WorldPoint(a.getX() + a.getWidth() / 2, a.getY() + a.getHeight() / 2, 0);
	}

	// the columns of charts.tsv
	private static final int ID = 0, NAME = 1, OBJECT = 2, NPC = 3, AT = 4, THEN = 6, BOAT = 8, HAZARD = 9, DOCK = 10, BOTTLES = 11, ANSWER = 12;

	private static final String LEFT_OUT = "Left out chart {} {}, because the game no longer has all of it";

	private void charts(GameTables game, MapObjects objects, Water water, Map<Integer, Dock> dockRows)
	{
		Map<Integer, GameTables.Row> seas = game.table(SailingSea.ID);
		Map<Integer, GameTables.Row> tasks = new TreeMap<>();
		game.table(SailingChartingCore.ID).values().forEach(t -> tasks.put(t.number(SailingChartingCore.COL_UNIQUE_ID), t));
		Map<Integer, Integer> levels = levels(tasks.values(), seas);
		seas.values().stream().filter(s -> s.number(SailingSea.COL_OCEAN) < 0)
			.sorted(Comparator.<GameTables.Row>comparingInt(s -> s.number(SailingSea.COL_REQUIRED_LEVEL)).thenComparingInt(s -> s.number(SailingSea.COL_UNIQUE_ID)))
			.forEach(s -> regions.put(s.text(SailingSea.COL_NAME), new TreeMap<>()));
		Map<Integer, Integer> bonuses = read("xp.tsv").stream().collect(Collectors.toMap(f -> Integer.valueOf(f[0]), f -> Integer.valueOf(f[1])));
		Set<Hazard> confirmed = EnumSet.noneOf(Hazard.class);

		for (String[] f : read("charts.tsv"))
		{
			int id = Integer.parseInt(f[ID]);
			GameTables.Row task = tasks.remove(id);
			ChartType type = task == null ? null : ChartType.of(task.number(SailingChartingCore.COL_CHARTING_TYPE));
			if (type == null)
			{
				log.warn(LEFT_OUT, id, f[NAME]);
				continue;
			}
			int thing = type.getMarker() > 0 ? type.getMarker() : number(f[type.isNpc() ? NPC : OBJECT]);
			WorldPoint near = point(f[AT], f[AT + 1]);
			WorldArea at = type == ChartType.GENERIC ? objects.find(thing, near) : near == null ? null : objects.at(thing, near);
			Dock dock = dockRows.get(task.number(SailingChartingCore.COL_REQUIRED_DOCK));
			if (!f[DOCK].equals("-"))
			{
				dock = docks.get(Integer.valueOf(f[DOCK]));
			}
			Drink drink = Drink.of(id);
			Dock port = drink == null ? null : docks.get(drink.getPort());
			GameTables.Row sea = seas.get(task.number(SailingChartingCore.COL_SAILING_SEA));
			GameTables.Row parent = ocean(sea, seas);
			if (at == null || parent == null || dock == null && (!f[DOCK].equals("-") || task.number(SailingChartingCore.COL_REQUIRED_DOCK) >= 0)
				|| port == null && drink != null && drink.movesBoat())
			{
				log.warn(LEFT_OUT, id, f[NAME]);
				continue;
			}
			WorldPoint location = new WorldPoint(at.getX(), at.getY(), 0);
			WorldPoint boat = dock == null ? location : dock.getGangplank();

			GameTables.Row second = seas.get(task.number(SailingChartingCore.COL_SAILING_SEA_SECONDARY));
			String group = group(sea);
			String ocean = parent.text(SailingSea.COL_NAME);
			xp.put(group, bonuses.getOrDefault(Math.max(sea.number(SailingSea.COL_REQUIRED_LEVEL), sea.number(SailingSea.COL_XP_LEVEL)), 0));

			GameTables.Row listed = game.table(SailingSeaHazard.ID).get(task.number(SailingChartingCore.COL_HAZARD));
			Hazard around = hazardAround(water, boat);
			Hazard known = listed == null ? null : Hazard.of(listed.text(SailingSeaHazard.COL_NAME));
			if (known != null && known == around)
			{
				confirmed.add(known);
			}
			Hazard needed = f[HAZARD].equals("-") ? known : Hazard.valueOf(f[HAZARD]);
			int level = Math.max(levels.getOrDefault(type.getCode(), 1), Math.max(needed == null ? 1 : upgrades.get(needed).getSailing(), dock == null ? 1 : dock.getLevel()));
			// the game doesn't always say so
			Hazard hazard = needed == null ? around : needed;

			boolean limited = !f[BOAT].equals("-");
			Chart c = new Chart(id, f[NAME], type, location, point(f[THEN], f[THEN + 1]), boat, level, ocean, group,
				(second == null ? sea : second).text(SailingSea.COL_NAME), hazard, upgrades.get(hazard),
				limited ? BoatSize.valueOf(f[BOAT].toUpperCase()) : null, limited && Character.isUpperCase(f[BOAT].charAt(0)),
				FIRST_FLAG + id, type.isNpc() ? -1 : thing, type.isNpc() ? thing : -1, at.getWidth(), at.getHeight(), drink, port,
				type.place(task.text(SailingChartingCore.COL_HINT)), f.length > ANSWER ? f[ANSWER] : "");
			charts.add(c);
			byId.put(id, c);
			byVarbit.put(c.getVarbit(), c);
			regions.get(ocean).computeIfAbsent(group, g -> new ArrayList<>()).add(c);
			if (!f[BOTTLES].equals("-"))
			{
				bottles.put(id, Arrays.stream(f[BOTTLES].split(",")).map(Integer::valueOf).collect(Collectors.toSet()));
			}
		}
		if (!tasks.isEmpty())
		{
			log.warn("The game has charts that are too new for this version: {}", tasks.keySet());
		}
		for (GameTables.Row task : game.table(SailingChartingCore.ID).values())
		{
			if (byId.containsKey(task.number(SailingChartingCore.COL_UNIQUE_ID)))
			{
				continue;
			}
			GameTables.Row sea = seas.get(task.number(SailingChartingCore.COL_SAILING_SEA));
			GameTables.Row ocean = ocean(sea, seas);
			ChartType type = ChartType.of(task.number(SailingChartingCore.COL_CHARTING_TYPE));
			incomplete.add(sea == null ? "an unknown sea" : group(sea));
			if (ocean != null)
			{
				incomplete.add(ocean.text(SailingSea.COL_NAME));
			}
			if (type != null)
			{
				incomplete.add(type.getLabel());
			}
		}
		regions.values().removeIf(Map::isEmpty);
		if (confirmed.size() < Hazard.COUNT)
		{
			// then we'd send boats into it
			throw new IllegalStateException("can only recognize the water of " + confirmed);
		}
	}

	/** The ocean this sea is in; null when the game has none for it. */
	private static GameTables.Row ocean(GameTables.Row sea, Map<Integer, GameTables.Row> seas)
	{
		return sea == null ? null : seas.get(sea.number(SailingSea.COL_OCEAN));
	}

	private static String group(GameTables.Row sea)
	{
		String name = sea.text(SailingSea.COL_NAME);
		// the way the selection of older versions is saved
		return sea.number(SailingSea.COL_TYPE) == BONUS ? name.charAt(0) + name.substring(1).toLowerCase() : name;
	}

	/** The level for each type of chart: that of the group of charts of that type. */
	private static Map<Integer, Integer> levels(Collection<GameTables.Row> tasks, Map<Integer, GameTables.Row> seas)
	{
		Map<Integer, Integer> levels = new HashMap<>();
		for (GameTables.Row t : tasks)
		{
			GameTables.Row sea = seas.get(t.number(SailingChartingCore.COL_SAILING_SEA));
			if (sea != null && sea.number(SailingSea.COL_TYPE) == BONUS)
			{
				levels.put(t.number(SailingChartingCore.COL_CHARTING_TYPE), sea.number(SailingSea.COL_REQUIRED_LEVEL));
			}
		}
		return levels;
	}

	/** What is dangerous about the water here; null when there is calm water close enough to chart from. */
	private static Hazard hazardAround(Water water, WorldPoint p)
	{
		int hazard = 0;
		double least = Double.MAX_VALUE;
		for (int dx = -CHART_FROM; dx <= CHART_FROM; dx++)
		{
			for (int dy = -CHART_FROM; dy <= CHART_FROM; dy++)
			{
				int kind = water.kind(p.getX() + dx, p.getY() + dy);
				double d = Math.hypot(dx, dy);
				if (kind == 1 && d <= CHART_FROM)
				{
					return null;
				}
				if (kind > 1 && d < least)
				{
					least = d;
					hazard = kind - 1;
				}
			}
		}
		return hazard == 0 ? null : Hazard.values()[hazard - 1];
	}

	/** Null when there is none with this id. */
	Chart getChart(int id)
	{
		return byId.get(id);
	}

	/** For completing an ocean or a group of charts, 0 when unknown. */
	int xp(String region)
	{
		return xp.getOrDefault(region, 0);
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
	private void block(Water water)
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
		if (stop.isSwitch() || stop.getKind() == Stop.Kind.DUCK_END)
		{
			return Set.of();
		}
		Chart c = stop.getChart();
		Tool tool = Tool.of(c.getType());
		return c.getType() == ChartType.DRINK_CRATE ? bottles.get(c.getId()) : tool == null ? Set.of() : tool.items();
	}

	private static int number(String cell)
	{
		return cell.equals("-") ? -1 : Integer.parseInt(cell);
	}

	/** Null when the file doesn't say. */
	private static WorldPoint point(String x, String y)
	{
		return x.equals("-") ? null : new WorldPoint(Integer.parseInt(x), Integer.parseInt(y), 0);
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
