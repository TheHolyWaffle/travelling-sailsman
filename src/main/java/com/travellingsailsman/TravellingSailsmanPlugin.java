package com.travellingsailsman;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.ListMultimap;
import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameObjectDespawned;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.events.NpcSpawned;
import net.runelite.api.events.StatChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ImageUtil;

/**
 * Plans a route past the sea charts you pick and guides you along it.
 *
 * <p>Threads: game state is only touched on the client thread, planning happens on one worker thread, and both talk to
 * the overlays and the panel through immutable {@link Route} and {@link Overview} objects.
 */
@Slf4j
@PluginDescriptor(
	name = "Travelling Sailsman",
	description = "Sea charting route planner: the most efficient route past the sea charts you choose",
	tags = {"sailing", "sea", "charting", "chart", "route", "planner", "map", "boat"}
)
public class TravellingSailsmanPlugin extends Plugin
{
	/** Further from the line than this many tiles, the boat gets a new one. */
	private static final double OFF_LINE = 4;
	/** How long to read the game's map each frame, in nanoseconds. */
	private static final long READING = 5_000_000;
	private static final String SHORTEST_PATH = "shortestpath";
	private static final String GEAR_KEY = "gear";
	private static final String STATION_KEY = "station";
	/** Up to how many tiles away the reach of a chart is logged. */
	private static final int LOGGED = 25;
	private static final double DEFAULT_SPEED = 2.5;
	/** What the game says when charting works or doesn't. */
	private static final Set<ChatMessageType> REACH_MESSAGES = Set.of(ChatMessageType.GAMEMESSAGE, ChatMessageType.SPAM, ChatMessageType.ENGINE,
		ChatMessageType.MESBOX, ChatMessageType.DIALOG);
	private static final int BOAT_SLOTS = 5;
	/** Every boat slot has the same variables, this far apart. */
	private static final int SLOT_SIZE = VarbitID.SAILING_BOAT_2_OWNED - VarbitID.SAILING_BOAT_1_OWNED;
	/** Ending up this far from where the boat was expected calls for a new plan. */
	private static final int LOST = 300;

	@Inject private Client client;
	@Inject private ClientThread clientThread;
	@Inject private ClientToolbar toolbar;
	@Inject private ConfigManager configManager;
	@Inject private EventBus eventBus;
	@Inject private ItemManager itemManager;
	@Inject private OverlayManager overlayManager;
	@Inject private TravellingSailsmanConfig config;
	@Inject private RouteMapOverlay mapOverlay;
	@Inject private ChartSceneOverlay sceneOverlay;
	@Inject private NextStopOverlay nextStopOverlay;
	@Inject private DangerOverlay dangerOverlay;
	@Inject private CourseOverlay courseOverlay;
	@Inject private MinimapOverlay minimapOverlay;
	@Inject private ItemOverlay itemOverlay;
	@Inject private DialogOverlay dialogOverlay;

	@Getter private volatile Route route = Route.EMPTY;
	/** What to do to get aboard, or null when that isn't the next step. */
	@Getter private volatile String boarding;
	@Getter private volatile Progress progress = Progress.NONE;
	/** When the plan was completed, in {@link System#nanoTime()}. */
	@Getter private volatile long finishedAt;
	@Getter private volatile double speed = DEFAULT_SPEED;
	private volatile Guide guide = Guide.UNKNOWN;
	/** Items to click for the next stop. */
	@Getter private volatile Set<Integer> items = Set.of();
	/** What is loaded of the charts. */
	@Getter private final Map<Chart, GameObject> objects = new ConcurrentHashMap<>();
	@Getter private final Map<Chart, NPC> npcs = new ConcurrentHashMap<>();

	private final ListMultimap<Integer, Chart> byObject = ArrayListMultimap.create();
	private final ListMultimap<Integer, Chart> byNpc = ArrayListMultimap.create();
	private final AtomicInteger generation = new AtomicInteger();
	private ExecutorService worker;
	/** These are null until the game's files have been read. */
	private volatile RoutePlanner planner;
	private volatile Pilot pilot;
	private TravellingSailsmanPanel panel;
	/** How long planning has to take before the panel shows how far it is, in nanoseconds. Only different in tests. */
	long percentAfter = TimeUnit.SECONDS.toNanos(5);
	private NavigationButton button;

	// client thread only
	private ChartData data = ChartData.NONE;
	/** Everything a chart, a shipwright or a drink can ask for. */
	private final Set<Quest> quests = EnumSet.noneOf(Quest.class);
	private PlayerState player;
	private boolean dirty;
	private boolean planning;
	/** The {@link #generation} for which the next leg is being drawn again, or -1. */
	private int relaying = -1;
	private final Set<Integer> goals = new HashSet<>();
	@Getter private String message;
	private String account;
	/** Where the boat is moored while the player is ashore, null when aboard or unknown. */
	private Dock dock;
	/** How to get the boat back, null when it isn't gone. */
	private Recovery recovery;
	private WorldPoint boat;
	/** Where the route expects the boat to be. */
	private WorldPoint expected;
	private WorldPoint drawnFrom;
	@Getter private boolean aboard;
	/** While the route has the player on another boat: the slot of their main one and of that one. Otherwise 0. */
	private int home;
	private int away;
	private Chart station;
	private Stop.Stage stationStage = Stop.Stage.NONE;
	private Chart duck;
	/** Where a duck was released or a station collected before we knew the charts, or null. */
	private WorldPoint duckAt;
	private WorldPoint stationAt;
	/** The {@link #generation} for which a new line is being looked for, or -1. */
	private int laying = -1;
	/** What the line was drawn for, and the same for when the boat isn't boosted. */
	private Pilot.Sailing laidFor;
	private Pilot.Sailing laidForUsual;
	/** Where the boat was a tick ago, null when unknown. */
	private Pilot.Pose pose;
	/** How many ticks in a row the boat has been going faster than it normally can. */
	private int boosted;
	/** In tiles per tick. */
	private double cruising = DEFAULT_SPEED;
	@Getter private Hull hull = Hull.of((BoatSize) null);
	/** The boat that has this hull. */
	private BoatSize hullOf;
	/** The gangplank or chart Shortest Path was last sent to. */
	private WorldPoint walkingTo;
	private WorldPoint walkedTo;
	private boolean arrow;

	@Provides
	TravellingSailsmanConfig config(ConfigManager manager)
	{
		return manager.getConfig(TravellingSailsmanConfig.class);
	}

	@Override
	protected void startUp()
	{
		worker = worker();
		panel = new TravellingSailsmanPanel(actions(), id -> itemManager.getImage(id));
		BufferedImage icon = ImageUtil.loadImageResource(TravellingSailsmanPlugin.class, "icon.png");
		button = NavigationButton.builder().tooltip("Travelling Sailsman").icon(icon).priority(8).panel(panel).build();
		toolbar.addNavigation(button);
		overlays().forEach(overlayManager::add);
		clientThread.invokeLater(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				account = account();
			}
			message = "Reading the game's map...";
			publish();
		});
		// after that message, because this can replace it right away
		readGame(worker);
	}

	private List<Overlay> overlays()
	{
		return List.of(mapOverlay, sceneOverlay, nextStopOverlay, dangerOverlay, courseOverlay, minimapOverlay, itemOverlay, dialogOverlay);
	}

	/** Where the planning is done; tests do it themselves, so they don't have to wait. */
	ExecutorService worker()
	{
		return Executors.newSingleThreadExecutor(new ThreadFactoryBuilder().setNameFormat("travelling-sailsman").setDaemon(true).build());
	}

	/** Reads where the sea is and what the game knows about charts, a bit at a time so the game stays smooth. */
	private void readGame(ExecutorService worker)
	{
		GameMap[] map = new GameMap[1];
		clientThread.invokeLater(() ->
		{
			if (worker.isShutdown())
			{
				return true;
			}
			if (client.getGameState().getState() < GameState.LOGIN_SCREEN.getState())
			{
				return false;
			}
			GameTables tables;
			try
			{
				if (map[0] == null)
				{
					map[0] = gameMap();
				}
				if (!map[0].read(READING))
				{
					return false;
				}
				tables = new GameTables(tables());
			}
			catch (RuntimeException e)
			{
				unreadable(worker, e);
				return true;
			}
			worker.execute(() ->
			{
				try
				{
					Water water = map[0].water();
					ChartData read = new ChartData(tables, map[0].objects(), water);
					SeaMap sea = seaMap(water, read);
					Pilot pilot = new Pilot(water, sea, read);
					RoutePlanner planner = new RoutePlanner(sea, read);
					clientThread.invokeLater(() ->
					{
						if (worker.isShutdown())
						{
							return true;
						}
						GameState state = client.getGameState();
						if (state != GameState.LOGGED_IN && state.getState() >= GameState.LOGGING_IN.getState())
						{
							// between two areas or worlds there is nothing to look at yet
							return false;
						}
						start(read, pilot, planner);
						return true;
					});
				}
				catch (RuntimeException e)
				{
					unreadable(worker, e);
				}
			});
			return true;
		});
	}

	private void unreadable(ExecutorService worker, RuntimeException e)
	{
		log.warn("Can't read the game's files", e);
		clientThread.invoke(() ->
		{
			if (!worker.isShutdown())
			{
				message = "Can't read the game's map, so this plugin needs an update";
				publish();
			}
		});
	}

	/** Everything has been read. */
	private void start(ChartData read, Pilot pilot, RoutePlanner planner)
	{
		data = read;
		this.pilot = pilot;
		this.planner = planner;
		for (Chart c : data.getCharts())
		{
			(c.getObjectId() > 0 ? byObject : byNpc).put(Math.max(c.getObjectId(), c.getNpcId()), c);
		}
		Arrays.stream(ChartType.values()).map(ChartType::getQuest).forEach(quests::add);
		data.getDocks().values().stream().map(Dock::getQuest).filter(Objects::nonNull).forEach(quests::add);
		message = null;
		dirty = true;
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			restoreStation();
			// either may have changed in the meantime
			ItemContainer inventory = client.getItemContainer(InventoryID.INV);
			if (inventory != null)
			{
				checkStation(inventory, stationAt == null ? here() : stationAt);
				stationAt = null;
			}
			if (duckAt != null)
			{
				duck = nearest(ChartType.CURRENT_DUCK, duckAt);
				duckAt = null;
			}
			scan();
		}
		TravellingSailsmanPanel target = panel;
		SwingUtilities.invokeLater(() -> target.show(read));
		publish();
	}

	SeaMap seaMap(Water water, ChartData data)
	{
		return new SeaMap(water, data);
	}

	GameMap gameMap()
	{
		return new GameMap(client.getIndexConfig(), client.getIndex(GameMap.MAPS), ChartData.objects());
	}

	GameTables.Source tables()
	{
		return new GameTables.Source()
		{
			@Override
			public List<Integer> rows(int table)
			{
				return client.getDBTableRows(table);
			}

			@Override
			public Object[] values(int row, int column)
			{
				return client.getDBTableField(row, column, 0);
			}
		};
	}

	@Override
	protected void shutDown()
	{
		// stops what the worker is doing
		generation.incrementAndGet();
		ExecutorService worker = this.worker;
		toolbar.removeNavigation(button);
		overlays().forEach(overlayManager::remove);
		// a game tick may be using all of this right now, or ask for more work until then
		clientThread.invoke(() ->
		{
			worker.shutdown();
			generation.incrementAndGet();
			guide = Guide.UNKNOWN;
			items = Set.of();
			route = Route.EMPTY;
			planner = null;
			pilot = null;
			objects.clear();
			npcs.clear();
			courseOverlay.release();
			data = ChartData.NONE;
			byObject.clear();
			byNpc.clear();
			release();
			forget();
			account = null;
			boarding = null;
			aboard = false;
			message = null;
			progress = Progress.NONE;
		});
	}

	/** Drops everything that is known about this account. */
	private void forget()
	{
		planning = false;
		player = null;
		dock = null;
		recovery = null;
		boat = null;
		pose = null;
		laidFor = null;
		expected = null;
		home = 0;
		away = 0;
		station = null;
		stationStage = Stop.Stage.NONE;
		duck = null;
		duckAt = null;
		stationAt = null;
		goals.clear();
	}

	// ---- what the player asks for ----

	PanelActions actions()
	{
		return new Actions();
	}

	private final class Actions implements PanelActions
	{
		@Override
		public void plan()
		{
			clientThread.invoke(() ->
			{
				// asking for a plan also shows the way to the boat again
				walkingTo = null;
				TravellingSailsmanPlugin.this.plan(false);
			});
		}

		@Override
		public void stop()
		{
			clientThread.invoke(() ->
			{
				generation.incrementAndGet();
				planning = false;
				message = null;
				goals.clear();
				setRoute(Route.EMPTY);
				publish();
			});
		}

		@Override
		public Selection selection()
		{
			return new Selection(csv(config.excludedRegions()), skipped());
		}

		@Override
		public void select(Selection selection)
		{
			save(TravellingSailsmanConfig.SKIPPED, selection.getSkipped().stream().map(String::valueOf).collect(Collectors.toSet()));
			save(TravellingSailsmanConfig.EXCLUDED_REGIONS, selection.getExcludedRegions());
		}

		@Override
		public void setTypes(Set<ChartType> excluded)
		{
			save(TravellingSailsmanConfig.EXCLUDED_TYPES, excluded.stream().map(Enum::name).collect(Collectors.toSet()));
		}

		@Override
		public Set<ChartType> excludedTypes()
		{
			return EnumSet.complementOf(types());
		}

		private void save(String key, Collection<String> values)
		{
			configManager.setConfiguration(TravellingSailsmanConfig.GROUP, key, String.join(",", new TreeSet<>(values)));
		}
	}

	private static Set<String> csv(String value)
	{
		return value == null || value.isEmpty() ? new HashSet<>() : new HashSet<>(Arrays.asList(value.split(",")));
	}

	private Set<Integer> skipped()
	{
		return csv(config.skipped()).stream().map(Integer::valueOf).collect(Collectors.toSet());
	}

	private EnumSet<ChartType> types()
	{
		EnumSet<ChartType> types = EnumSet.allOf(ChartType.class);
		Set<String> excluded = csv(config.excludedTypes());
		types.removeIf(t -> excluded.contains(t.name()));
		return types;
	}

	private Filter filter()
	{
		return Filter.builder()
			.excludedRegions(csv(config.excludedRegions()))
			.types(types())
			.skipped(skipped())
			.boost(config.boost())
			.drinks(config.teleportDrinks())
			.harmfulDrinks(config.harmfulDrinks())
			.build();
	}

	// ---- planning ----

	/** @param warm improve the current route instead of making a new one */
	private void plan(boolean warm)
	{
		RoutePlanner planner = this.planner;
		if (planner == null)
		{
			// the message already says why
			return;
		}
		refreshPlayer();
		if (player == null)
		{
			message = "Log in first";
			publish();
			return;
		}
		Filter filter = filter();
		PlayerState p = player;
		Set<Stop> wanted = (warm ? route.chartList() : data.getCharts().stream()).filter(c -> filter.check(c, p) == null)
			.flatMap(c -> Stop.of(c, stage(c), p).stream()).collect(Collectors.toCollection(LinkedHashSet::new));
		List<Stop> current = route.stops().filter(wanted::contains).collect(Collectors.toList());
		// keep the current order, unless a step went missing, e.g. after losing a station
		List<Stop> stops = warm && current.size() == wanted.size() ? current : new ArrayList<>(wanted);
		if (stops.isEmpty())
		{
			message = "No charts match your filters";
			goals.clear();
			setRoute(Route.EMPTY);
			publish();
			return;
		}
		message = null;
		planning = true;
		if (!aboard)
		{
			dock = docked();
			// the player may be closer to another shipwright by now
			recovery = recovery(null);
			Dock from = recovery != null ? recovery.getDock() : dock;
			if (from != null)
			{
				boat = from.getMooring();
			}
		}
		int id = generation.incrementAndGet();
		WorldPoint start = start();
		DrinkPolicy drinks = config.teleportDrinks();
		boolean carry = config.carryStations();
		int steps = config.searchSteps();
		long asked = System.nanoTime();
		TravellingSailsmanPanel target = panel;
		SwingUtilities.invokeLater(() -> target.planning(0));
		submit(() ->
		{
			List<Stop> order = planner.order(start, stops, p, drinks, carry, warm, steps, () -> id != generation.get(), percent ->
			{
				if (id == generation.get() && System.nanoTime() - asked >= percentAfter)
				{
					SwingUtilities.invokeLater(() -> target.planning(percent));
				}
			});
			Route planned = planner.build(start, order, p);
			onClientThread(id, () ->
			{
				planning = false;
				drawnFrom = start;
				expected = start;
				if (!warm)
				{
					// planning again halfway keeps the progress so far
					goals.retainAll(player.getCompleted());
					stops.forEach(s -> goals.add(s.getChart().getId()));
				}
				Route.Leg old = route.next();
				// keep showing the line until there is a new one
				setRoute(old == null || !old.getStop().equals(planned.nextStop()) ? planned : planned.withNext(planned.next().withCourse(old.getCourse())));
				laidFor = null;
				layCourse();
				// something may have been charted while planning
				dirty = true;
				publish();
			});
		}, id, () ->
		{
			planning = false;
			message = "Planning failed, please try again";
			publish();
		});
		publish();
	}

	/** @param failed what to do on the client thread when that went wrong */
	private void submit(Runnable task, int id, Runnable failed)
	{
		worker.execute(() ->
		{
			try
			{
				if (id == generation.get())
				{
					task.run();
				}
			}
			catch (RuntimeException e)
			{
				log.warn("Route planning failed", e);
				onClientThread(id, failed);
			}
		});
	}

	/** Unless the plan this belongs to was stopped or replaced by a newer one. */
	private void onClientThread(int id, Runnable task)
	{
		clientThread.invoke(() ->
		{
			if (id == generation.get())
			{
				task.run();
			}
		});
	}

	private Stop.Stage stage(Chart c)
	{
		return c == station ? stationStage : c == duck ? Stop.Stage.DUCK_RELEASED : Stop.Stage.NONE;
	}

	private WorldPoint start()
	{
		return boat == null ? PlayerState.PORT_SARIM : boat;
	}

	/** Drops finished stops from the route. */
	private void advance()
	{
		if (route.isEmpty() || planning || player == null)
		{
			return;
		}
		Set<Integer> skipped = skipped();
		List<Route.Leg> left = new ArrayList<>();
		boolean changed = false;
		boolean inOrder = true;
		boolean broken = false;
		// whether the stops we are at belong to a trip with another boat that isn't over
		boolean trip = player.getAway() != null;
		for (Route.Leg leg : route.getLegs())
		{
			Stop s = leg.getStop();
			if (s.isSwitch())
			{
				boolean boarded = s.isOutward() && player.getAway() != null && player.getAway().getSlot() == s.getSwap().getBoat().getSlot();
				boolean needed = s.isOutward() ? !boarded && hasCharts(s, skipped) : trip;
				trip = s.isOutward() && (needed || boarded);
				if (needed)
				{
					left.add(leg);
				}
				else
				{
					changed = true;
					inOrder &= left.isEmpty();
				}
				continue;
			}
			boolean done = player.getCompleted().contains(s.getChart().getId());
			boolean drop = done || skipped.contains(s.getChart().getId());
			List<Stop> steps = drop ? Collections.emptyList() : Stop.of(s.getChart(), stage(s.getChart()), player);
			if (steps.contains(s))
			{
				left.add(leg);
				continue;
			}
			changed = true;
			inOrder &= left.isEmpty();
			if (done && s.isJump() && left.isEmpty())
			{
				boat = s.getEnd();
				expected = boat;
			}
			if (!drop && s.getKind() == Stop.Kind.DUCK && steps.size() == 1)
			{
				// it was only known for the way to where the duck was released
				left.add(new Route.Leg(steps.get(0), leg.getPath(), leg.getTiles(), leg.getCourse()));
			}
			// a step that isn't finished but no longer fits, such as a changed drink destination
			broken |= !drop && s.getKind() != Stop.Kind.DUCK && s.getKind() != Stop.Kind.COLLECT && s.getKind() != Stop.Kind.READING;
		}
		Route rest = new Route(left);
		// a lost station has to be collected again
		Set<Stop> have = rest.stops().collect(Collectors.toSet());
		broken |= rest.chartList().anyMatch(c -> !have.containsAll(Stop.of(c, stage(c), player)));
		broken |= !hasBoats(rest);
		if (!changed && !broken)
		{
			return;
		}
		if (left.isEmpty())
		{
			message = "Route finished!";
			finishedAt = System.nanoTime();
		}
		setRoute(rest);
		if (broken || !inOrder && config.autoReplan())
		{
			plan(true);
			return;
		}
		if (!inOrder)
		{
			relay(planner -> planner.build(start(), rest.stops().collect(Collectors.toList()), player));
		}
		drawnFrom = null;
	}

	/** Whether there is still something to chart on the trip that starts with this change of boats. */
	private boolean hasCharts(Stop change, Set<Integer> skipped)
	{
		return route.stops().dropWhile(s -> s != change).skip(1).takeWhile(s -> !s.isSwitch())
			.anyMatch(s -> !player.getCompleted().contains(s.getChart().getId()) && !skipped.contains(s.getChart().getId()));
	}

	/** Whether the player gets every boat the route needs: not when they left one too early, or when one was moved or lost. */
	private boolean hasBoats(Route route)
	{
		boolean trip = player.getAway() != null;
		for (Route.Leg leg : route.getLegs())
		{
			Stop s = leg.getStop();
			if (s.isSwitch())
			{
				Boat boat = s.getSwap().getBoat();
				trip = s.isOutward();
				if (trip && player.getSpares().stream().noneMatch(b -> b.getSlot() == boat.getSlot() && b.getPort() == boat.getPort()))
				{
					return false;
				}
			}
			else if (!trip && player.isTooBig(s.getChart()))
			{
				return false;
			}
		}
		return true;
	}

	/** Redraws the course from where the boat is now. */
	private void relay(Function<RoutePlanner, Route> work)
	{
		RoutePlanner planner = this.planner;
		if (relaying == generation.get() || planning || planner == null)
		{
			return;
		}
		int id = generation.get();
		relaying = id;
		Route before = route;
		submit(() ->
		{
			Route drawn = work.apply(planner);
			onClientThread(id, () ->
			{
				relaying = -1;
				if (before == route)
				{
					setRoute(drawn);
					layCourse();
				}
				else
				{
					drawnFrom = null;
				}
			});
		}, id, () -> relaying = -1);
	}

	private void setRoute(Route next)
	{
		route = next;
		progress = player == null ? Progress.NONE : Progress.of(goals, player.getCompleted(), next);
		if (next.isEmpty())
		{
			release();
		}
	}

	// ---- guidance ----

	private void pointArrow()
	{
		if (route.isEmpty())
		{
			return;
		}
		if (config.hintArrow())
		{
			Stop next = route.nextStop();
			WorldPoint target = next.getTarget();
			WorldPoint spot = !mooredFor(next) ? boardingSpot() : next.isSwitch() ? next.getSwap().getSpot() : target;
			client.setHintArrow(spot == null ? target : spot);
			arrow = true;
		}
		else if (arrow)
		{
			client.clearHintArrow();
			arrow = false;
		}
	}

	/** Keeps a line that the boat can sail ahead of it. It stays the same for as long as the boat follows it. */
	private void layCourse()
	{
		Pilot pilot = this.pilot;
		boolean shown = config.showCourse() || config.courseMinimap();
		if (!shown && route.getLegs().stream().anyMatch(l -> l.getCourse() != null))
		{
			// nothing keeps them up to date, and the world map would still show them
			setRoute(route.withoutCourses());
		}
		if (pilot == null || player == null || planning || relaying == generation.get() || laying == generation.get() || route.isEmpty() || !shown)
		{
			return;
		}
		WorldPoint start = start();
		// ashore it starts where the boat is docked, so that the map shows the same line
		Pilot.Pose from = pose != null ? pose : Pilot.Pose.at(start);
		Course now = route.next().getCourse();
		Pilot.Sailing how = new Pilot.Sailing(hull, cruising, player.unsafeNow());
		// boosts are over by the next stop, but after any other change none of the old lines are right
		Pilot.Sailing usual = new Pilot.Sailing(hull, speed, player.unsafeNow());
		boolean anew = now == null || !how.equals(laidFor) || pose != null && now.off(from.getX(), from.getY()) > OFF_LINE;
		if (!anew && !Pilot.isShort(route))
		{
			return;
		}
		int id = generation.get();
		laying = id;
		Route before = usual.equals(laidForUsual) ? route : route.withoutCourses();
		submit(() ->
		{
			List<Route.Leg> drawn = pilot.chart(before, anew ? from : null, how, () -> id != generation.get()).getLegs();
			onClientThread(id, () ->
			{
				laying = -1;
				if (!drawn.get(0).getStop().equals(route.nextStop()))
				{
					// done with that one in the meantime
					return;
				}
				laidFor = how;
				laidForUsual = usual;
				List<Route.Leg> legs = new ArrayList<>(route.getLegs());
				for (int i = 0; i < legs.size() && i < drawn.size() && legs.get(i).getStop().equals(drawn.get(i).getStop()); i++)
				{
					legs.set(i, anew || legs.get(i).getCourse() == null ? legs.get(i).withCourse(drawn.get(i).getCourse()) : legs.get(i));
				}
				setRoute(new Route(legs));
			});
		}, id, () ->
		{
			// it would go wrong again every tick, so this stays busy until there is a new plan
			setRoute(route.withoutCourses());
			publish();
		});
	}

	/** Looks at how the boat moves. */
	private void observe()
	{
		WorldEntity e = boatEntity();
		Pilot.Pose before = pose;
		pose = e == null ? null : pose(e.getTargetLocation(), e.getTargetOrientation());
		BoatSize size = player == null ? null : player.boatNow();
		if (pose == null)
		{
			if (size != hullOf)
			{
				hull = Hull.of(size);
				hullOf = size;
			}
			return;
		}
		double moved = before == null ? 0 : Math.hypot(pose.getX() - before.getX(), pose.getY() - before.getY());
		// a gust or a trim makes it go faster for a while, and then it needs wider turns; any faster is a teleport
		boosted = moved > speed + 0.4 && moved < 2 * speed + 2 ? boosted + 1 : 0;
		cruising = boosted > 1 ? Math.round(moved * 2) / 2.0 : speed;
		hull = e.getConfig() != null && e.getConfig().getBoundsWidth() > 0 ? Hull.of(e.getConfig()) : Hull.of(size);
		hullOf = size;
	}

	private Pilot.Pose pose(LocalPoint at, int orientation)
	{
		WorldView top = client.getTopLevelWorldView();
		return new Pilot.Pose(top.getBaseX() + at.getX() / (double) Perspective.LOCAL_TILE_SIZE, top.getBaseY() + at.getY() / (double) Perspective.LOCAL_TILE_SIZE,
			Hull.heading(orientation));
	}

	/** Where the player sees their boat, which is a bit behind where the game has it. Null while ashore. */
	Pilot.Pose boatAsDrawn()
	{
		WorldEntity e = boatEntity();
		return e == null ? null : pose(e.getLocalLocation(), e.getOrientation());
	}

	/** Where to walk now: to a chart on land once docked for it, otherwise to the boat. Null when there is nowhere to walk. */
	private WorldPoint destination()
	{
		if (!config.shortestPath() || aboard || route.isEmpty())
		{
			return null;
		}
		Stop next = route.nextStop();
		if (mooredFor(next))
		{
			return next.isSwitch() ? next.getSwap().getSpot() : next.getChart().getLocation();
		}
		return boardingSpot();
	}

	/** Where to get on the boat, or to get it back first. Null when unknown. */
	private WorldPoint boardingSpot()
	{
		return recovery != null ? recovery.getSpot() : dock == null ? null : dock.getGangplank();
	}

	/** Whether the boat already lies where the walk to this stop starts. */
	private boolean mooredFor(Stop stop)
	{
		if (stop.isSwitch())
		{
			return stop.getSwap().getDock().equals(dock);
		}
		return stop.isOnFoot() && recovery == null && boat != null && boat.distanceTo2D(stop.getTarget()) < 30;
	}

	/** Shows the way there, once per destination so a path the player removes stays away. */
	private void walk()
	{
		if (planning)
		{
			return;
		}
		WorldPoint to = destination();
		if (Objects.equals(to, walkingTo))
		{
			return;
		}
		if (to == null)
		{
			stopWalking();
			return;
		}
		walkingTo = to;
		Map<String, Object> path = new HashMap<>();
		path.put("target", to);
		eventBus.post(new PluginMessage(SHORTEST_PATH, "path", path));
	}

	/** Asks what is shown first: the path may have been replaced by the player or another plugin. */
	private void stopWalking()
	{
		if (walkingTo != null)
		{
			walkedTo = walkingTo;
			walkingTo = null;
			Map<String, Object> question = new HashMap<>();
			question.put("id", TravellingSailsmanConfig.GROUP);
			eventBus.post(new PluginMessage(SHORTEST_PATH, "getTarget", question));
		}
	}

	@Subscribe
	public void onPluginMessage(PluginMessage e)
	{
		if (!SHORTEST_PATH.equals(e.getNamespace()) || !"currentTarget".equals(e.getName()) || e.getData() == null
			|| !TravellingSailsmanConfig.GROUP.equals(e.getData().get("id")))
		{
			return;
		}
		if (walkingTo == null && walkedTo != null && List.of(walkedTo).equals(e.getData().get("target")))
		{
			eventBus.post(new PluginMessage(SHORTEST_PATH, "clear", new HashMap<>()));
		}
		walkedTo = null;
	}

	private void release()
	{
		stopWalking();
		if (arrow)
		{
			client.clearHintArrow();
			arrow = false;
		}
	}

	boolean isBoatTooBig(Chart chart)
	{
		PlayerState p = player;
		BoatSize size = p == null ? null : p.boatNow();
		return size != null && size.compareTo(chart.getMaxBoat()) > 0;
	}

	// ---- game state ----

	private void refreshPlayer()
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		dirty = false;
		recordGear();
		trackBoats();
		int main = home != 0 ? home : lastBoarded();
		int gear = savedGear(main);
		boolean known = gear >= 0;
		int unsafe = unsafe(gear);
		TravellingSailsmanConfig.Gear[] manual = {config.ice(), config.crystal(), config.fetid(), config.kelp(), config.storm()};
		boolean allManual = true;
		for (Hazard h : Hazard.values())
		{
			TravellingSailsmanConfig.Gear g = manual[h.ordinal()];
			allManual &= g != TravellingSailsmanConfig.Gear.AUTO;
			unsafe = g == TravellingSailsmanConfig.Gear.YES ? unsafe & ~h.bit() : g == TravellingSailsmanConfig.Gear.NO ? unsafe | h.bit() : unsafe;
		}
		BoatSize size = config.boat() != TravellingSailsmanConfig.Boat.AUTO ? BoatSize.valueOf(config.boat().name()) : known ? BoatSize.of(gear >> Hazard.COUNT) : null;
		Set<Quest> finished = quests.stream().filter(q -> q.getState(client) == QuestState.FINISHED).collect(Collectors.toSet());
		List<Boat> spares = spares(main, size);
		Set<Integer> completed = data.getCharts().stream().filter(c -> client.getVarbitValue(c.getVarbit()) != 0).map(Chart::getId).collect(Collectors.toSet());
		PlayerState before = player;
		player = PlayerState.builder()
			.level(client.getRealSkillLevel(Skill.SAILING))
			.finished(finished)
			.conchAccess(Quest.TROUBLED_TORTUGANS.getState(client) != QuestState.NOT_STARTED)
			.completed(completed)
			.unsafe(unsafe | creatures(main))
			.boat(size)
			.gearKnown(known || allManual)
			.spares(spares)
			.away(swapped() ? spares.stream().filter(b -> b.getSlot() == away).findFirst().orElse(null) : null)
			.slot(main)
			.dock(main == 0 ? null : data.getDocks().get(slot(VarbitID.SAILING_BOAT_1_PORT, main)))
			.build();
		if (before != null && before.unsafeNow() != player.unsafeNow())
		{
			// the line may now lead through danger, or go around it for nothing
			drawnFrom = null;
		}
		if (duck != null && completed.contains(duck.getId()))
		{
			duck = null;
		}
		logBoats();
		int base = client.getVarbitValue(VarbitID.SAILING_SIDEPANEL_BOAT_BASESPEED);
		speed = base >= 64 ? base / 128.0 : speed;
	}

	private String loggedBoats;

	/** Records which boats the player has and where, to check against the game. */
	private void logBoats()
	{
		if (!log.isDebugEnabled())
		{
			return;
		}
		StringBuilder s = new StringBuilder();
		for (int i = 1; i <= BOAT_SLOTS; i++)
		{
			if (slot(VarbitID.SAILING_BOAT_1_OWNED, i) != 0)
			{
				s.append(" [").append(i).append(": type ").append(slot(VarbitID.SAILING_BOAT_1_TYPE, i))
					.append(" port ").append(slot(VarbitID.SAILING_BOAT_1_PORT, i)).append("]");
			}
		}
		String boats = s.toString();
		if (!boats.equals(loggedBoats))
		{
			loggedBoats = boats;
			log.debug("Boats: last {}, main {}, away {}{}", lastBoarded(), home, away, boats);
		}
	}

	/** Null when nothing was remembered for this character. */
	private String recall(String key)
	{
		return configManager.getRSProfileConfiguration(TravellingSailsmanConfig.GROUP, key);
	}

	/** @param value null to forget it */
	private void remember(String key, Object value)
	{
		if (value == null)
		{
			configManager.unsetRSProfileConfiguration(TravellingSailsmanConfig.GROUP, key);
		}
		else
		{
			configManager.setRSProfileConfiguration(TravellingSailsmanConfig.GROUP, key, value);
		}
	}

	/** Remembers the gear of the boat the player is on: missing gear in the low bits and the boat type above them. */
	private void recordGear()
	{
		String old = recall(GEAR_KEY);
		if (old != null)
		{
			// from before gear was kept for every boat
			if (savedGear(lastBoarded()) < 0)
			{
				remember(GEAR_KEY + lastBoarded(), old);
			}
			remember(GEAR_KEY, null);
		}
		if (client.getVarbitValue(VarbitID.SAILING_BOARDED_BOAT) == 0)
		{
			return;
		}
		int gear = client.getVarbitValue(VarbitID.SAILING_BOARDED_BOAT_TYPE) << Hazard.COUNT;
		for (Hazard h : Hazard.values())
		{
			if (client.getVarbitValue(h.getVarbit()) <= 0)
			{
				gear |= h.bit();
			}
		}
		remember(GEAR_KEY + lastBoarded(), gear);
	}

	/** What was remembered about the boat in this slot, or -1 if it was never seen. */
	private int savedGear(int slot)
	{
		String saved = recall(GEAR_KEY + slot);
		return saved == null ? -1 : Integer.parseInt(saved);
	}

	private static int unsafe(int gear)
	{
		return gear < 0 ? Hazard.ALL : gear & Hazard.ALL;
	}

	/** Slot of the boat the player used last, counted from 1; 0 when there is none. */
	private int lastBoarded()
	{
		int last = client.getVarbitValue(VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED);
		return last > BOAT_SLOTS ? 0 : last;
	}

	/** @param variable the one of the first slot */
	private int slot(int variable, int slot)
	{
		return client.getVarbitValue(variable + (slot - 1) * SLOT_SIZE);
	}

	/** Notices that the player changed boats, as the route asked or on their own. */
	private void trackBoats()
	{
		int last = lastBoarded();
		if (last == away || last == home)
		{
			return;
		}
		Optional<Swap> trip = route.stops().filter(Stop::isOutward).map(Stop::getSwap).filter(s -> s.getBoat().getSlot() == last).findFirst();
		home = trip.map(Swap::getFrom).orElse(0);
		away = trip.isPresent() ? last : 0;
	}

	/** The player is out with another boat, and it still floats. */
	private boolean swapped()
	{
		return away != 0 && lastBoarded() == away && (client.getVarbitValue(VarbitID.SAILING_BOARDED_BOAT) != 0
			|| data.getDocks().containsKey(slot(VarbitID.SAILING_BOAT_1_PORT, away)));
	}

	/** The player's other boats that are smaller than this one. */
	private List<Boat> spares(int main, BoatSize size)
	{
		if (main == 0 || size == null)
		{
			return List.of();
		}
		List<Boat> spares = new ArrayList<>();
		for (int i = 1; i <= BOAT_SLOTS; i++)
		{
			Boat other = boatIn(i);
			if (i != main && slot(VarbitID.SAILING_BOAT_1_OWNED, i) != 0 && other.getSize() != null && other.getSize().compareTo(size) < 0)
			{
				spares.add(other);
			}
		}
		return spares;
	}

	/** The boat in this slot, as the game has it now. */
	private Boat boatIn(int slot)
	{
		return new Boat(slot, BoatSize.of(slot(VarbitID.SAILING_BOAT_1_TYPE, slot)), slot(VarbitID.SAILING_BOAT_1_PORT, slot), unsafe(savedGear(slot)) | creatures(slot));
	}

	/** The creatures that can hurt the boat in this slot, going by its keel. */
	private int creatures(int slot)
	{
		return config.avoidCreatures() ? Hazard.creatures(keel(slot)) : 0;
	}

	/** The keel of the boat in this slot: 0 for none, 1 for bronze up to 7 for dragon. */
	private int keel(int slot)
	{
		// a raft has none, and the game counts the others from 0
		return slot == 0 || slot(VarbitID.SAILING_BOAT_1_TYPE, slot) == BoatSize.RAFT.ordinal() ? 0 : 1 + slot(VarbitID.SAILING_BOAT_1_KEEL, slot);
	}

	/** Whether routes stay out of the water there, for the boat the player sails. */
	boolean isAvoided(int x, int y)
	{
		RoutePlanner planner = this.planner;
		return planner != null && player != null && planner.isDangerous(x, y, player.unsafeNow());
	}

	/** Whether this is a sea creature that attacks the boat the player sails, and gets through its keel. */
	boolean canHurt(int npc)
	{
		Integer harmless = data.getCreatures().get(npc);
		return harmless != null && harmless > keel(lastBoarded());
	}

	private WorldPoint locateBoat()
	{
		WorldEntity e = boatEntity();
		return e == null ? null : WorldPoint.fromLocal(client, e.getLocalLocation());
	}

	/** Where the game has the player in the main world, also while standing on a boat. Null when unknown. */
	LocalPoint playerPosition()
	{
		Player me = client.getLocalPlayer();
		LocalPoint at = me == null ? null : me.getLocalLocation();
		if (at == null || me.getWorldView() == null || me.getWorldView().isTopLevel())
		{
			return at;
		}
		WorldEntity e = boatEntity();
		if (e == null)
		{
			return null;
		}
		// a moving boat is drawn behind where the server already has it, and the server decides what is in reach
		LocalPoint drawn = e.getLocalLocation();
		LocalPoint actual = e.getTargetLocation();
		return e.transformToMainWorld(at).plus(actual.getX() - drawn.getX(), actual.getY() - drawn.getY());
	}

	/** The boat the player is on, or null. */
	private WorldEntity boatEntity()
	{
		Player me = client.getLocalPlayer();
		WorldView top = client.getTopLevelWorldView();
		if (me == null || top == null || top.isInstance() || me.getWorldView() == null || me.getWorldView().isTopLevel())
		{
			return null;
		}
		for (WorldEntity e : top.worldEntities())
		{
			if (e.getWorldView() != null && e.getWorldView().getId() == me.getWorldView().getId())
			{
				return e;
			}
		}
		return null;
	}

	/** The mooring of the boat the player used last, or null when it isn't docked. */
	private Dock docked()
	{
		int slot = currentSlot();
		return slot == 0 ? null : data.getDocks().get(slot(VarbitID.SAILING_BOAT_1_PORT, slot));
	}

	/** Slot of the boat to continue with; 0 when there is none. */
	private int currentSlot()
	{
		// after losing the other boat, the main one is what's left
		return home != 0 && !swapped() ? home : lastBoarded();
	}

	/**
	 * How to get the boat back at the closest place the player can use, or null when it isn't gone.
	 *
	 * @param current kept while it is still about the same boat, null to choose again
	 */
	private Recovery recovery(Recovery current)
	{
		int slot = currentSlot();
		if (slot == 0 || player == null || client.getLocalPlayer() == null)
		{
			return null;
		}
		Boat gone = boatIn(slot);
		if (!gone.isGone())
		{
			return null;
		}
		if (current != null && current.getBoat().getSlot() == gone.getSlot() && current.getBoat().getPort() == gone.getPort())
		{
			// the route starts there, so walking around doesn't change it
			return current;
		}
		WorldPoint at = client.getLocalPlayer().getWorldLocation();
		return Shipwright.open(player, data.getDocks()).stream().min(Comparator.comparingInt(s -> s.getLocation().distanceTo2D(at)))
			.map(s -> new Recovery(gone, s, data.getDocks().get(s.getDock()))).orElse(null);
	}

	private String boardingHint()
	{
		if (aboard || route.isEmpty() || mooredFor(route.nextStop()))
		{
			return null;
		}
		return recovery != null ? recovery.step()
			: dock != null ? "Board your boat at " + dock.getName()
			: boat == null ? "Can't tell where your boat is docked, so this starts at Port Sarim" : "Board your boat";
	}

	/** Null while logged out. */
	private String account()
	{
		return client.getAccountHash() == -1 ? null : client.getAccountHash() + "-" + RuneScapeProfileType.getCurrent(client);
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		WorldPoint now = locateBoat();
		boolean boarded = now != null && !aboard;
		boolean lost = boarded && expected != null && now.distanceTo2D(expected) > LOST;
		aboard = now != null;
		if (aboard)
		{
			boat = now;
			expected = now;
		}
		Dock before = dock;
		boolean known = dock != null || recovery != null;
		dock = aboard ? null : docked();
		recovery = aboard ? null : recovery(recovery);
		if (known && dock != null && !dock.equals(before) && !route.isEmpty() && player != null)
		{
			// the boat was moved while ashore, for example by a drink or a shipwright
			boat = dock.getMooring();
			if (expected != null && boat.distanceTo2D(expected) > LOST && config.autoReplan())
			{
				plan(true);
			}
		}
		Guide fresh = new Guide(items(InventoryID.INV), items(InventoryID.WORN));
		boolean changedItems = !fresh.equals(guide);
		guide = fresh;
		String hint = boardingHint();
		boolean moved = !Objects.equals(hint, boarding);
		boarding = hint;
		if (dirty || boarded || moved)
		{
			refreshPlayer();
			advance();
			if (lost && !route.isEmpty() && !planning && config.autoReplan())
			{
				plan(true);
			}
			publish();
		}
		else if (changedItems)
		{
			publish();
		}
		if (aboard && !route.isEmpty() && player != null && (drawnFrom == null || drawnFrom.distanceTo2D(boat) >= 6) && relaying != generation.get() && !planning)
		{
			WorldPoint from = boat;
			Route current = route;
			int unsafe = player.unsafeNow();
			// after a stop the line starts somewhere else
			Route trimmed = drawnFrom == null ? null : planner.trim(from, current, unsafe);
			drawnFrom = from;
			if (trimmed != null)
			{
				setRoute(trimmed);
			}
			else
			{
				relay(p -> p.from(from, current, unsafe));
			}
		}
		observe();
		layCourse();
		pointArrow();
		walk();
		items = itemsToClick();
	}

	/** The charting items in there. Empty when the container isn't loaded, which the game does while nothing is in it. */
	private Set<Integer> items(int container)
	{
		ItemContainer c = client.getItemContainer(container);
		return c == null ? Set.of() : Arrays.stream(c.getItems()).map(Item::getId)
			.filter(id -> Tool.isTool(id) || data.isBottle(id)).collect(Collectors.toSet());
	}

	/** What to do at this stop, given what the player has. */
	String step(Stop stop)
	{
		return guide.step(stop, data, config.showAnswers());
	}

	String missing(Stop stop)
	{
		return guide.missing(stop, data);
	}

	private Set<Integer> itemsToClick()
	{
		if (route.isEmpty())
		{
			return Set.of();
		}
		Stop next = route.nextStop();
		// once taken from the crate, a bottle can be drunk anywhere
		return !next.isSwitch() && (next.getChart().getType() == ChartType.DRINK_CRATE || inReach(next)) ? data.itemsFor(next) : Set.of();
	}

	/** Whether this stop can be done from here, just like the highlight around it shows. */
	private boolean inReach(Stop next)
	{
		LocalPoint me = playerPosition();
		Reach reach = next.isSpot() ? Reach.of(client, next) : reach(next.getChart());
		return reach != null && reach.contains(me);
	}

	/** From where this can be charted, or null when it is too far away to see. */
	Reach reach(Chart chart)
	{
		GameObject object = objects.get(chart);
		NPC npc = npcs.get(chart);
		return object != null ? Reach.of(object, chart) : npc != null ? Reach.of(npc, chart) : Reach.of(client, chart);
	}

	/** What to click to leave the boat for the next stop. Null when there is no need to, and until it is loaded. */
	TileObject gangplank()
	{
		WorldView top = client.getTopLevelWorldView();
		if (!aboard || route.isEmpty() || top == null || top.getScene() == null)
		{
			return null;
		}
		Stop next = route.nextStop();
		Dock dock = data.dockFor(next);
		LocalPoint at = dock == null ? null : LocalPoint.fromWorld(top, dock.getGangplank().getX(), dock.getGangplank().getY());
		if (at == null)
		{
			return null;
		}
		// on a pier the ground can be one level up
		return Arrays.stream(top.getScene().getTiles()).limit(2).map(plane -> plane[at.getSceneX()][at.getSceneY()]).filter(Objects::nonNull)
			.flatMap(t -> Stream.concat(Stream.of(t.getGameObjects()), Stream.of((TileObject) t.getGroundObject())))
			.filter(o -> o != null && o.getId() == dock.getObject()).findFirst().orElse(null);
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged e)
	{
		int id = e.getVarbitId();
		dirty |= data.getByVarbit().containsKey(id) || id == VarbitID.SAILING_BOARDED_BOAT || id == VarbitID.SAILING_BOARDED_BOAT_TYPE
			|| id == VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED || isBoatSlot(id)
			|| id == VarbitID.SAILING_SIDEPANEL_BOAT_BASESPEED || Arrays.stream(Hazard.values()).anyMatch(h -> h.getVarbit() == id);
	}

	/** Whether a boat was bought, sold, moved, lost or given another keel. */
	private static boolean isBoatSlot(int varbit)
	{
		int offset = varbit - VarbitID.SAILING_BOAT_1_OWNED;
		int variable = VarbitID.SAILING_BOAT_1_OWNED + offset % SLOT_SIZE;
		return offset >= 0 && offset < BOAT_SLOTS * SLOT_SIZE && (variable <= VarbitID.SAILING_BOAT_1_PORT || variable == VarbitID.SAILING_BOAT_1_KEEL);
	}

	@Subscribe
	public void onStatChanged(StatChanged e)
	{
		dirty |= e.getSkill() == Skill.SAILING && player != null && e.getLevel() != player.getLevel();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged e)
	{
		if (TravellingSailsmanConfig.GROUP.equals(e.getGroup()) && !e.getKey().startsWith(GEAR_KEY) && !STATION_KEY.equals(e.getKey()))
		{
			clientThread.invoke(() ->
			{
				refreshPlayer();
				advance();
				publish();
			});
		}
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged e)
	{
		// also fires on logging out and when the first profile is made: the route survives those
		String now = account();
		if (now == null || now.equals(account))
		{
			return;
		}
		account = now;
		generation.incrementAndGet();
		forget();
		setRoute(Route.EMPTY);
		restoreStation();
		dirty = true;
		publish();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOADING)
		{
			objects.clear();
		}
		else if (e.getGameState() == GameState.LOGGED_IN)
		{
			dirty = true;
		}
		else if (e.getGameState() == GameState.LOGIN_SCREEN || e.getGameState() == GameState.HOPPING)
		{
			objects.clear();
			npcs.clear();
			aboard = false;
		}
		else if (e.getGameState() == GameState.CONNECTION_LOST)
		{
			aboard = false;
		}
	}

	// ---- charts that take several steps ----

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		if (e.getContainerId() != InventoryID.INV)
		{
			return;
		}
		if (data == ChartData.NONE)
		{
			stationAt = stationStage(e.getItemContainer()) == Stop.Stage.NONE ? null : stationAt == null ? here() : stationAt;
			return;
		}
		checkStation(e.getItemContainer(), here());
	}

	/**
	 * Looks at whether the player has a weather station, and remembers which chart it is for.
	 *
	 * @param at where they got it if they do
	 */
	private void checkStation(ItemContainer inventory, WorldPoint at)
	{
		Stop.Stage stage = stationStage(inventory);
		// one that was remembered can be gone
		if (stage == stationStage && (station == null || stage != Stop.Stage.NONE))
		{
			return;
		}
		if (stage == Stop.Stage.NONE)
		{
			station = null;
		}
		else if (station == null)
		{
			station = nearest(ChartType.WEATHER, at);
			Stop next = route.nextStop();
			if (station == null && next != null && next.getKind() == Stop.Kind.COLLECT)
			{
				station = next.getChart();
			}
		}
		stationStage = stage;
		remember(STATION_KEY, station == null ? null : station.getId());
		dirty = true;
	}

	private static Stop.Stage stationStage(ItemContainer inventory)
	{
		return inventory == null ? Stop.Stage.NONE
			: inventory.contains(ItemID.SAILING_CHARTING_WEATHER_STATION_FULL) ? Stop.Stage.STATION_FULL
			: inventory.contains(ItemID.SAILING_CHARTING_WEATHER_STATION_EMPTY) ? Stop.Stage.STATION_EMPTY
			: Stop.Stage.NONE;
	}

	/** A station can stay in the inventory between sessions; its chart is remembered in the profile. */
	private void restoreStation()
	{
		String saved = recall(STATION_KEY);
		Stop.Stage stage = stationStage(client.getItemContainer(InventoryID.INV));
		station = saved == null ? null : data.getChart(Integer.parseInt(saved));
		if (station != null)
		{
			stationStage = stage;
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage e)
	{
		if (log.isDebugEnabled() && REACH_MESSAGES.contains(e.getType()))
		{
			logReach(e.getMessage());
		}
		if ((e.getType() == ChatMessageType.GAMEMESSAGE || e.getType() == ChatMessageType.SPAM) && e.getMessage().contains("You release your current duck"))
		{
			duckAt = data == ChartData.NONE ? here() : null;
			duck = nearest(ChartType.CURRENT_DUCK, here());
			dirty = true;
		}
	}

	/** Records where charts, the player and the boat were when the game said something, to find out from where they can be charted. */
	private void logReach(String said)
	{
		LocalPoint me = playerPosition();
		if (me == null)
		{
			return;
		}
		WorldEntity boat = boatEntity();
		objects.forEach((c, o) -> logReach(c, o.sizeX() + "x" + o.sizeY(), o.getLocalLocation(), me, boat, said));
		npcs.forEach((c, n) -> logReach(c, "npc", n.getLocalLocation(), me, boat, said));
		Stop next = route.nextStop();
		if (next != null && next.isSpot())
		{
			LocalPoint spot = LocalPoint.fromWorld(client.getTopLevelWorldView(), next.getTarget());
			if (spot != null)
			{
				logReach(next.getChart(), next.getKind().toString(), spot, me, boat, said);
			}
		}
	}

	private static void logReach(Chart c, String what, LocalPoint at, LocalPoint me, WorldEntity boat, String said)
	{
		if (at.distanceTo(me) <= LOGGED * Perspective.LOCAL_TILE_SIZE)
		{
			log.debug("Reach: {} {} [{}] player {} boat {} heading {}: {}", c.getType(), c.getName(), what, offset(at, me),
				boat == null ? "-" : offset(at, boat.getTargetLocation()), boat == null ? "-" : boat.getTargetOrientation(), said);
		}
	}

	/** In tiles, from the middle of the chart. */
	private static String offset(LocalPoint from, LocalPoint to)
	{
		return (to.getX() - from.getX()) / (double) Perspective.LOCAL_TILE_SIZE + "," + (to.getY() - from.getY()) / (double) Perspective.LOCAL_TILE_SIZE;
	}

	/** The chart of this type the player must be working on, going by where they were. */
	private Chart nearest(ChartType type, WorldPoint at)
	{
		return at == null ? null
			: closest(data.getCharts().stream().filter(c -> c.getType() == type && client.getVarbitValue(c.getVarbit()) == 0), at, 39).orElse(null);
	}

	/** Where the boat is, or the player when they are ashore. Null when unknown. */
	private WorldPoint here()
	{
		WorldPoint boat = locateBoat();
		Player me = client.getLocalPlayer();
		return boat != null ? boat : me == null ? null : me.getWorldLocation();
	}

	/** @param within the most tiles it can be away */
	private static Optional<Chart> closest(Stream<Chart> charts, WorldPoint at, int within)
	{
		return charts.filter(c -> c.getLocation().distanceTo2D(at) <= within).min(Comparator.comparingInt(c -> c.getLocation().distanceTo2D(at)));
	}

	// ---- objects to highlight ----

	@Subscribe
	public void onGameObjectSpawned(GameObjectSpawned e)
	{
		track(e.getGameObject());
	}

	@Subscribe
	public void onGameObjectDespawned(GameObjectDespawned e)
	{
		objects.values().remove(e.getGameObject());
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned e)
	{
		track(e.getNpc());
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned e)
	{
		npcs.values().remove(e.getNpc());
	}

	// several charts share the same object, so the location decides which one it is

	private void track(GameObject o)
	{
		closest(byObject.get(o.getId()).stream(), o.getWorldLocation(), 10).ifPresent(c -> objects.put(c, o));
	}

	private void track(NPC n)
	{
		closest(byNpc.get(n.getId()).stream(), n.getWorldLocation(), 10).ifPresent(c -> npcs.put(c, n));
	}

	/** Finds what was already there when the plugin was turned on. */
	private void scan()
	{
		WorldView top = client.getTopLevelWorldView();
		if (top == null || top.getScene() == null)
		{
			return;
		}
		for (Tile[][] plane : top.getScene().getTiles())
		{
			for (Tile[] column : plane)
			{
				for (Tile tile : column)
				{
					if (tile != null)
					{
						Arrays.stream(tile.getGameObjects()).filter(Objects::nonNull).forEach(this::track);
					}
				}
			}
		}
		for (NPC n : top.npcs())
		{
			track(n);
		}
	}

	private void publish()
	{
		Filter filter = filter();
		Set<Integer> onRoute = route.chartList().map(Chart::getId).collect(Collectors.toSet());
		boolean outdated = !route.isEmpty() && player != null
			&& data.getCharts().stream().anyMatch(c -> (filter.check(c, player) == null) != onRoute.contains(c.getId()));
		Overview.Status status = player == null ? Overview.Status.LOGGED_OUT : planning ? Overview.Status.PLANNING
			: route.isEmpty() ? Overview.Status.READY : Overview.Status.FOLLOWING;
		Overview overview = Overview.of(status, player, filter, data, route, speed, outdated, message, boardingHint(), guide, config.showAnswers());
		TravellingSailsmanPanel target = panel;
		SwingUtilities.invokeLater(() -> target.update(overview));
	}
}
