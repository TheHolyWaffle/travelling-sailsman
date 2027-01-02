package com.travellingsailsman;

import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import net.runelite.api.Quest;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;

/** Shared fixtures. */
class TestWorld
{
	static final ChartData DATA = new ChartData();
	/** The plugin reads this from the client. Written by tools/UpdateData.java. */
	static final Water WATER = water();
	static final SeaMap MAP = new SeaMap(WATER, DATA);
	/** Shared, because it remembers the distances between places. */
	static final RoutePlanner PLANNER = new RoutePlanner(MAP, DATA);
	/** Search steps per stop: far fewer than a player gets, but enough for a sensible route. */
	static final int STEPS = 500;
	/** Carries everything but the crowbar. */
	static final Guide GUIDE = new Guide(Set.of(ItemID.SAILING_CHARTING_SPYGLASS, ItemID.SAILING_CHARTING_CURRENT_DUCK, ItemID.MEDALLION_OF_THE_DEEP), Set.of());

	private static Water water()
	{
		try (InputStream in = new GZIPInputStream(TestWorld.class.getResourceAsStream("water.bin.gz")))
		{
			Water water = new Water(in.readAllBytes());
			DATA.block(water);
			return water;
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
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
