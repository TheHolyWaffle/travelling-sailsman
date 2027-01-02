package com.travellingsailsman;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.inject.Binder;
import com.google.inject.Guice;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.BufferUnderflowException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.GroundObject;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Player;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldEntityConfig;
import net.runelite.api.WorldType;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

/** Plays through routes with a fake client; the test thread is the client thread, and does the planning as well. */
public class PluginTest
{
	private final Queue<Runnable> clientThread = new ArrayDeque<>();
	private final Queue<Runnable> background = new ArrayDeque<>();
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
	private final ClientToolbar toolbar = mock(ClientToolbar.class);
	private TravellingSailsmanPlugin plugin;
	private boolean seenJump;
	private boolean showCourse;
	private boolean courseMinimap;
	/** Where the boat is. */
	private double x;
	private double y;
	private final GameMap map = mock(GameMap.class);
	private boolean mapRead = true;
	private boolean draining;
	/** What has to wait for the next frame. */
	private final Queue<Runnable> nextFrame = new ArrayDeque<>();
	// fields, because the Swing thread reads them and mocks cannot be changed while in use
	private volatile String excludedRegions = "";
	private volatile String excludedTypes = "";

	@Before
	@SuppressWarnings("unchecked")
	public void start()
	{
		ClientThread thread = mock(ClientThread.class);
		doAnswer(i ->
		{
			if (!draining)
			{
				return clientThread.add(i.getArgument(0));
			}
			i.<Runnable>getArgument(0).run();
			return null;
		}).when(thread).invoke(any(Runnable.class));
		doAnswer(i -> clientThread.add(i.getArgument(0))).when(thread).invokeLater(any(Runnable.class));
		doAnswer(i -> clientThread.add(untilDone(i.getArgument(0)))).when(thread).invokeLater(any(BooleanSupplier.class));
		when(map.read(anyLong())).thenAnswer(i -> mapRead);
		when(map.water()).thenReturn(TestWorld.WATER);
		when(map.objects()).thenReturn(TestWorld.OBJECTS);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getAccountHash()).thenReturn(1L);
		when(client.getWorldType()).thenReturn(EnumSet.noneOf(WorldType.class));
		when(client.getRealSkillLevel(any())).thenReturn(99);
		when(client.getIntStack()).thenReturn(new int[]{2});
		when(client.getVarbitValue(anyInt())).thenAnswer(i -> varbits.getOrDefault(i.<Integer>getArgument(0), 0));
		when(client.getLocalPlayer()).thenReturn(me);
		when(client.getTopLevelWorldView()).thenReturn(top);
		when(client.getWorldView(anyInt())).thenReturn(top);
		when(client.getItemContainer(InventoryID.INV)).thenReturn(items);
		when(items.getItems()).thenAnswer(i -> inventory.stream().map(id -> new Item(id, 1)).toArray(Item[]::new));
		when(items.contains(anyInt())).thenAnswer(i -> inventory.contains(i.<Integer>getArgument(0)));
		when(top.isTopLevel()).thenReturn(true);
		when(deck.getId()).thenReturn(7);
		when(boat.getWorldView()).thenReturn(deck);
		IndexedObjectSet<WorldEntity> boats = TestCamera.set(List.of(boat));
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
		when(config.searchSteps()).thenReturn(TestWorld.STEPS);
		// takes a while for a whole route, so only for the tests that are about it
		when(config.showCourse()).thenAnswer(i -> showCourse);
		when(config.courseMinimap()).thenAnswer(i -> courseMinimap);
		// put off until the test does it
		ExecutorService later = mock(ExecutorService.class);
		doAnswer(i -> background.add(i.getArgument(0))).when(later).execute(any());
		plugin = new TravellingSailsmanPlugin()
		{
			@Override
			ExecutorService worker()
			{
				return later;
			}

			@Override
			GameMap gameMap()
			{
				return map;
			}

			@Override
			SeaMap seaMap(Water water, ChartData data)
			{
				return TestWorld.MAP;
			}

			@Override
			GameTables.Source tables()
			{
				return TestWorld.source(TestWorld.TABLES);
			}
		};
		Guice.createInjector(b ->
		{
			b.bind(Client.class).toInstance(client);
			b.bind(ClientThread.class).toInstance(thread);
			b.bind(ClientToolbar.class).toInstance(toolbar);
			b.bind(ConfigManager.class).toInstance(configs);
			b.bind(EventBus.class).toInstance(bus);
			b.bind(ItemManager.class).toInstance(itemManager);
			b.bind(OverlayManager.class).toInstance(mock(OverlayManager.class));
			b.bind(TravellingSailsmanConfig.class).toInstance(config);
			List.of(RouteMapOverlay.class, ChartSceneOverlay.class, DialogOverlay.class, DangerOverlay.class, CourseOverlay.class, MinimapOverlay.class,
				ItemOverlay.class, NextStopOverlay.class).forEach(o -> bindMock(b, o));
		}).injectMembers(plugin);
		for (Hazard h : Hazard.values())
		{
			varbits.put(h.getVarbit(), 1);
		}
		plugin.startUp();
		tick();
	}

	private static <T> void bindMock(Binder binder, Class<T> type)
	{
		binder.bind(type).toInstance(mock(type));
	}

	@After
	public void stop()
	{
		plugin.shutDown();
		drain();
	}

	private void only(String... seas)
	{
		excludedRegions = String.join(",", TestWorld.allBut(seas));
	}

	private static Chart first(ChartType type)
	{
		return TestWorld.DATA.getCharts().stream().filter(c -> c.getType() == type).findFirst().get();
	}

	private void onlyType(ChartType type)
	{
		excludedTypes = Arrays.stream(ChartType.values()).filter(t -> t != type).map(Enum::name).collect(Collectors.joining(","));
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
		sail(to.getX() + 0.5, to.getY() + 0.5);
	}

	private void sail(double x, double y)
	{
		this.x = x;
		this.y = y;
		when(me.getWorldView()).thenReturn(deck);
		LocalPoint at = new LocalPoint((int) (x * 128), (int) (y * 128), -1);
		when(boat.getLocalLocation()).thenReturn(at);
		when(boat.getTargetLocation()).thenReturn(at);
		when(boat.transformToMainWorld(any())).thenReturn(at);
		varbits.put(VarbitID.SAILING_BOARDED_BOAT, 1);
	}

	private void sailTo(WorldPoint to)
	{
		sail(to);
		tick();
	}

	private void goAshore(WorldPoint at)
	{
		ashore(at);
		tick();
	}

	private static Dock dock(int id)
	{
		return TestWorld.DATA.getDocks().get(id);
	}

	private void set(int varbit, int value)
	{
		varbits.put(varbit, value);
		VarbitChanged e = new VarbitChanged();
		e.setVarbitId(varbit);
		e.setValue(value);
		plugin.onVarbitChanged(e);
	}

	private void releaseDuck()
	{
		ChatMessage m = new ChatMessage();
		m.setType(ChatMessageType.GAMEMESSAGE);
		m.setMessage("You release your current duck into the water.");
		plugin.onChatMessage(m);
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

	private Runnable untilDone(BooleanSupplier task)
	{
		return () ->
		{
			if (!task.getAsBoolean())
			{
				nextFrame.add(untilDone(task));
			}
		};
	}

	private void drain()
	{
		draining = true;
		for (Runnable r = clientThread.poll(); r != null; r = clientThread.poll())
		{
			r.run();
		}
		draining = false;
	}

	/** The panel uses the same mocks, and those can't be changed at the same time. */
	private void awaitPanel()
	{
		try
		{
			SwingUtilities.invokeAndWait(() -> { });
		}
		catch (InterruptedException | InvocationTargetException e)
		{
			throw new IllegalStateException(e);
		}
	}

	/** A tick takes 600 ms in the game, so what it starts in the background is usually done before the next one. */
	private void tick()
	{
		tickOnly();
		finish();
	}

	/** A tick during which nothing in the background gets done. */
	private void tickOnly()
	{
		clientThread.addAll(nextFrame);
		nextFrame.clear();
		drain();
		plugin.onGameTick(new GameTick());
		drain();
	}

	/** Does all work in the background, and what follows from it. */
	private void finish()
	{
		drain();
		for (Runnable r = background.poll(); r != null; r = background.poll())
		{
			r.run();
			drain();
		}
		awaitPanel();
	}

	/** Gives the plugin a few ticks to get there. */
	private void until(BooleanSupplier done)
	{
		for (int i = 0; !done.getAsBoolean(); i++)
		{
			assertTrue("never happened", i < 10);
			tick();
		}
	}

	private void plan()
	{
		plugin.actions().plan();
		finish();
		assertFalse(plugin.getRoute().isEmpty());
	}

	/** Plans a route from the boat, which lies at Port Sarim. */
	private void planAboard()
	{
		sailTo(PlayerState.PORT_SARIM);
		plan();
	}

	private void stopRoute()
	{
		plugin.actions().stop();
		drain();
	}

	private Stop next()
	{
		return plugin.getRoute().nextStop();
	}

	private WorldPoint routeStart()
	{
		return plugin.getRoute().next().getPath().get(0);
	}

	/** Does what the next stop asks for. */
	private void doNext()
	{
		Stop s = next();
		sailTo(s.getTarget());
		if (s.getChart().onFoot() && s.getKind() != Stop.Kind.READING)
		{
			goAshore(s.getChart().getLocation());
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
				releaseDuck();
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
	public void followsARouteToTheEnd()
	{
		showCourse = true;
		only("Bay of Sarim", "Strait of Khazard", "Bonus weather");
		plan();
		long cautious = plugin.getRoute().charts();
		// boarding once shows what the boat can handle
		sailTo(PlayerState.PORT_SARIM);
		goAshore(PlayerState.PORT_SARIM);
		stopRoute();
		messages.clear();
		plan();
		long charts = plugin.getRoute().charts();
		assertEquals(TestWorld.DATA.getCharts().stream().filter(c -> Set.of("Bay of Sarim", "Strait of Khazard", "Bonus weather").contains(c.getGroup())).count(), charts);
		assertTrue("unknown gear should leave out hazards", cautious < charts);
		assertTrue("no way to walk was asked for", messages.isEmpty());
		Set<Stop.Kind> seen = new HashSet<>();
		int steps = 0;
		while (!plugin.getRoute().isEmpty())
		{
			assertTrue("the route should get shorter", steps++ < 4 * charts);
			Stop s = next();
			seen.add(s.getKind());
			doNext();
			// waits for the new plan when the last stop led away from the route
			until(() -> plugin.getRoute().isEmpty() || !next().equals(s));
		}
		assertEquals(EnumSet.of(Stop.Kind.CHART, Stop.Kind.DUCK, Stop.Kind.DUCK_END, Stop.Kind.COLLECT, Stop.Kind.READING, Stop.Kind.RETURN), seen);
		assertTrue(seenJump);
		assertTrue(plugin.getProgress().isFinished());
		assertEquals(charts, plugin.getProgress().getTotal());
		System.out.println("followed " + steps + " stops: " + seen);
		// there may have been charts on land, but no path to walk is left
		assertTrue(messages.isEmpty() || messages.get(messages.size() - 1).getName().equals("getTarget"));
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

	private Course line()
	{
		return plugin.getRoute().next().getCourse();
	}

	/** Sails along the line for a number of ticks, each time 2 tiles on. */
	private void follow(int ticks)
	{
		for (int i = 0; i < ticks; i++)
		{
			double[] at = line().point(line().along(x, y) + 2);
			sail(at[0], at[1]);
			tick();
		}
	}

	private static void assertSameEnd(Course a, Course b)
	{
		for (int d = 0; d < 30; d++)
		{
			assertArrayEquals(a.point(a.length() - d), b.point(b.length() - d), 0.001);
		}
	}

	/** The point of it all: a line that stays where it is for as long as the boat follows it. */
	@Test
	public void keepsTheSameLineWhileTheBoatFollowsIt()
	{
		showCourse = true;
		only("Kharidian Sea");
		planAboard();
		Course line = line();
		assertTrue(line.length() > 100);
		for (int i = 0; i < 10; i++)
		{
			follow(3);
			assertEquals("gets shorter, with a bit left behind the boat", line.length() - 6 * i, line().length(), 7);
			assertSameEnd(line, line());
		}
		// a bit beside it is fine
		sail(x + 2, y + 1);
		tick();
		assertSameEnd(line, line());
		// the whole way, and the world map draws the same
		for (Route.Leg leg : plugin.getRoute().getLegs())
		{
			assertEquals(leg.getCourse().points(), leg.line());
		}
	}

	@Test
	public void showsTheOldLineUntilThereIsANewOne()
	{
		showCourse = true;
		only("Kharidian Sea");
		planAboard();
		follow(20);
		Course line = line();
		double away = x + 7;
		sail(away, y - 7);
		tickOnly();
		tickOnly();
		assertSameEnd(line, line());
		assertTrue(line().off(x, y) > 4);
		tick();
		assertTrue("starts at the boat", line().off(x, y) < 1);
		// the same goes for planning again
		plugin.actions().plan();
		drain();
		assertNotNull(line());
		finish();
		assertNotNull(line());
	}

	@Test
	public void hasALineAgainAfterLeavingTheWorld()
	{
		showCourse = true;
		planAboard();
		for (GameState left : new GameState[]{GameState.HOPPING, GameState.LOGIN_SCREEN, GameState.CONNECTION_LOST})
		{
			states(left, GameState.LOADING, GameState.LOGGED_IN);
			tick();
			tick();
			assertNotNull(left.name(), line());
			assertTrue(line().off(x, y) < 1);
		}
	}

	/** Faster boats need wider turns. Boosts don't last, so a single fast tick isn't one. */
	@Test
	public void drawsTheLineForTheSpeedOfTheBoat()
	{
		showCourse = true;
		only("Kharidian Sea");
		varbits.put(VarbitID.SAILING_SIDEPANEL_BOAT_BASESPEED, 2 * 128);
		planAboard();
		follow(5);
		Course line = line();
		double[] at = line.point(line.along(x, y) + 4);
		sail(at[0], at[1]);
		tick();
		assertSameEnd(line, line());
		assertEquals(2, plugin.getSpeed(), 0);
	}

	@Test
	public void canStopDuringATick()
	{
		plan();
		// asked halfway a tick, while RuneLite stops plugins on another thread
		when(config.hintArrow()).thenAnswer(i ->
		{
			plugin.shutDown();
			return true;
		});
		plugin.onGameTick(new GameTick());
		finish();
		assertTrue(plugin.getRoute().isEmpty());
		plugin.onGameTick(new GameTick());
		finish();
		assertTrue(plugin.getRoute().isEmpty());
	}

	/** Starts the plugin, but it can't read the map yet. */
	private void restartWithoutMap()
	{
		stop();
		mapRead = false;
		plugin.startUp();
		tick();
	}

	@Test
	public void knowsWhatHappenedToTheStationWhileReading()
	{
		onlyType(ChartType.WEATHER);
		Chart weather = first(ChartType.WEATHER);
		only(weather.getGroup());
		restartWithoutMap();
		sailTo(weather.getLocation());
		hold(ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY);
		sailTo(PlayerState.PORT_SARIM);
		mapRead = true;
		tick();
		plan();
		assertEquals(Stop.Kind.READING, next().getKind());
		assertEquals(weather.getId() + "", profile.get("station"));

		restartWithoutMap();
		hold();
		mapRead = true;
		tick();
		assertFalse(profile.containsKey("station"));
		plan();
		assertEquals(Stop.Kind.COLLECT, next().getKind());
	}

	@Test
	public void knowsThatTheStationWasSwappedWhileReading()
	{
		Chart returned = first(ChartType.WEATHER);
		Chart collected = TestWorld.DATA.getCharts().stream().filter(c -> c.getType() == ChartType.WEATHER && c.getLocation().distanceTo2D(returned.getLocation()) > 300).findFirst().get();
		sailTo(returned.getLocation());
		hold(ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY);
		assertEquals(returned.getId() + "", profile.get("station"));

		restartWithoutMap();
		hold();
		sailTo(collected.getLocation());
		hold(ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY);
		mapRead = true;
		tick();
		assertEquals(collected.getId() + "", profile.get("station"));
	}

	@Test
	public void knowsThatADuckWasReleasedWhileReading()
	{
		only("Strait of Khazard");
		onlyType(ChartType.CURRENT_DUCK);
		plan();
		Chart duck = next().getChart();
		restartWithoutMap();
		sailTo(duck.getLocation());
		releaseDuck();
		sailTo(PlayerState.PORT_SARIM);
		// everything has been read just when the boat gets to another area
		when(client.getGameState()).thenReturn(GameState.LOADING);
		mapRead = true;
		tick();
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		tick();
		plan();
		assertEquals(Stop.Kind.DUCK_END, next().getKind());
		assertEquals(duck, next().getChart());
	}

	@Test
	public void saysWhenTheMapIsNotThereYet()
	{
		restartWithoutMap();
		plugin.actions().plan();
		finish();
		assertTrue(plugin.getMessage(), plugin.getMessage().startsWith("Reading"));
		assertTrue(plugin.getRoute().isEmpty());
		mapRead = true;
		tick();
		plan();
	}

	@Test
	public void saysWhenTheMapCannotBeRead()
	{
		stop();
		when(map.read(anyLong())).thenThrow(new BufferUnderflowException());
		plugin.startUp();
		tick();
		plugin.actions().plan();
		finish();
		assertTrue(plugin.getMessage(), plugin.getMessage().startsWith("Can't read"));
	}

	/** RuneLite implements the config with a proxy in another package. */
	@Test
	public void configOnlyUsesPublicTypes()
	{
		for (Method m : TravellingSailsmanConfig.class.getMethods())
		{
			assertTrue(m.toString(), Modifier.isPublic(m.getReturnType().getModifiers()));
		}
	}

	@Test
	public void startsWhereTheBoatIsDocked()
	{
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 2);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, 0);
		varbits.put(VarbitID.SAILING_BOAT_2_PORT, 6);
		plan();
		assertEquals("Catherby Bay", next().getChart().getGroup());
		tick();
		assertEquals("Board your boat at Catherby", plugin.getBoarding());
		sailTo(new WorldPoint(2795, 3405, 0));
		assertEquals(null, plugin.getBoarding());
		// the boat ends up somewhere else while ashore
		goAshore(new WorldPoint(3000, 3300, 0));
		Route old = plugin.getRoute();
		set(VarbitID.SAILING_BOAT_2_PORT, 21);
		until(() -> plugin.getRoute() != old);
		assertEquals("Board your boat at Port Roberts", plugin.getBoarding());
		assertTrue(routeStart().distanceTo2D(new WorldPoint(1859, 3307, 0)) < 12);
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
	public void showsTheWayToTheBoat()
	{
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 1);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, 6);
		WorldPoint gangplank = new WorldPoint(2796, 3412, 0);
		tick();
		assertTrue("no route yet", walks().isEmpty());
		plan();
		ticks(2);
		assertEquals("sent once", List.of("path" + gangplank), walks());

		messages.clear();
		sailTo(new WorldPoint(2795, 3405, 0));
		assertEquals(List.of("getTarget"), walks());
		shown(gangplank);
		assertEquals(List.of("getTarget", "clear"), walks());

		// a path somebody else set in the meantime is left alone
		goAshore(gangplank);
		messages.clear();
		stopRoute();
		shown(new WorldPoint(3200, 3200, 0));
		assertEquals(List.of("getTarget"), walks());
	}

	@Test
	public void showsTheWayToAChartOnLandAndBack()
	{
		only("Kharidian Sea");
		onlyType(ChartType.SPYGLASS);
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 1);
		WorldPoint gangplank = new WorldPoint(3070, 2987, 0);
		sailTo(new WorldPoint(3070, 2982, 0));
		plan();
		ticks(2);
		Chart tutor = next().getChart();
		assertEquals("Charting Tutor", tutor.getName());
		assertTrue("nowhere to walk while aboard", walks().isEmpty());
		assertNull("not loaded", plugin.gangplank());
		GroundObject plank = gangplank(dock(1));
		assertSame("the chart is on land", plank, plugin.gangplank());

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
	public void highlightsTheItemOnceInReach()
	{
		only("Strait of Khazard");
		onlyType(ChartType.CURRENT_DUCK);
		plan();
		sailTo(PlayerState.PORT_SARIM);
		assertTrue("not there yet", plugin.getItems().isEmpty());
		Chart duck = next().getChart();
		GameObject ripples = mock(GameObject.class);
		when(ripples.getId()).thenReturn(duck.getObjectId());
		when(ripples.getWorldLocation()).thenReturn(duck.getLocation());
		when(ripples.getLocalLocation()).thenReturn(local(duck.getLocation()));
		when(ripples.sizeX()).thenReturn(1);
		when(ripples.sizeY()).thenReturn(1);
		GameObjectSpawned spawned = new GameObjectSpawned();
		spawned.setGameObject(ripples);
		plugin.onGameObjectSpawned(spawned);
		int reach = duck.getType().getReach();
		sailTo(duck.getLocation().dx(reach + 1));
		assertTrue("nearby, but not in reach", plugin.getItems().isEmpty());
		// the boat is still drawn out of reach, but the server has it further along
		LocalPoint ahead = local(duck.getLocation().dx(reach));
		when(boat.getTargetLocation()).thenReturn(ahead);
		tick();
		assertEquals(Set.of(ItemID.SAILING_CHARTING_CURRENT_DUCK), plugin.getItems());
		doNext();
		assertEquals(Stop.Kind.DUCK_END, next().getKind());
		assertTrue("the duck is in the water", plugin.getItems().isEmpty());
	}

	@Test
	public void keepsTheBottleHighlightedAwayFromTheCrate()
	{
		onlyType(ChartType.DRINK_CRATE);
		sail(PlayerState.PORT_SARIM);
		plan();
		Stop crate = next();
		sailTo(crate.getTarget().dx(60));
		assertEquals(TestWorld.DATA.itemsFor(crate), plugin.getItems());
		assertTrue(!plugin.getItems().isEmpty());
	}

	@Test
	public void saysWhenTheDockIsUnknown()
	{
		plan();
		tick();
		assertTrue(plugin.getBoarding().contains("Port Sarim"));
		varbits.put(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, 1);
		varbits.put(VarbitID.SAILING_BOAT_1_PORT, 6);
		stopRoute();
		plan();
		WorldPoint from = routeStart();
		assertTrue(from + "", from.distanceTo2D(new WorldPoint(2795, 3411, 0)) < 12);
	}

	@Test
	public void replansWhenChartedOutOfOrder()
	{
		plan();
		sailTo(PlayerState.PORT_SARIM);
		Route before = plugin.getRoute();
		Chart later = before.getLegs().get(before.getLegs().size() / 2).getStop().getChart();
		set(later.getVarbit(), 1);
		tickOnly();
		assertTrue(plugin.getRoute().stops().noneMatch(s -> s.getChart() == later));
		Route trimmed = plugin.getRoute();
		finish();
		assertNotSame(trimmed, plugin.getRoute());
		assertEquals(before.charts() - 1, plugin.getRoute().charts());
		Progress one = new Progress(1, (int) before.charts());
		assertEquals(one, plugin.getProgress());
		// planning again by hand keeps the progress, stopping forgets it
		Route old = plugin.getRoute();
		plan();
		assertNotSame(old, plugin.getRoute());
		assertEquals(one, plugin.getProgress());
		stopRoute();
		assertEquals(Progress.NONE, plugin.getProgress());
	}

	/** What the plan button says from pressing it until the route is there. */
	private List<String> button() throws Exception
	{
		ArgumentCaptor<NavigationButton> added = ArgumentCaptor.forClass(NavigationButton.class);
		verify(toolbar).addNavigation(added.capture());
		List<String> texts = new ArrayList<>();
		SwingUtilities.invokeAndWait(() ->
		{
			JButton plan = TestWorld.components(added.getValue().getPanel()).filter(c -> c instanceof JButton).map(c -> (JButton) c).filter(b -> b.getText().equals("Plan route") || b.getText().equals("Re-plan")).findFirst().get();
			plan.addPropertyChangeListener("text", e -> texts.add((String) e.getNewValue()));
		});
		plan();
		return texts;
	}

	@Test
	public void showsHowFarALongPlanIs() throws Exception
	{
		plugin.percentAfter = 0;
		List<String> texts = button();
		assertEquals("Planning...", texts.get(0));
		assertEquals("Re-plan", texts.get(texts.size() - 1));
		List<String> between = texts.subList(1, texts.size() - 1);
		assertTrue(texts + "", between.size() > 5 && between.stream().allMatch(t -> t.matches("Planning \\d+%")));
		assertEquals("Planning 99%", between.get(between.size() - 1));
	}

	@Test
	public void showsNoPercentageForAShortPlan() throws Exception
	{
		// however slow the computer is
		plugin.percentAfter = Long.MAX_VALUE;
		assertEquals(List.of("Planning...", "Re-plan"), button());
	}

	@Test
	public void collectsALostStationAgain()
	{
		only("Catherby Bay");
		onlyType(ChartType.WEATHER);
		Chart weather = first(ChartType.WEATHER);
		only(weather.getGroup());
		plan();
		assertEquals(Stop.Kind.COLLECT, next().getKind());
		doNext();
		assertEquals(Stop.Kind.READING, next().getKind());
		assertTrue(profile.containsKey("station"));
		hold();
		tick();
		until(() -> next().getKind() == Stop.Kind.COLLECT);
		assertFalse(profile.containsKey("station"));
	}

	@Test
	public void keepsTheRouteThroughARelogButNotForAnotherAccount()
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
		sail(dock(port).getMooring());
		set(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED, slot);
		tick();
	}

	private void dockAt(int slot, int port)
	{
		ashore(dock(port).getGangplank());
		set(slot == 1 ? VarbitID.SAILING_BOAT_1_PORT : VarbitID.SAILING_BOAT_2_PORT, port);
		tick();
	}

	/** Loads the area around this dock, with its gangplank one level up like on a real pier. */
	private GroundObject gangplank(Dock dock)
	{
		int x = dock.getGangplank().getX();
		int y = dock.getGangplank().getY();
		when(top.getSizeX()).thenReturn(x + 1);
		when(top.getSizeY()).thenReturn(y + 1);
		GroundObject floor = mock(GroundObject.class);
		GroundObject gangplank = mock(GroundObject.class);
		when(gangplank.getId()).thenReturn(dock.getObject());
		Tile[][][] tiles = new Tile[4][x + 1][y + 1];
		for (int plane = 0; plane < 2; plane++)
		{
			Tile tile = mock(Tile.class);
			when(tile.getGameObjects()).thenReturn(new GameObject[5]);
			when(tile.getGroundObject()).thenReturn(plane == 0 ? floor : gangplank);
			tiles[plane][x][y] = tile;
		}
		Scene scene = mock(Scene.class);
		when(scene.getTiles()).thenReturn(tiles);
		when(top.getScene()).thenReturn(scene);
		return gangplank;
	}

	private int dockId(Dock dock)
	{
		return TestWorld.DATA.getDocks().entrySet().stream().filter(e -> e.getValue().equals(dock)).findFirst().get().getKey();
	}

	private void raftTrip()
	{
		only("Grandroot Bay", "Kannski Tides", "Piscatoris Sea");
		boats(2, 30, 6);
		board(2, 6);
		plan();
		assertTrue(plugin.getRoute().stops().anyMatch(Stop::isSwitch));
		for (int i = 0; !next().isSwitch(); i++)
		{
			assertTrue(i < 300);
			Stop s = next();
			doNext();
			until(() -> !next().equals(s));
		}
	}

	@Test
	public void picksUpTheRaftAndReturnsToTheSkiff()
	{
		raftTrip();
		long total = plugin.getProgress().getTotal();
		Swap out = next().getSwap();
		assertEquals("raft", out.name());
		int dock = dockId(out.getDock());
		GroundObject gangplank = gangplank(out.getDock());
		assertSame("to get to the raft", gangplank, plugin.gangplank());
		dockAt(2, dock);
		assertNull("already ashore", plugin.gangplank());
		assertEquals("already where the raft is", null, plugin.getBoarding());
		assertTrue(next().isSwitch());
		board(1, dock);
		Set<Integer> raftCharts = Set.of(210, 261);
		for (int i = 0; i < 2; i++)
		{
			assertTrue(next() + "", raftCharts.contains(next().getChart().getId()) && !next().isSwitch());
			assertNull("charted from the boat", plugin.gangplank());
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
			assertTrue(plugin.getRoute().stops().noneMatch(Stop::isSwitch));
			assertFalse(plugin.getRoute().isEmpty());
		}
		assertEquals(total, plugin.getProgress().getTotal());
	}

	@Test
	public void recoversTheRaftWhenItCapsizes()
	{
		raftTrip();
		long total = plugin.getProgress().getTotal();
		int dock = dockId(next().getSwap().getDock());
		dockAt(2, dock);
		board(1, dock);
		assertFalse(next().isSwitch());
		ashore(dock(dock).getGangplank());
		set(VarbitID.SAILING_BOAT_1_PORT, Boat.CAPSIZED);
		until(() -> plugin.getRoute().stops().anyMatch(s -> s.isSwitch() && s.getSwap().getShipwright() != null));
		assertEquals(total, plugin.getProgress().getTotal());
		Swap swap = plugin.getRoute().stops().filter(Stop::isSwitch).findFirst().get().getSwap();
		assertTrue(swap.step(), swap.step().contains("recover your capsized raft"));
	}

	@Test
	public void startsAtAShipwrightWhenTheBoatIsGone()
	{
		boats(2, 1, Boat.LOST);
		ashore(new WorldPoint(2809, 3440, 0));
		plan();
		tick();
		assertEquals("Your skiff is lost at sea. Recover it from the shipwright at Catherby", plugin.getBoarding());
		WorldPoint from = routeStart();
		assertTrue(from + "", from.distanceTo2D(dock(6).getMooring()) < 12);
		assertEquals(List.of("path" + Shipwright.CATHERBY.getLocation()), walks());

		// walking off doesn't change where the route starts
		goAshore(new WorldPoint(3050, 3200, 0));
		assertTrue(plugin.getBoarding(), plugin.getBoarding().endsWith("at Catherby"));
		set(VarbitID.SAILING_BOAT_2_PORT, Boat.CAPSIZED);
		tick();
		assertEquals("Your skiff has capsized. Recover it from the shipwright at Port Sarim", plugin.getBoarding());
		messages.clear();
		set(VarbitID.SAILING_BOAT_2_PORT, Boat.BOTTLED);
		tick();
		assertEquals("Your skiff is in a bottle. Release it at Port Sarim", plugin.getBoarding());
		assertEquals("path" + dock(0).getGangplank(), walks().get(walks().size() - 1));

		// recovered somewhere else
		Route old = plugin.getRoute();
		set(VarbitID.SAILING_BOAT_2_PORT, 21);
		until(() -> plugin.getRoute() != old);
		assertEquals("Board your boat at Port Roberts", plugin.getBoarding());
		assertTrue(routeStart().distanceTo2D(dock(21).getMooring()) < 12);
	}

	@Test
	public void onlySendsToShipwrightsThePlayerCanUse()
	{
		when(client.getRealSkillLevel(any())).thenReturn(9);
		boats(2, 1, Boat.LOST);
		ashore(new WorldPoint(2809, 3440, 0));
		set(VarbitID.SAILING_BOAT_2_PORT, Boat.LOST);
		tick();
		plan();
		tick();
		assertEquals("Your skiff is lost at sea. Recover it from the shipwright at Port Sarim", plugin.getBoarding());
	}

	@Test
	public void goesAroundWhatTheBoatCanNoLongerHandle()
	{
		showCourse = true;
		only("Soul Bay");
		when(config.avoidCreatures()).thenReturn(false);
		sailTo(new WorldPoint(2634, 2882, 0));
		plan();
		tick();
		assertTrue(fetid() > 50);
		set(Hazard.FETID.getVarbit(), 0);
		ticks(2);
		assertEquals(0, fetid());
	}

	/** How many tiles of the line are in fetid water. */
	private long fetid()
	{
		return IntStream.range(0, (int) line().length()).mapToObj(d -> line().point(d))
			.filter(p -> !TestWorld.isSafe(new WorldPoint((int) p[0], (int) p[1], 0), 4, Hazard.FETID.bit())).count();
	}

	@Test
	public void keepsTheShipwrightWhenCreaturesNoLongerMatter()
	{
		boats(2, 1, Boat.LOST);
		ashore(new WorldPoint(2809, 3440, 0));
		plan();
		tick();
		ashore(new WorldPoint(3050, 3200, 0));
		when(config.avoidCreatures()).thenReturn(false);
		tick();
		assertTrue(plugin.getBoarding(), plugin.getBoarding().endsWith("at Catherby"));
	}

	/** Planning cancels what hasn't started yet, which then never says it is done. */
	@Test
	public void keepsDrawingTheLineAfterPlanningAgain()
	{
		showCourse = true;
		WorldPoint at = new WorldPoint(2634, 2882, 0);
		only("Soul Bay");
		sailTo(at);
		plan();
		sail(at.dx(-20).dy(20));
		tickOnly();
		plan();
		WorldPoint away = at.dx(-30).dy(-30);
		sailTo(away);
		tick();
		WorldPoint from = routeStart();
		assertTrue(from + "", from.distanceTo2D(away) < 6);
		assertTrue("the line starts at the boat", line().off(x, y) < 2);
	}

	@Test
	public void forgetsTheLineWhenItIsTurnedOff()
	{
		showCourse = true;
		only("Kharidian Sea");
		planAboard();
		assertNotNull(line());
		showCourse = false;
		tick();
		assertTrue(plugin.getRoute().getLegs().stream().allMatch(l -> l.getCourse() == null));
		courseMinimap = true;
		tick();
		assertNotNull("only on the minimap", line());
		courseMinimap = false;
		tick();
		assertTrue(plugin.getRoute().getLegs().stream().allMatch(l -> l.getCourse() == null));
		showCourse = true;
		tick();
		assertNotNull(line());
	}

	/** Not only the line to the next stop is for the boat as it was. */
	@Test
	public void drawsEveryLineAgainWhenTheBoatChanges()
	{
		showCourse = true;
		only("Bay of Sarim");
		planAboard();
		List<Course> before = courses();
		assertTrue(before.size() > 1);
		varbits.put(VarbitID.SAILING_SIDEPANEL_BOAT_BASESPEED, 4 * 128);
		ticks(2);
		assertTrue(Collections.disjoint(before, courses()));
	}

	private List<Course> courses()
	{
		return plugin.getRoute().getLegs().stream().map(Route.Leg::getCourse).filter(Objects::nonNull).collect(Collectors.toList());
	}

	/** Otherwise it goes wrong again every tick. */
	@Test
	public void givesUpOnALineThatCannotBeDrawn()
	{
		only("Kharidian Sea");
		planAboard();
		// far too big to calculate with
		WorldEntityConfig config = mock(WorldEntityConfig.class);
		when(config.getBoundsWidth()).thenReturn(30_000 * 128);
		when(config.getBoundsHeight()).thenReturn(30_000 * 128);
		when(boat.getConfig()).thenReturn(config);
		tick();
		showCourse = true;
		tickOnly();
		assertEquals(1, background.size());
		finish();
		tickOnly();
		assertEquals(0, background.size());
		assertFalse(plugin.getRoute().isEmpty());
		assertNull(plugin.getMessage());
		when(boat.getConfig()).thenReturn(null);
		tick();
		plan();
		assertNotNull(line());
	}

	@Test
	public void knowsTheSizeOfTheBoatAshore()
	{
		when(config.boat()).thenReturn(TravellingSailsmanConfig.Boat.SKIFF);
		ConfigChanged e = new ConfigChanged();
		e.setGroup(TravellingSailsmanConfig.GROUP);
		e.setKey("boat");
		plugin.onConfigChanged(e);
		tick();
		assertEquals(Hull.of(BoatSize.SKIFF), plugin.getHull());
	}

	@Test
	public void knowsWhichCreaturesCanHurtTheBoat()
	{
		int hammerhead = NpcID.SAILING_HAMMERHEAD_SHARK;
		int kraken = NpcID.SAILING_VAMPYRE_KRAKEN;
		assertEquals(8, TestWorld.DATA.getCreatures().size());
		boats(2, 1, 1);
		varbits.put(VarbitID.SAILING_BOAT_2_KEEL, 4);
		assertTrue("adamant", plugin.canHurt(hammerhead));
		varbits.put(VarbitID.SAILING_BOAT_2_KEEL, 5);
		assertFalse("rune", plugin.canHurt(hammerhead));
		assertTrue(plugin.canHurt(kraken));
		boats(1, 1, 1);
		assertTrue("a raft has no keel", plugin.canHurt(hammerhead));
		assertFalse("not aggressive", plugin.canHurt(NpcID.SAILING_BULL_SHARK));
		assertFalse("defeated", plugin.canHurt(NpcID.SAILING_HAMMERHEAD_SHARK_DEAD));
	}
}
