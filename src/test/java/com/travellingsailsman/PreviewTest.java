package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import net.runelite.api.Quest;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.laf.RuneLiteLAF;
import org.junit.Test;

/** Draws the panel and the map to build/preview, to look at without starting the game. */
public class PreviewTest
{
	private static final File OUT = new File("build/preview");

	static void save(BufferedImage image, String name) throws IOException
	{
		OUT.mkdirs();
		ImageIO.write(image, "png", new File(OUT, name + ".png"));
	}

	private static Route route(PlayerState p, Filter f)
	{
		RoutePlanner planner = TestWorld.PLANNER;
		List<Stop> stops = TestWorld.stops(p, c -> f.check(c, p) == null);
		return planner.build(PlayerState.PORT_SARIM, TestWorld.order(planner, PlayerState.PORT_SARIM, stops, p, false), p.getUnsafe());
	}

	@Test
	public void map() throws Exception
	{
		PlayerState p = TestWorld.maxed().build();
		Route all = route(p, TestWorld.everything().build());
		draw(all, "map-all", 0.42, 2230, 3130, 1070, 900, new Point(-1, -1));
		Set<String> others = TestWorld.DATA.getRegions().entrySet().stream().filter(e -> !e.getKey().equals("Ardent Ocean")).flatMap(e -> e.getValue().keySet().stream()).collect(Collectors.toSet());
		Route ardent = route(p, TestWorld.everything().excludedRegions(others).build());
		assertEquals(TestWorld.DATA.getCharts().stream().filter(c -> c.getOcean().equals("Ardent Ocean")).count(), ardent.charts());
		draw(ardent, "map-ardent", 1, 2900, 3000, 1000, 800, new Point(-1, -1));
		// scrolled away: the next stop is off the map and nothing is under the mouse
		assertEquals(-1, draw(ardent, "map-edge", 2, 2250, 3700, 500, 400, new Point(250, 200)));
	}

	private static int draw(Route r, String name, double zoom, int cx, int cy, int w, int h, Point mouse) throws Exception
	{
		BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < h; y++)
		{
			for (int x = 0; x < w; x++)
			{
				im.setRGB(x, y, TestWorld.MAP.isSea((int) (cx + (x - w / 2) / zoom), (int) (cy - (y - h / 2) / zoom)) ? 0x5F7FA8 : 0x5C6B3C);
			}
		}
		Graphics2D g = im.createGraphics();
		RouteMapPainter painter = new RouteMapPainter();
		BufferedImage scratch = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		// warm up Java2D, then time a frame with the map standing still
		for (int i = 0; i < 20; i++)
		{
			frame(painter, scratch.createGraphics(), r, zoom, cx, cy, w, h, mouse);
		}
		long t = System.nanoTime();
		int hovered = frame(painter, g, r, zoom, cx, cy, w, h, mouse);
		System.out.printf("%s: %d legs, %.1f ms per frame%n", name, r.getLegs().size(), (System.nanoTime() - t) / 1e6);
		g.dispose();
		save(im, name);
		return hovered;
	}

	private static int frame(RouteMapPainter painter, Graphics2D g, Route r, double zoom, int cx, int cy, int w, int h, Point mouse)
	{
		return painter.paint(g, r, p -> new Point2D.Double(w / 2.0 + (p.getX() - cx) * zoom, h / 2.0 - (p.getY() - cy) * zoom),
			new Rectangle(0, 0, w, h), 450, new Color(0xFFD21F), new Color(0xE8FBFF), mouse, FontManager.getRunescapeSmallFont(), 1);
	}

	@Test
	public void progressBox() throws Exception
	{
		PlayerState p = TestWorld.maxed().build();
		Route r = route(p, TestWorld.everything().excludedRegions(TestWorld.allBut("Strait of Khazard")).build());
		int drink = 0;
		while (r.getLegs().get(drink).getStop().getChart().getDrink() == null)
		{
			drink++;
		}
		BufferedImage out = new BufferedImage(460, 460, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setColor(new Color(0x5F7FA8));
		g.fillRect(0, 0, 460, 460);
		box(g, 10, 10, r, new Progress(12, 69), "Board your boat at Port Khazard");
		box(g, 235, 10, r, new Progress(12, 69), null);
		box(g, 10, 210, new Route(r.getLegs().subList(drink, r.getLegs().size())), new Progress(48, 69), null);
		Route bay = route(p, TestWorld.everything().excludedRegions(TestWorld.allBut("Bonus dives")).build());
		box(g, 235, 210, bay, new Progress(48, 69), null);
		box(g, 235, 400, Route.EMPTY, new Progress(69, 69), null);
		save(out, "progress-box");
	}

	private static void box(Graphics2D g, int x, int y, Route r, Progress progress, String boarding)
	{
		TravellingSailsmanPlugin plugin = mock(TravellingSailsmanPlugin.class);
		when(plugin.getRoute()).thenReturn(r);
		when(plugin.getProgress()).thenReturn(progress);
		when(plugin.getBoarding()).thenReturn(boarding);
		when(plugin.getSpeed()).thenReturn(2.5);
		when(plugin.step(any())).thenAnswer(i -> TestWorld.GUIDE.step(i.getArgument(0), TestWorld.DATA, true));
		when(plugin.missing(any())).thenAnswer(i -> TestWorld.GUIDE.missing(i.getArgument(0), TestWorld.DATA));
		when(plugin.getFinishedAt()).thenReturn(System.nanoTime());
		TravellingSailsmanConfig config = mock(TravellingSailsmanConfig.class, CALLS_REAL_METHODS);
		Graphics2D at = (Graphics2D) g.create();
		at.translate(x, y);
		at.setFont(FontManager.getRunescapeFont());
		NextStopOverlay overlay = new NextStopOverlay(plugin, config);
		// panels take their size from the previous frame
		Graphics2D scratch = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB).createGraphics();
		scratch.setFont(FontManager.getRunescapeFont());
		overlay.render(scratch);
		assertTrue(overlay.render(at).height > 20);
		at.dispose();
	}

	@Test
	public void panelWorksBeforeTheGameHasBeenRead() throws Exception
	{
		PlayerState p = TestWorld.maxed().build();
		Overview o = Overview.of(Overview.Status.READY, p, TestWorld.everything().build(), ChartData.NONE, Route.EMPTY, 2.5, false, "Reading the game's map...", null, TestWorld.GUIDE, true);
		SwingUtilities.invokeAndWait(() ->
		{
			PanelActions actions = mock(PanelActions.class);
			when(actions.selection()).thenReturn(new Selection(Set.of(), Set.of()));
			TravellingSailsmanPanel panel = new TravellingSailsmanPanel(actions, id -> icon(id));
			panel.update(o);
			label(panel, "Reading the game's map...");
			assertFalse("would lose the selection", hasLabel(panel, "None"));
			assertTrue(TestWorld.components(panel).filter(c -> c instanceof JToggleButton && !(c instanceof JCheckBox)).allMatch(Component::isEnabled));
			panel.show(TestWorld.DATA);
			assertTrue(hasLabel(panel, "None"));
		});
	}

	/** There is still something to chart there, just not with this version. */
	@Test
	public void incompleteSeasAreNeverDone() throws Exception
	{
		Chart board = TestWorld.DATA.getChart(0);
		ChartData data = ChartDataTest.without(0);
		PlayerState p = TestWorld.maxed().completed(TestWorld.ids(c -> true)).build();
		Overview o = Overview.of(Overview.Status.READY, p, TestWorld.everything().build(), data, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true);
		SwingUtilities.invokeAndWait(() ->
		{
			PanelActions actions = mock(PanelActions.class);
			when(actions.selection()).thenReturn(new Selection(Set.of(), Set.of()));
			TravellingSailsmanPanel panel = new TravellingSailsmanPanel(actions, id -> icon(id));
			panel.show(data);
			panel.update(o);
			for (String ocean : data.getRegions().keySet())
			{
				JCheckBox box = (JCheckBox) find(panel, ocean).get();
				assertEquals(ocean, !ocean.equals(board.getOcean()), box.getToolTipText().equals("All charted"));
				Component count = ((BorderLayout) box.getParent().getLayout()).getLayoutComponent(BorderLayout.EAST);
				assertEquals(ocean, !ocean.equals(board.getOcean()), count.getForeground().equals(ColorScheme.PROGRESS_COMPLETE_COLOR));
			}
		});
	}

	@Test
	public void panel() throws Exception
	{
		SwingUtilities.invokeAndWait(RuneLiteLAF::setup);
		PlayerState p = TestWorld.maxed().level(63).boat(BoatSize.SLOOP).unsafe(Hazard.ICE.bit() | Hazard.CRYSTAL.bit())
			.completed(TestWorld.ids(c -> c.getId() % 7 == 0 || c.getId() < 30)).build();
		Set<String> northAndWest = Set.of("Northern Ocean", "Western Ocean");
		Set<String> excluded = TestWorld.DATA.getRegions().entrySet().stream().filter(e -> northAndWest.contains(e.getKey())).flatMap(e -> e.getValue().keySet().stream()).collect(Collectors.toSet());
		excluded.add("Soul Bay");
		Filter f = TestWorld.everything().excludedRegions(excluded).build();
		Route r = route(p, f);
		Overview following = TestWorld.overview(Overview.Status.FOLLOWING, p, f, r, "Board your boat at Port Sarim");
		assertTrue(following.getXp() > 5000);
		assertEquals(r.charts(), following.getReady());
		System.out.println("everything: " + Overview.xp(route(TestWorld.maxed().build(), TestWorld.everything().build()), TestWorld.maxed().build(), TestWorld.DATA) + " XP");
		render(following, excluded, "panel-following");
		Set<String> done = Set.of("Bay of Sarim", "Catherby Bay", "Dusk's Maw", "Misty Sea", "Sunset Bay");
		PlayerState some = TestWorld.maxed().completed(TestWorld.ids(c -> done.contains(c.getGroup()) || c.getId() == 77)).build();
		Set<String> none = TestWorld.allBut();
		render(TestWorld.overview(some, TestWorld.everything().build()), none, "panel-tree", "Ardent Ocean", "Arrow Passage");
		Set<String> north = Set.copyOf(TestWorld.DATA.getRegions().get("Northern Ocean").keySet());
		Set<String> notNorth = none.stream().filter(x -> !north.contains(x) && !x.equals("The Storm Tempor") && !x.equals("Porth Gwenith")).collect(Collectors.toSet());
		Filter mixed = TestWorld.everything().excludedRegions(notNorth).build();
		render(TestWorld.overview(TestWorld.maxed().unsafe(Hazard.ALL).build(), mixed), notNorth, "panel-upgrades", "+need");
		render(TestWorld.overview(TestWorld.maxed().unsafe(Hazard.ALL).gearKnown(false).boat(null).build(), mixed), notNorth, "panel-unseen");
		PlayerState novice = TestWorld.maxed().level(30).finished(EnumSet.of(Quest.PANDEMONIUM)).conchAccess(false).unsafe(Hazard.ALL).build();
		render(TestWorld.overview(novice, TestWorld.everything().build()), Set.of(), "panel-locked");
		PlayerState skiff = TestWorld.maxed().boat(BoatSize.SKIFF).slot(2).dock(TestWorld.DATA.getDocks().get(1)).spare(new Boat(1, BoatSize.RAFT, Boat.CAPSIZED, Hazard.ALL)).build();
		Set<String> raftSeas = TestWorld.allBut("Grandroot Bay", "Kannski Tides");
		Filter raftTrip = TestWorld.everything().excludedRegions(raftSeas).build();
		RoutePlanner planner = TestWorld.PLANNER;
		List<Stop> order = TestWorld.order(planner, PlayerState.PORT_SARIM, TestWorld.stops(skiff, c -> raftTrip.check(c, skiff) == null), skiff, false);
		render(TestWorld.overview(Overview.Status.FOLLOWING, skiff, raftTrip, planner.build(PlayerState.PORT_SARIM, order, skiff), null), raftSeas, "panel-switch");
		render(TestWorld.overview(Overview.Status.LOGGED_OUT, null, f, Route.EMPTY, null), Set.of(), "panel-logged-out");
	}

	private static void render(Overview o, Set<String> excluded, String name, String... open) throws Exception
	{
		List<String> opened = List.of(open);
		PanelActions actions = mock(PanelActions.class);
		Selection[] selection = {new Selection(excluded, Set.of())};
		when(actions.selection()).thenAnswer(i -> selection[0]);
		doAnswer(i -> selection[0] = i.getArgument(0)).when(actions).select(any());
		when(actions.excludedTypes()).thenReturn(excluded.isEmpty() ? Set.of() : Set.of(ChartType.GENERIC));
		BufferedImage[] out = new BufferedImage[1];
		SwingUtilities.invokeAndWait(() ->
		{
			TravellingSailsmanPanel panel = new TravellingSailsmanPanel(actions, id -> icon(id));
			panel.show(TestWorld.DATA);
			panel.update(o);
			opened.stream().filter(row -> !row.equals("+need")).forEach(row -> open(panel, row));
			if (opened.contains("+need"))
			{
				press(label(panel, "need an adamant keel"));
			}
			if (opened.contains("Arrow Passage"))
			{
				find(panel, "Banana Daiquiri").ifPresent(b -> ((JCheckBox) b).doClick());
			}
			Dimension d = new Dimension(225, panel.getPreferredSize().height);
			panel.setSize(d);
			layout(panel);
			out[0] = new BufferedImage(d.width * 2, d.height * 2, BufferedImage.TYPE_INT_RGB);
			Graphics2D g = out[0].createGraphics();
			g.scale(2, 2);
			panel.printAll(g);
			g.dispose();
		});
		save(out[0], name);
	}

	/** Opens the row with this name. */
	private static void open(Container panel, String name)
	{
		Container row = find(panel, name).get().getParent();
		press(((BorderLayout) row.getLayout()).getLayoutComponent(BorderLayout.WEST));
	}

	private static void press(Component c)
	{
		for (MouseListener l : c.getMouseListeners())
		{
			l.mousePressed(new MouseEvent(c, 0, 0, 0, 1, 1, 1, false));
		}
	}

	private static boolean hasLabel(Container in, String text)
	{
		return TestWorld.components(in).anyMatch(c -> c instanceof JLabel && String.valueOf(((JLabel) c).getText()).contains(">" + text + "<"));
	}

	private static Component label(Container in, String text)
	{
		return TestWorld.components(in).filter(c -> c instanceof JLabel && String.valueOf(((JLabel) c).getText()).contains(text)).findFirst().get();
	}

	private static Optional<Component> find(Container in, String name)
	{
		return TestWorld.components(in).filter(c -> c instanceof JCheckBox && ((JCheckBox) c).getText().startsWith(name)).findFirst();
	}

	private static BufferedImage icon(int id)
	{
		BufferedImage i = new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = i.createGraphics();
		g.setColor(Color.getHSBColor(id % 17 / 17f, 0.5f, 0.8f));
		g.fillOval(8, 6, 20, 20);
		return i;
	}

	private static void layout(Container c)
	{
		c.doLayout();
		for (Component child : c.getComponents())
		{
			if (child instanceof Container)
			{
				layout((Container) child);
			}
		}
	}
}
