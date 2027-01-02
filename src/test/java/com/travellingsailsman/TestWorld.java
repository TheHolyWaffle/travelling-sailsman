package com.travellingsailsman;

import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import net.runelite.api.Quest;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;

/** Shared fixtures. */
class TestWorld
{
	// the plugin reads these from the client; written by tools/UpdateData.java
	static final Water WATER = new Water(read("water.bin.gz"));
	static final List<String[]> TABLES = lines("tables.tsv.gz");
	static final MapObjects OBJECTS = objects();
	static final ChartData DATA = data(TABLES);
	static final SeaMap MAP = new SeaMap(WATER, DATA);
	/** Shared, because it remembers the distances between places. */
	static final RoutePlanner PLANNER = new RoutePlanner(MAP, DATA);
	/** Search steps per stop: far fewer than a player gets, but enough for a sensible route. */
	static final int STEPS = 500;
	/** Carries everything but the crowbar. */
	static final Guide GUIDE = new Guide(Set.of(ItemID.SAILING_CHARTING_SPYGLASS, ItemID.SAILING_CHARTING_CURRENT_DUCK, ItemID.MEDALLION_OF_THE_DEEP), Set.of());

	private static byte[] read(String name)
	{
		try (InputStream in = new GZIPInputStream(TestWorld.class.getResourceAsStream(name)))
		{
			return in.readAllBytes();
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
	}

	private static List<String[]> lines(String name)
	{
		return new String(read(name), StandardCharsets.UTF_8).lines().map(l -> l.split("\t")).collect(Collectors.toList());
	}

	private static MapObjects objects()
	{
		MapObjects objects = new MapObjects();
		for (String[] f : lines("objects.tsv.gz"))
		{
			int[] n = Arrays.stream(f).mapToInt(Integer::parseInt).toArray();
			if (n.length == 3)
			{
				objects.size(n[0], n[1], n[2]);
			}
			else
			{
				objects.add(n[0], n[3], n[4], n[1], n[2]);
			}
		}
		return objects;
	}

	/** The charts according to these tables, each line in the form of {@link GameTables#toLines}. */
	static ChartData data(List<String[]> lines)
	{
		return new ChartData(new GameTables(source(lines)), OBJECTS, WATER);
	}

	static GameTables.Source source(List<String[]> lines)
	{
		Map<Integer, Map<Integer, Map<Integer, Object[]>>> tables = new HashMap<>();
		for (String[] f : lines)
		{
			Object[] values = Arrays.stream(f).skip(3).map(v -> v.charAt(0) == 's' ? v.substring(1) : (Object) Integer.valueOf(v.substring(1))).toArray();
			tables.computeIfAbsent(Integer.valueOf(f[0]), t -> new TreeMap<>()).computeIfAbsent(Integer.valueOf(f[1]), r -> new HashMap<>()).put(Integer.valueOf(f[2]), values);
		}
		return new GameTables.Source()
		{
			@Override
			public List<Integer> rows(int table)
			{
				return tables.containsKey(table) ? List.copyOf(tables.get(table).keySet()) : List.of();
			}

			@Override
			public Object[] values(int row, int column)
			{
				return tables.values().stream().filter(t -> t.containsKey(row)).findFirst().get().get(row).get(column);
			}
		};
	}

	static PlayerState.PlayerStateBuilder maxed()
	{
		return PlayerState.builder().level(99).finished(EnumSet.allOf(Quest.class)).conchAccess(true)
			.completed(Collections.emptySet()).unsafe(0).boat(BoatSize.RAFT).gearKnown(true);
	}

	static Filter.FilterBuilder everything()
	{
		return Filter.builder().excludedRegions(Set.of()).types(EnumSet.allOf(ChartType.class)).skipped(Set.of())
			.boost(0).drinks(DrinkPolicy.SHORTCUT).harmfulDrinks(true);
	}

	static List<Stop> stops(PlayerState p, Predicate<Chart> which)
	{
		List<Stop> out = new ArrayList<>();
		DATA.getCharts().stream().filter(which).forEach(c -> out.addAll(Stop.of(c, Stop.Stage.NONE, p)));
		return out;
	}

	/** The ids of these charts. */
	static Set<Integer> ids(Predicate<Chart> which)
	{
		return DATA.getCharts().stream().filter(which).map(Chart::getId).collect(Collectors.toSet());
	}

	/** Every group of charts except these, to leave out. */
	static Set<String> allBut(String... groups)
	{
		return DATA.getCharts().stream().map(Chart::getGroup).filter(g -> !List.of(groups).contains(g)).collect(Collectors.toSet());
	}

	/** What the panel shows for the charts that exist. */
	static Overview overview(Overview.Status status, PlayerState p, Filter f, Route route, String boarding)
	{
		return Overview.of(status, p, f, DATA, route, 2.5, false, null, boarding, GUIDE, true);
	}

	/** What the panel shows before there is a route. */
	static Overview overview(PlayerState p, Filter f)
	{
		return overview(Overview.Status.READY, p, f, Route.EMPTY, null);
	}

	/** The first stop for a chart. */
	static Stop stop(Chart c)
	{
		return Stop.of(c, Stop.Stage.NONE, maxed().build()).get(0);
	}

	static List<Stop> order(RoutePlanner planner, WorldPoint start, List<Stop> stops, PlayerState p, boolean warm)
	{
		return planner.order(start, stops, p, DrinkPolicy.SHORTCUT, true, warm, STEPS, () -> false, percent -> { });
	}

	/** Everything in a panel, from top to bottom. */
	static Stream<Component> components(Container in)
	{
		return Arrays.stream(in.getComponents()).flatMap(c -> Stream.concat(Stream.of(c), c instanceof Container ? components((Container) c) : Stream.empty()));
	}

	/** Whether there is safe water at most this many tiles away. */
	static boolean isSafe(WorldPoint p, int margin, int hazards)
	{
		return Stream.of(p, p.dx(margin), p.dx(-margin), p.dy(margin), p.dy(-margin)).anyMatch(q -> !MAP.isDangerous(q.getX(), q.getY(), hazards));
	}
}
