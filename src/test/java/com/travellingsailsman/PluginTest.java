package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.inject.Guice;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.ItemContainer;
import net.runelite.api.Player;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Plays through routes with a fake client; the test thread is the client thread. */
public class PluginTest
{
	private final BlockingQueue<Runnable> clientThread = new LinkedBlockingQueue<>();
	private final Map<Integer, Integer> varbits = new HashMap<>();
	private final Map<String, String> profile = new HashMap<>();
	private final List<PluginMessage> messages = new ArrayList<>();
	private final Set<Integer> inventory = new HashSet<>();
	private final Client client = mock(Client.class);
	private final TravellingSailsmanConfig config = mock(TravellingSailsmanConfig.class, CALLS_REAL_METHODS);
	private final Player me = mock(Player.class);
	private final WorldView top = mock(WorldView.class);
	private final WorldView deck = mock(WorldView.class);
	private final WorldEntity boat = mock(WorldEntity.class);
	private final ItemContainer items = mock(ItemContainer.class);
	private TravellingSailsmanPlugin plugin;
	private boolean seenJump;
	// fields, because the Swing thread reads them and mocks cannot be changed while in use
	private volatile String excludedRegions = "";
	private volatile String excludedTypes = "";

	@Before
	@SuppressWarnings("unchecked")
	public void start() throws Exception
	{
		ClientThread thread = mock(ClientThread.class);
		doAnswer(i -> clientThread.add(i.getArgument(0))).when(thread).invoke(any(Runnable.class));
		doAnswer(i -> clientThread.add(i.getArgument(0))).when(thread).invokeLater(any(Runnable.class));
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getAccountHash()).thenReturn(1L);
		when(client.getWorldType()).thenReturn(java.util.EnumSet.noneOf(net.runelite.api.WorldType.class));
		when(client.getRealSkillLevel(any())).thenReturn(99);
		when(client.getIntStack()).thenReturn(new int[]{2});
		when(client.getVarbitValue(anyInt())).thenAnswer(i -> varbits.getOrDefault(i.<Integer>getArgument(0), 0));
		when(client.getLocalPlayer()).thenReturn(me);
		when(client.getTopLevelWorldView()).thenReturn(top);
		when(client.getWorldView(anyInt())).thenReturn(top);
		when(client.getItemContainer(InventoryID.INV)).thenReturn(items);
		when(items.getItems()).thenAnswer(i -> inventory.stream().map(id -> new net.runelite.api.Item(id, 1)).toArray(net.runelite.api.Item[]::new));
		when(items.contains(anyInt())).thenAnswer(i -> inventory.contains(i.<Integer>getArgument(0)));
		when(top.isTopLevel()).thenReturn(true);
		when(deck.getId()).thenReturn(7);
		when(boat.getWorldView()).thenReturn(deck);
		IndexedObjectSet<WorldEntity> boats = mock(IndexedObjectSet.class);
		when(boats.iterator()).thenAnswer(i -> List.of(boat).iterator());
		doAnswer(i -> boats).when(top).worldEntities();
		ashore(new WorldPoint(3000, 3300, 0));

		ConfigManager configs = mock(ConfigManager.class);
		when(configs.getRSProfileConfiguration(anyString(), anyString())).thenAnswer(i -> profile.get(i.<String>getArgument(1)));
		doAnswer(i -> profile.put(i.getArgument(1), String.valueOf(i.<Object>getArgument(2)))).when(configs).setRSProfileConfiguration(anyString(), anyString(), any());
		doAnswer(i -> profile.remove(i.<String>getArgument(1))).when(configs).unsetRSProfileConfiguration(anyString(), anyString());
		EventBus bus = mock(EventBus.class);
		doAnswer(i -> messages.add(i.getArgument(0))).when(bus).post(any(PluginMessage.class));
		ItemManager itemManager = mock(ItemManager.class);
		when(itemManager.getImage(anyInt())).thenReturn(new AsyncBufferedImage(thread, 36, 32, BufferedImage.TYPE_INT_ARGB));

		when(config.excludedRegions()).thenAnswer(i -> excludedRegions);
		when(config.excludedTypes()).thenAnswer(i -> excludedTypes);
		only("Bay of Sarim", "Lumbridge Basin", "Catherby Bay");
		plugin = Guice.createInjector(b ->
		{
			b.bind(Client.class).toInstance(client);
			b.bind(ClientThread.class).toInstance(thread);
			b.bind(ClientToolbar.class).toInstance(mock(ClientToolbar.class));
			b.bind(ConfigManager.class).toInstance(configs);
			b.bind(EventBus.class).toInstance(bus);
			b.bind(ItemManager.class).toInstance(itemManager);
			b.bind(OverlayManager.class).toInstance(mock(OverlayManager.class));
			b.bind(TravellingSailsmanConfig.class).toInstance(config);
			b.bind(RouteMapOverlay.class).toInstance(mock(RouteMapOverlay.class));
			b.bind(ChartSceneOverlay.class).toInstance(mock(ChartSceneOverlay.class));
			b.bind(DialogOverlay.class).toInstance(mock(DialogOverlay.class));
			b.bind(ItemOverlay.class).toInstance(mock(ItemOverlay.class));
			b.bind(NextStopOverlay.class).toInstance(mock(NextStopOverlay.class));
		}).getInstance(TravellingSailsmanPlugin.class);
		for (Hazard h : Hazard.values())
		{
			varbits.put(h.getVarbit(), 1);
		}
		plugin.startUp();
		tick();
	}

	@After
	public void stop()
	{
		plugin.shutDown();
		drain();
	}

	private void only(String... seas)
	{
		Set<String> off = TestWorld.DATA.getRegions().values().stream().flatMap(m -> m.keySet().stream()).collect(Collectors.toSet());
		off.removeAll(Set.of(seas));
		excludedRegions = String.join(",", off);
	}

	private void ashore(WorldPoint at)
	{
		when(me.getWorldView()).thenReturn(top);
		when(me.getWorldLocation()).thenReturn(at);
		when(me.getLocalLocation()).thenReturn(local(at));
		varbits.put(VarbitID.SAILING_BOARDED_BOAT, 0);
	}

	private static LocalPoint local(WorldPoint p)
	{
		return new LocalPoint(p.getX() * 128 + 64, p.getY() * 128 + 64, -1);
	}

	private void sail(WorldPoint to)
	{
		when(me.getWorldView()).thenReturn(deck);
		LocalPoint at = local(to);
		when(boat.getLocalLocation()).thenReturn(at);
		when(boat.getTargetLocation()).thenReturn(at);
		when(boat.transformToMainWorld(any())).thenReturn(at);
		varbits.put(VarbitID.SAILING_BOARDED_BOAT, 1);
	}

	private void set(int varbit, int value)
	{
		varbits.put(varbit, value);
		VarbitChanged e = new VarbitChanged();
		e.setVarbitId(varbit);
		e.setValue(value);
		plugin.onVarbitChanged(e);
	}

	private void hold(int... ids)
	{
		inventory.clear();
		for (int id : ids)
		{
			inventory.add(id);
		}
		plugin.onItemContainerChanged(new ItemContainerChanged(InventoryID.INV, items));
	}

	private void drain()
	{
		for (Runnable r = clientThread.poll(); r != null; r = clientThread.poll())
		{
			r.run();
		}
	}

	private void tick()
	{
		drain();
		plugin.onGameTick(new GameTick());
		drain();
	}

	private void until(BooleanSupplier done) throws InterruptedException
	{
		for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); !done.getAsBoolean(); )
		{
			assertTrue("timed out", System.nanoTime() < end);
			Runnable r = clientThread.poll(50, TimeUnit.MILLISECONDS);
			if (r != null)
			{
				r.run();
			}
		}
	}

	private void plan() throws InterruptedException
	{
		plugin.actions().plan();
		until(() -> !plugin.getRoute().isEmpty());
	}

	/** Does what the next stop asks for. */
	private void doNext()
	{
		Stop s = plugin.getRoute().next().getStop();
		sail(s.getTarget());
		tick();
		if (s.getChart().onFoot() && s.getKind() != Stop.Kind.READING)
		{
			ashore(s.getChart().getLocation());
			tick();
		}
		switch (s.getKind())
		{
			case COLLECT:
				hold(ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY);
				break;
			case READING:
				hold(ItemID.SAILING_CHARTING_WEATHER_STATION_FULL);
				break;
			case DUCK:
				ChatMessage m = new ChatMessage();
				m.setType(ChatMessageType.GAMEMESSAGE);
				m.setMessage("You release your current duck into the water.");
				plugin.onChatMessage(m);
				break;
			default:
				if (s.getKind() == Stop.Kind.RETURN)
				{
					hold();
				}
				set(s.getChart().getVarbit(), 1);
				if (s.isJump())
				{
					seenJump = true;
					ashore(s.getEnd());
				}
		}
		tick();
	}

	@Test
	public void followsARouteToTheEnd() throws Exception
	{
		only("Bay of Sarim", "Strait of Khazard", "Bonus weather");
		plan();
		long cautious = plugin.getRoute().charts();
		// boarding once shows what the boat can handle
		sail(PlayerState.PORT_SARIM);
		tick();
		ashore(PlayerState.PORT_SARIM);
		tick();
		plugin.actions().stop();
		drain();
		messages.clear();
		plan();
		long charts = plugin.getRoute().charts();
		assertEquals(TestWorld.DATA.getCharts().stream().filter(c -> Set.of("Bay of Sarim", "Strait of Khazard", "Bonus weather").contains(c.getGroup())).count(), charts);
		assertTrue("unknown gear should leave out hazards", cautious < charts);
		assertTrue("nothing to steer while ashore", messages.isEmpty());
		Set<Stop.Kind> seen = new HashSet<>();
		int steps = 0;
		Stop last = null;
		while (!plugin.getRoute().isEmpty())
		{
			assertTrue("the route should get shorter", steps++ < 4 * charts);
			Stop s = plugin.getRoute().next().getStop();
			seen.add(s.getKind());
			last = s;
			doNext();
			// waits for the new plan when the last stop led away from the route
			until(() ->
			{
				tick();
				return plugin.getRoute().isEmpty() || !plugin.getRoute().next().getStop().equals(s);
			});
		}
		assertEquals(java.util.EnumSet.of(Stop.Kind.CHART, Stop.Kind.DUCK, Stop.Kind.DUCK_END, Stop.Kind.COLLECT, Stop.Kind.READING, Stop.Kind.RETURN), seen);
		assertTrue(seenJump);
		assertTrue(plugin.getProgress().isFinished());
		assertEquals(charts, plugin.getProgress().getTotal());
		System.out.println("followed " + steps + " stops: " + seen);
		// ending on land, it's the path to walk that has to go
		assertEquals(last.isOnFoot() ? "getTarget" : "clear", messages.get(messages.size() - 1).getName());
		PluginMessage first = messages.get(0);
		assertEquals("chartplotter", first.getNamespace());
		assertEquals("chart", first.getName());
		WorldPoint p = new WorldPoint((Integer) first.getData().get("x"), (Integer) first.getData().get("y"), 0);
		assertTrue("Chart Plotter needs open water", TestWorld.MAP.isSea(p.getX(), p.getY()));
	}

	private long courses()
	{
		return messages.stream().filter(m -> m.getNamespace().equals("chartplotter") && m.getName().equals("chart")).count();
	}

	private void ticks(int n)
	{
		for (int i = 0; i < n; i++)
		{
			tick();
		}
	}

	private void states(GameState... states)
	{
		for (GameState s : states)
		{
			GameStateChanged e = new GameStateChanged();
			e.setGameState(s);
			plugin.onGameStateChanged(e);
		}
	}

	/** Chart Plotter ignores a course until its map is loaded, which only starts after boarding. */
	@Test
	public void sendsTheCourseAgainAfterBoarding() throws Exception
	{
		sail(PlayerState.PORT_SARIM);
		tick();
		ashore(PlayerState.PORT_SARIM);
		tick();
		plan();
		ticks(10);
		assertEquals(0, courses());
		sail(PlayerState.PORT_SARIM);
		tick();
		assertEquals(1, courses());
		ticks(20);
		assertEquals("once more, and then never again", 2, courses());
		List<PluginMessage> sent = messages.stream().filter(m -> m.getName().equals("chart")).collect(Collectors.toList());
		assertEquals(sent.get(0).getData(), sent.get(1).getData());
	}

	/** Chart Plotter clears its trip in these states. */
	@Test
	public void sendsTheCourseAgainAfterLeavingTheWorld() throws Exception
	{
		sail(PlayerState.PORT_SARIM);
		tick();
		plan();
		ticks(20);
		for (GameState left : new GameState[]{GameState.HOPPING, GameState.LOGIN_SCREEN, GameState.CONNECTION_LOST})
		{
			messages.clear();
			states(left, GameState.LOADING, GameState.LOGGED_IN);
			tick();
			assertEquals(left.name(), 1, courses());
			ticks(20);
			assertEquals(left.name(), 2, courses());
		}
		// sailing into a new part of the map keeps the trip
		messages.clear();
		states(GameState.LOADING, GameState.LOGGED_IN);
		ticks(20);
		assertEquals(0, courses());
	}

	/** Chart Plotter ends its trip at the stop, also when the player sails on without charting it. */
	@Test
	public void sendsTheCourseAgainAfterSailingPastTheStop() throws Exception
	{
		only("Kharidian Sea");
		excludedTypes = java.util.Arrays.stream(ChartType.values()).filter(t -> t != ChartType.SPYGLASS).map(Enum::name).collect(Collectors.joining(","));
		sail(PlayerState.PORT_SARIM);
		tick();
		plan();
		ticks(20);
		WorldPoint stop = plugin.getRoute().next().getStop().getTarget();
		sail(stop.dx(60));
		ticks(3);
		messages.clear();
		for (int pass = 1; pass <= 2; pass++)
		{
			sail(stop);
			ticks(10);
			assertEquals("not while at the stop", pass - 1, courses());
			sail(stop.dx(40));
			ticks(20);
			assertEquals("once per time sailing past", pass, courses());
		}
		assertEquals(stop, plugin.getRoute().next().getStop().getTarget());
	}

	/** RuneLite implements the config with a proxy in another package. */
	@Test
	public void configOnlyUsesPublicTypes()
	{
		for (java.lang.reflect.Method m : TravellingSailsmanConfig.class.getMethods())
		{
			assertTrue(m.toString(), java.lang.reflect.Modifier.isPublic(m.getReturnType().getModifiers()));
		}
	}

	@Test
	public void startsWhereTheBoatIsDocked() throws Exception
	{
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 2);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, 0);
		varbits.put(VarbitID.SAILING_BOAT_2_PORT, 6);
		plan();
		assertEquals("Catherby Bay", plugin.getRoute().next().getStop().getChart().getGroup());
		tick();
		assertEquals("Board your boat at Catherby", plugin.getBoarding());
		sail(new WorldPoint(2795, 3405, 0));
		tick();
		assertEquals(null, plugin.getBoarding());
		// the boat ends up somewhere else while ashore
		ashore(new WorldPoint(3000, 3300, 0));
		tick();
		Route old = plugin.getRoute();
		set(VarbitID.SAILING_BOAT_2_PORT, 21);
		until(() ->
		{
			tick();
			return plugin.getRoute() != old;
		});
		assertEquals("Board your boat at Port Roberts", plugin.getBoarding());
		assertTrue(plugin.getRoute().next().getPath().get(0).distanceTo2D(new WorldPoint(1859, 3307, 0)) < 12);
	}

	private List<String> walks()
	{
		return messages.stream().filter(m -> m.getNamespace().equals("shortestpath")).map(m -> m.getName() + m.getData().getOrDefault("target", "")).collect(Collectors.toList());
	}

	private void shown(WorldPoint target)
	{
		plugin.onPluginMessage(new PluginMessage("shortestpath", "currentTarget", new HashMap<>(Map.of("id", "travellingsailsman", "set", true, "target", List.of(target)))));
	}

	@Test
	public void showsTheWayToTheBoat() throws Exception
	{
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 1);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, 6);
		WorldPoint gangplank = new WorldPoint(2796, 3412, 0);
		tick();
		assertTrue("no route yet", walks().isEmpty());
		plan();
		tick();
		tick();
		assertEquals("sent once", List.of("path" + gangplank), walks());

		messages.clear();
		sail(new WorldPoint(2795, 3405, 0));
		tick();
		assertEquals(List.of("getTarget"), walks());
		shown(gangplank);
		assertEquals(List.of("getTarget", "clear"), walks());

		// a path somebody else set in the meantime is left alone
		ashore(gangplank);
		tick();
		messages.clear();
		plugin.actions().stop();
		drain();
		shown(new WorldPoint(3200, 3200, 0));
		assertEquals(List.of("getTarget"), walks());
	}

	@Test
	public void showsTheWayToAChartOnLandAndBack() throws Exception
	{
		only("Kharidian Sea");
		excludedTypes = java.util.Arrays.stream(ChartType.values()).filter(t -> t != ChartType.SPYGLASS).map(Enum::name).collect(Collectors.joining(","));
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 1);
		WorldPoint gangplank = new WorldPoint(3070, 2987, 0);
		sail(new WorldPoint(3070, 2982, 0));
		tick();
		plan();
		ticks(2);
		Chart tutor = plugin.getRoute().next().getStop().getChart();
		assertEquals("Charting Tutor", tutor.getName());
		assertTrue("nowhere to walk while aboard", walks().isEmpty());

		ashore(gangplank);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, 1);
		ticks(3);
		assertEquals("sent once", List.of("path" + tutor.getLocation()), walks());

		messages.clear();
		set(tutor.getVarbit(), 1);
		ticks(3);
		assertEquals(List.of("path" + gangplank), walks());
	}

	@Test
	public void highlightsTheItemOnceInReach() throws Exception
	{
		only("Strait of Khazard");
		excludedTypes = java.util.Arrays.stream(ChartType.values()).filter(t -> t != ChartType.CURRENT_DUCK).map(Enum::name).collect(Collectors.joining(","));
		plan();
		sail(PlayerState.PORT_SARIM);
		tick();
		assertTrue("not there yet", plugin.getItems().isEmpty());
		Chart duck = plugin.getRoute().next().getStop().getChart();
		net.runelite.api.GameObject ripples = mock(net.runelite.api.GameObject.class);
		when(ripples.getId()).thenReturn(duck.getObjectId());
		when(ripples.getWorldLocation()).thenReturn(duck.getLocation());
		when(ripples.getLocalLocation()).thenReturn(local(duck.getLocation()));
		when(ripples.sizeX()).thenReturn(1);
		when(ripples.sizeY()).thenReturn(1);
		net.runelite.api.events.GameObjectSpawned spawned = new net.runelite.api.events.GameObjectSpawned();
		spawned.setGameObject(ripples);
		plugin.onGameObjectSpawned(spawned);
		int reach = duck.getType().getReach();
		sail(duck.getLocation().dx(reach + 1));
		tick();
		assertTrue("nearby, but not in reach", plugin.getItems().isEmpty());
		// the boat is still drawn out of reach, but the server has it further along
		LocalPoint ahead = local(duck.getLocation().dx(reach));
		when(boat.getTargetLocation()).thenReturn(ahead);
		tick();
		assertEquals(Set.of(ItemID.SAILING_CHARTING_CURRENT_DUCK), plugin.getItems());
		doNext();
		assertEquals(Stop.Kind.DUCK_END, plugin.getRoute().next().getStop().getKind());
		assertTrue("the duck is in the water", plugin.getItems().isEmpty());
	}

	@Test
	public void keepsTheBottleHighlightedAwayFromTheCrate() throws Exception
	{
		excludedTypes = java.util.Arrays.stream(ChartType.values()).filter(t -> t != ChartType.DRINK_CRATE).map(Enum::name).collect(Collectors.joining(","));
		sail(PlayerState.PORT_SARIM);
		plan();
		Stop crate = plugin.getRoute().next().getStop();
		sail(crate.getTarget().dx(60));
		tick();
		assertEquals(TestWorld.DATA.itemsFor(crate), plugin.getItems());
		assertTrue(!plugin.getItems().isEmpty());
	}

	@Test
	public void saysWhenTheDockIsUnknown() throws Exception
	{
		plan();
		tick();
		assertTrue(plugin.getBoarding().contains("Port Sarim"));
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 1);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, 6);
		plugin.actions().stop();
		drain();
		plan();
		WorldPoint from = plugin.getRoute().next().getPath().get(0);
		assertTrue(from + "", from.distanceTo2D(new WorldPoint(2795, 3411, 0)) < 12);
	}

	@Test
	public void replansWhenChartedOutOfOrder() throws Exception
	{
		plan();
		sail(PlayerState.PORT_SARIM);
		tick();
		Route before = plugin.getRoute();
		Chart later = before.getLegs().get(before.getLegs().size() / 2).getStop().getChart();
		set(later.getVarbit(), 1);
		tick();
		assertTrue(plugin.getRoute().getLegs().stream().noneMatch(l -> l.getStop().getChart() == later));
		Route trimmed = plugin.getRoute();
		until(() -> plugin.getRoute() != trimmed);
		assertEquals(before.charts() - 1, plugin.getRoute().charts());
		Progress one = new Progress(1, (int) before.charts());
		assertEquals(one, plugin.getProgress());
		// planning again by hand keeps the progress, stopping forgets it
		Route old = plugin.getRoute();
		plugin.actions().plan();
		until(() -> plugin.getRoute() != old);
		assertEquals(one, plugin.getProgress());
		plugin.actions().stop();
		drain();
		assertEquals(Progress.NONE, plugin.getProgress());
	}

	@Test
	public void collectsALostStationAgain() throws Exception
	{
		only("Catherby Bay");
		excludedTypes = java.util.Arrays.stream(ChartType.values()).filter(t -> t != ChartType.WEATHER).map(Enum::name).collect(Collectors.joining(","));
		Chart weather = TestWorld.DATA.getCharts().stream().filter(c -> c.getType() == ChartType.WEATHER).findFirst().get();
		only(weather.getGroup());
		plan();
		assertEquals(Stop.Kind.COLLECT, plugin.getRoute().next().getStop().getKind());
		doNext();
		assertEquals(Stop.Kind.READING, plugin.getRoute().next().getStop().getKind());
		assertTrue(profile.containsKey("station"));
		hold();
		tick();
		until(() -> plugin.getRoute().next().getStop().getKind() == Stop.Kind.COLLECT);
		assertFalse(profile.containsKey("station"));
	}

	@Test
	public void keepsTheRouteThroughARelogButNotForAnotherAccount() throws Exception
	{
		plan();
		Route route = plugin.getRoute();
		when(client.getAccountHash()).thenReturn(-1L);
		plugin.onRuneScapeProfileChanged(new RuneScapeProfileChanged("a", null));
		when(client.getAccountHash()).thenReturn(1L);
		plugin.onRuneScapeProfileChanged(new RuneScapeProfileChanged(null, "a"));
		assertSame(route, plugin.getRoute());
		when(client.getAccountHash()).thenReturn(2L);
		plugin.onRuneScapeProfileChanged(new RuneScapeProfileChanged("a", "b"));
		assertTrue(plugin.getRoute().isEmpty());
		assertNotSame(route, plugin.getRoute());
	}

	private void boats(int main, int raftPort, int skiffPort)
	{
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, main);
		varbits.put(VarbitID.SAILING_BOAT_1_OWNED, 1);
		varbits.put(VarbitID.SAILING_BOAT_1_TYPE, 0);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, raftPort);
		varbits.put(VarbitID.SAILING_BOAT_2_OWNED, 1);
		varbits.put(VarbitID.SAILING_BOAT_2_TYPE, 1);
		varbits.put(VarbitID.SAILING_BOAT_2_PORT, skiffPort);
	}

	/** Boards the boat in this slot at the dock where it lies. */
	private void board(int slot, int port)
	{
		varbits.put(VarbitID.SAILING_BOARDED_BOAT_TYPE, slot - 1);
		sail(TestWorld.DATA.getDocks().get(port).getMooring());
		set(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, slot);
		tick();
	}

	private void dockAt(int slot, int port)
	{
		ashore(TestWorld.DATA.getDocks().get(port).getGangplank());
		set(slot == 1 ? VarbitID.SAILING_BOAT_1_PORT : VarbitID.SAILING_BOAT_2_PORT, port);
		tick();
	}

	private int dockId(Dock dock)
	{
		return TestWorld.DATA.getDocks().entrySet().stream().filter(e -> e.getValue().equals(dock)).findFirst().get().getKey();
	}

	private Stop next()
	{
		return plugin.getRoute().next().getStop();
	}

	private void raftTrip() throws Exception
	{
		only("Grandroot Bay", "Kannski Tides", "Piscatoris Sea");
		boats(2, 30, 6);
		board(2, 6);
		plan();
		assertTrue(plugin.getRoute().getLegs().stream().anyMatch(l -> l.getStop().isSwitch()));
		for (int i = 0; !next().isSwitch(); i++)
		{
			assertTrue(i < 300);
			Stop s = next();
			doNext();
			until(() ->
			{
				tick();
				return !next().equals(s);
			});
		}
	}

	@Test
	public void picksUpTheRaftAndReturnsToTheSkiff() throws Exception
	{
		raftTrip();
		long total = plugin.getProgress().getTotal();
		Swap out = next().getSwap();
		assertEquals("raft", out.name());
		int dock = dockId(out.getDock());
		dockAt(2, dock);
		assertEquals("already where the raft is", null, plugin.getBoarding());
		assertTrue(next().isSwitch());
		board(1, dock);
		Set<Integer> raftCharts = Set.of(210, 261);
		for (int i = 0; i < 2; i++)
		{
			assertTrue(next() + "", raftCharts.contains(next().getChart().getId()) && !next().isSwitch());
			assertFalse(plugin.isBoatTooBig(next().getChart()));
			assertEquals("charts for the skiff are kept", total, plugin.getProgress().getTotal());
			Stop s = next();
			doNext();
			if (s.getKind() == Stop.Kind.DUCK)
			{
				doNext();
			}
		}
		if (!plugin.getRoute().isEmpty())
		{
			assertTrue(next() + "", next().isSwitch() && next().getSwap().isBack());
			dockAt(1, dock);
			assertTrue(next().isSwitch());
			board(2, dock);
			assertTrue(plugin.getRoute().getLegs().stream().noneMatch(l -> l.getStop().isSwitch()));
			assertFalse(plugin.getRoute().isEmpty());
		}
		assertEquals(total, plugin.getProgress().getTotal());
	}

	@Test
	public void recoversTheRaftWhenItCapsizes() throws Exception
	{
		raftTrip();
		long total = plugin.getProgress().getTotal();
		int dock = dockId(next().getSwap().getDock());
		dockAt(2, dock);
		board(1, dock);
		assertFalse(next().isSwitch());
		ashore(TestWorld.DATA.getDocks().get(dock).getGangplank());
		set(VarbitID.SAILING_BOAT_1_PORT, Boat.CAPSIZED);
		until(() ->
		{
			tick();
			return plugin.getRoute().getLegs().stream().anyMatch(l -> l.getStop().isSwitch() && l.getStop().getSwap().getShipwright() != null);
		});
		assertEquals(total, plugin.getProgress().getTotal());
		Swap swap = plugin.getRoute().getLegs().stream().map(Route.Leg::getStop).filter(Stop::isSwitch).findFirst().get().getSwap();
		assertTrue(swap.step(), swap.step().contains("recover your capsized raft"));
	}
}
