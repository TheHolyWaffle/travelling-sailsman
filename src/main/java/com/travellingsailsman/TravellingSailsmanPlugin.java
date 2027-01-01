package com.travellingsailsman;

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
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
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
	private static final String CHART_PLOTTER = "chartplotter";
	/** Ticks after boarding or logging in until Chart Plotter should have loaded its map. */
	private static final int STEER_AGAIN = 5;
	/** Chart Plotter ends its trip within 14 tiles of the target; this close it may have. */
	private static final int REACHED = 20;
	/** This far away again after that, the stop was sailed past. */
	private static final int PASSED = 25;
	private static final String SHORTEST_PATH = "shortestpath";
	private static final String GEAR_KEY = "gear";
	private static final String STATION_KEY = "station";
	private static final int PLAN_MILLIS = 2000;
	private static final int REPLAN_MILLIS = 700;
	/** Up to how many tiles away the reach of a chart is logged. */
	private static final int LOGGED = 25;
	private static final double DEFAULT_SPEED = 2.5;
	/** What the game says when charting works or doesn't. */
	private static final Set<ChatMessageType> REACH_MESSAGES = Set.of(ChatMessageType.GAMEMESSAGE, ChatMessageType.SPAM, ChatMessageType.ENGINE,
		ChatMessageType.MESBOX, ChatMessageType.DIALOG);
	private static final int BOAT_SLOTS = 5;
	private static final int HAZARDS = Hazard.values().length;
	/** Everything a chart, a shipwright or a drink can ask for. */
	private static final Set<Quest> QUESTS = Stream.of(Arrays.stream(ChartType.values()).map(ChartType::getQuest),
		Arrays.stream(Shipwright.values()).map(Shipwright::getQuest).filter(Objects::nonNull), Stream.of(Quest.LUNAR_DIPLOMACY))
		.flatMap(q -> q).collect(Collectors.toCollection(() -> EnumSet.noneOf(Quest.class)));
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
	@Inject private ChartData data;
	@Inject private RouteMapOverlay mapOverlay;
	@Inject private ChartSceneOverlay sceneOverlay;
	@Inject private NextStopOverlay nextStopOverlay;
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
	@Getter private final Map<GameObject, Chart> objects = new ConcurrentHashMap<>();
	@Getter private final Map<NPC, Chart> npcs = new ConcurrentHashMap<>();

	private final Map<Integer, List<Chart>> byObject = new HashMap<>();
	private final Map<Integer, List<Chart>> byNpc = new HashMap<>();
	private final AtomicInteger generation = new AtomicInteger();
	private ExecutorService worker;
	/** Created on the worker because it reads the sea map. */
	private volatile RoutePlanner planner;
	private TravellingSailsmanPanel panel;
	private NavigationButton button;

	// client thread only
	private PlayerState player;
	private boolean dirty;
	private boolean planning;
	private boolean relaying;
	private final Set<Integer> goals = new HashSet<>();
	private String message;
	private String account;
	/** Where the boat is moored while the player is ashore, null when aboard or unknown. */
	private Dock dock;
	private WorldPoint boat;
	/** Where the route expects the boat to be. */
	private WorldPoint expected;
	private WorldPoint drawnFrom;
	private boolean aboard;
	/** While the route has the player on another boat: the slot of their main one and of that one. Otherwise 0. */
	private int home;
	private int away;
	private Chart station;
	private Stop.Stage stationStage = Stop.Stage.NONE;
	private Chart duck;
	private WorldPoint steeredTo;
	/** The open water Chart Plotter was sent to for that stop. */
	private WorldPoint course;
	/** The boat came close enough for Chart Plotter to end its trip. */
	private boolean reached;
	/** Ticks until the course is sent once more, 0 when it isn't needed. */
	private int steerAgain;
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
		for (Chart c : data.getCharts())
		{
			(c.getObjectId() > 0 ? byObject : byNpc).computeIfAbsent(Math.max(c.getObjectId(), c.getNpcId()), k -> new ArrayList<>()).add(c);
		}
		worker = Executors.newSingleThreadExecutor(new ThreadFactoryBuilder().setNameFormat("travelling-sailsman").setDaemon(true).build());
		worker.execute(() -> planner = new RoutePlanner(new SeaMap(), data));
		panel = new TravellingSailsmanPanel(data, actions(), id -> itemManager.getImage(id));
		BufferedImage icon = ImageUtil.loadImageResource(TravellingSailsmanPlugin.class, "icon.png");
		button = NavigationButton.builder().tooltip("Travelling Sailsman").icon(icon).priority(8).panel(panel).build();
		toolbar.addNavigation(button);
		overlayManager.add(mapOverlay);
		overlayManager.add(sceneOverlay);
		overlayManager.add(nextStopOverlay);
		overlayManager.add(itemOverlay);
		overlayManager.add(dialogOverlay);
		clientThread.invokeLater(() ->
		{
			dirty = true;
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				account = account();
				restoreStation();
				scan();
			}
			publish();
		});
	}

	@Override
	protected void shutDown()
	{
		generation.incrementAndGet();
		worker.shutdown();
		toolbar.removeNavigation(button);
		overlayManager.remove(mapOverlay);
		overlayManager.remove(sceneOverlay);
		overlayManager.remove(nextStopOverlay);
		overlayManager.remove(itemOverlay);
		overlayManager.remove(dialogOverlay);
		guide = Guide.UNKNOWN;
		items = Set.of();
		route = Route.EMPTY;
		planner = null;
		byObject.clear();
		byNpc.clear();
		objects.clear();
		npcs.clear();
		clientThread.invoke(() ->
		{
			release();
			player = null;
			account = null;
			dock = null;
			boarding = null;
			boat = null;
			expected = null;
			aboard = false;
			home = 0;
			away = 0;
			station = null;
			stationStage = Stop.Stage.NONE;
			duck = null;
			planning = false;
			relaying = false;
			message = null;
			goals.clear();
			progress = Progress.NONE;
		});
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
		refreshPlayer();
		if (player == null)
		{
			message = "Log in first";
			publish();
			return;
		}
		Filter filter = filter();
		PlayerState p = player;
		List<Stop> stops = new ArrayList<>();
		if (warm)
		{
			// keep what is left of the current order, then add whatever step went missing, e.g. after losing a station
			Set<Chart> charts = route.chartList().filter(c -> filter.check(c, p) == null).collect(Collectors.toCollection(LinkedHashSet::new));
			Set<Stop> wanted = charts.stream().flatMap(c -> Stop.of(c, stage(c), p).stream()).collect(Collectors.toCollection(LinkedHashSet::new));
			route.getLegs().stream().map(Route.Leg::getStop).filter(wanted::remove).forEach(stops::add);
			boolean complete = wanted.isEmpty();
			if (!complete)
			{
				stops.clear();
				charts.forEach(c -> stops.addAll(Stop.of(c, stage(c), p)));
			}
		}
		else
		{
			data.getCharts().stream().filter(c -> filter.check(c, p) == null).forEach(c -> stops.addAll(Stop.of(c, stage(c), p)));
		}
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
			boat = dock == null ? boat : dock.getMooring();
		}
		int id = generation.incrementAndGet();
		WorldPoint start = start();
		DrinkPolicy drinks = config.teleportDrinks();
		boolean carry = config.carryStations();
		submit(() ->
		{
			// the worker made the planner in its first task, so it is there by now
			RoutePlanner planner = this.planner;
			List<Stop> order = planner.order(start, stops, p, drinks, carry, warm, warm ? REPLAN_MILLIS : PLAN_MILLIS, () -> id != generation.get());
			Route planned = planner.build(start, order, p);
			clientThread.invoke(() ->
			{
				if (id == generation.get())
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
					setRoute(planned);
					// something may have been charted while planning
					dirty = true;
					publish();
				}
			});
		}, id);
		publish();
	}

	private void submit(Runnable task, int id)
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
				clientThread.invoke(() ->
				{
					relaying = false;
					// otherwise it was stopped or replaced by a newer plan
					if (id == generation.get())
					{
						planning = false;
						message = "Planning failed, please try again";
						publish();
					}
				});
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
				boolean boarded = !s.getSwap().isBack() && player.getAway() != null && player.getAway().getSlot() == s.getSwap().getBoat().getSlot();
				boolean needed = s.getSwap().isBack() ? trip : !boarded && hasCharts(leg, skipped);
				trip = !s.getSwap().isBack() && (needed || boarded);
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
				left.add(new Route.Leg(steps.get(0), leg.getPath(), leg.getTiles()));
			}
			// a step that isn't finished but no longer fits, such as a changed drink destination
			broken |= !drop && s.getKind() != Stop.Kind.DUCK && s.getKind() != Stop.Kind.COLLECT && s.getKind() != Stop.Kind.READING;
		}
		Route rest = new Route(Collections.unmodifiableList(left));
		// a lost station has to be collected again
		Set<Stop> have = left.stream().map(Route.Leg::getStop).collect(Collectors.toSet());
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
			relay(planner -> planner.build(start(), left.stream().map(Route.Leg::getStop).collect(Collectors.toList()), player));
		}
		drawnFrom = null;
	}

	private static boolean isOutward(Stop s)
	{
		return s.isSwitch() && !s.getSwap().isBack();
	}

	/** Whether there is still something to chart on the trip that starts with this change of boats. */
	private boolean hasCharts(Route.Leg change, Set<Integer> skipped)
	{
		List<Route.Leg> legs = route.getLegs();
		return legs.subList(legs.indexOf(change) + 1, legs.size()).stream().map(Route.Leg::getStop).takeWhile(s -> !s.isSwitch())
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
				trip = isOutward(s);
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
	private void relay(java.util.function.Function<RoutePlanner, Route> work)
	{
		RoutePlanner planner = this.planner;
		if (relaying || planning || planner == null)
		{
			return;
		}
		relaying = true;
		int id = generation.get();
		Route before = route;
		submit(() ->
		{
			Route drawn = work.apply(planner);
			clientThread.invoke(() ->
			{
				relaying = false;
				if (id == generation.get() && before == route)
				{
					setRoute(drawn);
				}
				else
				{
					drawnFrom = null;
				}
			});
		}, id);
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

	private void steer()
	{
		RoutePlanner planner = this.planner;
		if (route.isEmpty() || planner == null)
		{
			return;
		}
		WorldPoint target = route.next().getStop().getTarget();
		if (config.hintArrow())
		{
			Stop next = route.next().getStop();
			client.setHintArrow(dock != null && boardingHint() != null ? dock.getGangplank() : next.isSwitch() && mooredFor(next) ? next.getSwap().getSpot() : target);
			arrow = true;
		}
		else if (arrow)
		{
			client.clearHintArrow();
			arrow = false;
		}
		// Chart Plotter only accepts a course while aboard
		if (!config.chartPlotter() || !aboard)
		{
			steeredTo = null;
			return;
		}
		if (target.equals(steeredTo))
		{
			int distance = boat.distanceTo2D(course);
			reached |= distance <= REACHED;
			if (reached && distance > PASSED)
			{
				steeredTo = null;
			}
		}
		if (!target.equals(steeredTo))
		{
			steeredTo = target;
			course = planner.approach(target);
			reached = false;
			Map<String, Object> to = new HashMap<>();
			to.put("x", course.getX());
			to.put("y", course.getY());
			eventBus.post(new PluginMessage(CHART_PLOTTER, "chart", to));
		}
	}

	/** Where to walk now: to a chart on land once docked for it, otherwise to the boat. Null when there is nowhere to walk. */
	private WorldPoint destination()
	{
		if (!config.shortestPath() || aboard || route.isEmpty())
		{
			return null;
		}
		Stop next = route.next().getStop();
		if (mooredFor(next))
		{
			return next.isSwitch() ? next.getSwap().getSpot() : next.getChart().getLocation();
		}
		return dock == null ? null : dock.getGangplank();
	}

	/** Whether the boat already lies where the walk to this stop starts. */
	private boolean mooredFor(Stop stop)
	{
		if (stop.isSwitch())
		{
			return stop.getSwap().getDock().equals(dock);
		}
		return stop.isOnFoot() && boat != null && boat.distanceTo2D(stop.getTarget()) < 30;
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
		if (steeredTo != null)
		{
			eventBus.post(new PluginMessage(CHART_PLOTTER, "clear"));
			steeredTo = null;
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
		BoatSize size = config.boat() != TravellingSailsmanConfig.Boat.AUTO ? BoatSize.valueOf(config.boat().name()) : known ? BoatSize.of(gear >> HAZARDS) : null;
		Set<Quest> finished = QUESTS.stream().filter(q -> q.getState(client) == QuestState.FINISHED).collect(Collectors.toSet());
		List<Boat> spares = spares(main, size);
		Set<Integer> completed = data.getCharts().stream().filter(c -> client.getVarbitValue(c.getVarbit()) != 0).map(Chart::getId).collect(Collectors.toSet());
		player = PlayerState.builder()
			.level(client.getRealSkillLevel(Skill.SAILING))
			.finished(finished)
			.conchAccess(Quest.TROUBLED_TORTUGANS.getState(client) != QuestState.NOT_STARTED)
			.completed(completed)
			.unsafe(unsafe)
			.boat(size)
			.gearKnown(known || allManual)
			.spares(spares)
			.away(swapped() ? spares.stream().filter(b -> b.getSlot() == away).findFirst().orElse(null) : null)
			.slot(main)
			.dock(main == 0 ? null : data.getDocks().get(slot(VarbitID.SAILING_BOAT_1_PORT, main)))
			.build();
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

	/** Remembers the gear of the boat the player is on: missing gear in the low bits and the boat type above them. */
	private void recordGear()
	{
		String old = configManager.getRSProfileConfiguration(TravellingSailsmanConfig.GROUP, GEAR_KEY);
		if (old != null)
		{
			// from before gear was kept for every boat
			if (savedGear(lastBoarded()) < 0)
			{
				configManager.setRSProfileConfiguration(TravellingSailsmanConfig.GROUP, GEAR_KEY + lastBoarded(), old);
			}
			configManager.unsetRSProfileConfiguration(TravellingSailsmanConfig.GROUP, GEAR_KEY);
		}
		if (client.getVarbitValue(VarbitID.SAILING_BOARDED_BOAT) == 0)
		{
			return;
		}
		int gear = client.getVarbitValue(VarbitID.SAILING_BOARDED_BOAT_TYPE) << HAZARDS;
		for (Hazard h : Hazard.values())
		{
			if (client.getVarbitValue(h.getVarbit()) <= 0)
			{
				gear |= h.bit();
			}
		}
		configManager.setRSProfileConfiguration(TravellingSailsmanConfig.GROUP, GEAR_KEY + lastBoarded(), String.valueOf(gear));
	}

	/** What was remembered about the boat in this slot, or -1 if it was never seen. */
	private int savedGear(int slot)
	{
		String saved = configManager.getRSProfileConfiguration(TravellingSailsmanConfig.GROUP, GEAR_KEY + slot);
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
		home = 0;
		away = 0;
		for (Route.Leg leg : route.getLegs())
		{
			Stop s = leg.getStop();
			if (isOutward(s) && s.getSwap().getBoat().getSlot() == last)
			{
				home = s.getSwap().getFrom();
				away = last;
				return;
			}
		}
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
			BoatSize other = BoatSize.of(slot(VarbitID.SAILING_BOAT_1_TYPE, i));
			if (i != main && slot(VarbitID.SAILING_BOAT_1_OWNED, i) != 0 && other != null && other.compareTo(size) < 0)
			{
				spares.add(new Boat(i, other, slot(VarbitID.SAILING_BOAT_1_PORT, i), unsafe(savedGear(i))));
			}
		}
		return spares;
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
		// after losing the other boat, the main one is what's left
		int slot = home != 0 && !swapped() ? home : lastBoarded();
		return slot == 0 ? null : data.getDocks().get(slot(VarbitID.SAILING_BOAT_1_PORT, slot));
	}

	private String boardingHint()
	{
		if (aboard || route.isEmpty())
		{
			return null;
		}
		if (mooredFor(route.next().getStop()))
		{
			return null;
		}
		return dock != null ? "Board your boat at " + dock.getName()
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
		if (boarded)
		{
			// Chart Plotter forgets its trip on a hop, and silently ignores a course until its map is loaded
			steeredTo = null;
			steerAgain = STEER_AGAIN;
		}
		else if (steerAgain > 0 && --steerAgain == 0)
		{
			steeredTo = null;
		}
		boolean lost = boarded && expected != null && now.distanceTo2D(expected) > LOST;
		aboard = now != null;
		if (aboard)
		{
			boat = now;
			expected = now;
		}
		Dock before = dock;
		dock = aboard ? null : docked();
		if (before != null && dock != null && !before.equals(dock) && !route.isEmpty() && player != null)
		{
			// the boat was moved while ashore, for example by a drink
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
		if (changedItems && !dirty && !boarded && !moved)
		{
			publish();
		}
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
		if (aboard && !route.isEmpty() && player != null && (drawnFrom == null || drawnFrom.distanceTo2D(boat) >= 6) && !relaying && !planning)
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
		steer();
		walk();
		items = itemsToClick();
	}

	/** The charting items in there. Empty when the container isn't loaded, which the game does while nothing is in it. */
	private Set<Integer> items(int container)
	{
		ItemContainer c = client.getItemContainer(container);
		return c == null ? Set.of() : Arrays.stream(c.getItems()).map(Item::getId)
			.filter(id -> Tool.ITEMS.contains(id) || data.isBottle(id)).collect(Collectors.toSet());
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
		Stop next = route.next().getStop();
		// once taken from the crate, a bottle can be drunk anywhere
		return !next.isSwitch() && (next.getChart().getType() == ChartType.DRINK_CRATE || inReach(next)) ? data.itemsFor(next) : Set.of();
	}

	/** Whether this stop can be done from here, just like the highlight around it shows. */
	private boolean inReach(Stop next)
	{
		LocalPoint me = playerPosition();
		if (next.isSpot())
		{
			LocalPoint spot = LocalPoint.fromWorld(client.getTopLevelWorldView(), next.getTarget());
			return spot != null && Reach.of(spot, next).contains(me);
		}
		Chart chart = next.getChart();
		return objects.entrySet().stream().anyMatch(e -> e.getValue() == chart && Reach.of(e.getKey(), chart).contains(me))
			|| npcs.entrySet().stream().anyMatch(e -> e.getValue() == chart && Reach.of(e.getKey(), chart).contains(me));
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged e)
	{
		int id = e.getVarbitId();
		dirty |= data.getByVarbit().containsKey(id) || id == VarbitID.SAILING_BOARDED_BOAT || id == VarbitID.SAILING_BOARDED_BOAT_TYPE
			|| id == VarbitID.SAILING_LAST_PERSONAL_BOAT_BOARDED || isBoatSlot(id)
			|| id == VarbitID.SAILING_SIDEPANEL_BOAT_BASESPEED || Arrays.stream(Hazard.values()).anyMatch(h -> h.getVarbit() == id);
	}

	/** Whether a boat was bought, sold, moved or lost. */
	private static boolean isBoatSlot(int varbit)
	{
		int offset = varbit - VarbitID.SAILING_BOAT_1_OWNED;
		return offset >= 0 && offset < BOAT_SLOTS * SLOT_SIZE && offset % SLOT_SIZE <= VarbitID.SAILING_BOAT_1_PORT - VarbitID.SAILING_BOAT_1_OWNED;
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
		planning = false;
		relaying = false;
		player = null;
		boat = null;
		expected = null;
		home = 0;
		away = 0;
		station = null;
		stationStage = Stop.Stage.NONE;
		duck = null;
		goals.clear();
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
		Stop.Stage stage = stationStage(e.getItemContainer());
		if (stage == stationStage)
		{
			return;
		}
		if (stage == Stop.Stage.NONE)
		{
			station = null;
		}
		else if (station == null)
		{
			station = nearest(ChartType.WEATHER);
			Stop next = route.isEmpty() ? null : route.next().getStop();
			if (station == null && next != null && next.getKind() == Stop.Kind.COLLECT)
			{
				station = next.getChart();
			}
		}
		stationStage = stage;
		if (station == null)
		{
			configManager.unsetRSProfileConfiguration(TravellingSailsmanConfig.GROUP, STATION_KEY);
		}
		else
		{
			configManager.setRSProfileConfiguration(TravellingSailsmanConfig.GROUP, STATION_KEY, station.getId());
		}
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
		String saved = configManager.getRSProfileConfiguration(TravellingSailsmanConfig.GROUP, STATION_KEY);
		Stop.Stage stage = stationStage(client.getItemContainer(InventoryID.INV));
		if (saved != null)
		{
			station = data.getCharts().get(Integer.parseInt(saved));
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
			duck = nearest(ChartType.CURRENT_DUCK);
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
		objects.forEach((o, c) -> logReach(c, o.sizeX() + "x" + o.sizeY(), o.getLocalLocation(), me, boat, said));
		npcs.forEach((n, c) -> logReach(c, "npc", n.getLocalLocation(), me, boat, said));
		if (!route.isEmpty() && route.next().getStop().isSpot())
		{
			Stop next = route.next().getStop();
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

	/** The chart of this type the player must be working on, going by where they are. */
	private Chart nearest(ChartType type)
	{
		WorldPoint here = locateBoat();
		if (here == null)
		{
			here = client.getLocalPlayer() == null ? null : client.getLocalPlayer().getWorldLocation();
		}
		if (here == null)
		{
			return null;
		}
		WorldPoint at = here;
		return data.getCharts().stream()
			.filter(c -> c.getType() == type && client.getVarbitValue(c.getVarbit()) == 0 && c.getLocation().distanceTo2D(at) < 40)
			.min(Comparator.comparingInt(c -> c.getLocation().distanceTo2D(at)))
			.orElse(null);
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
		objects.remove(e.getGameObject());
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned e)
	{
		track(e.getNpc());
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned e)
	{
		npcs.remove(e.getNpc());
	}

	private void track(GameObject o)
	{
		match(byObject.get(o.getId()), o.getWorldLocation(), c -> objects.put(o, c));
	}

	private void track(NPC n)
	{
		match(byNpc.get(n.getId()), n.getWorldLocation(), c -> npcs.put(n, c));
	}

	/** Several charts share the same object, so the location decides which one it is. */
	private static void match(List<Chart> candidates, WorldPoint at, java.util.function.Consumer<Chart> found)
	{
		if (candidates != null)
		{
			candidates.stream().filter(c -> c.getLocation().distanceTo2D(at) <= 10)
				.min(Comparator.comparingInt(c -> c.getLocation().distanceTo2D(at))).ifPresent(found);
		}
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
