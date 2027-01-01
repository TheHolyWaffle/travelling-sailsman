package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.laf.RuneLiteLAF;
import org.junit.Test;

/** Draws the panel and the map to build/preview, to look at without starting the game. */
public class PreviewTest
{
	private static final File OUT = new File("build/preview");

	static
	{
		OUT.mkdirs();
	}

	private static Route route(PlayerState p, Filter f)
	{
		RoutePlanner planner = new RoutePlanner(TestWorld.MAP, TestWorld.DATA);
		List<Stop> stops = TestWorld.stops(p, c -> f.check(c, p) == null);
		return planner.build(PlayerState.PORT_SARIM, planner.order(PlayerState.PORT_SARIM, stops, p.getUnsafe(), DrinkPolicy.SHORTCUT, true, false, 700, () -> false), p.getUnsafe());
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
		OUT.mkdirs();
		ImageIO.write(im, "png", new File(OUT, name + ".png"));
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
		Route r = route(p, TestWorld.everything().excludedRegions(TestWorld.DATA.getRegions().values().stream().flatMap(m -> m.keySet().stream()).filter(s -> !s.equals("Strait of Khazard")).collect(Collectors.toSet())).build());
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
		Route bay = route(p, TestWorld.everything().excludedRegions(TestWorld.DATA.getRegions().values().stream().flatMap(m -> m.keySet().stream()).filter(s -> !s.equals("Bonus dives")).collect(Collectors.toSet())).build());
		box(g, 235, 210, new Route(bay.getLegs().subList(0, bay.getLegs().size())), new Progress(48, 69), null);
		box(g, 235, 400, Route.EMPTY, new Progress(69, 69), null);
		ImageIO.write(out, "png", new File(OUT, "progress-box.png"));
	}

	private static void box(Graphics2D g, int x, int y, Route r, Progress progress, String boarding)
	{
		TravellingSailsmanPlugin plugin = org.mockito.Mockito.mock(TravellingSailsmanPlugin.class);
		org.mockito.Mockito.when(plugin.getRoute()).thenReturn(r);
		org.mockito.Mockito.when(plugin.getProgress()).thenReturn(progress);
		org.mockito.Mockito.when(plugin.getBoarding()).thenReturn(boarding);
		org.mockito.Mockito.when(plugin.getSpeed()).thenReturn(2.5);
		org.mockito.Mockito.when(plugin.step(org.mockito.ArgumentMatchers.any())).thenAnswer(i -> TestWorld.GUIDE.step(i.getArgument(0), TestWorld.DATA, true));
		org.mockito.Mockito.when(plugin.missing(org.mockito.ArgumentMatchers.any())).thenAnswer(i -> TestWorld.GUIDE.missing(i.getArgument(0), TestWorld.DATA));
		org.mockito.Mockito.when(plugin.getFinishedAt()).thenReturn(System.nanoTime());
		TravellingSailsmanConfig config = org.mockito.Mockito.mock(TravellingSailsmanConfig.class, org.mockito.Mockito.CALLS_REAL_METHODS);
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
	public void panel() throws Exception
	{
		SwingUtilities.invokeAndWait(RuneLiteLAF::setup);
		PlayerState p = TestWorld.maxed().level(63).boat(BoatSize.SLOOP).unsafe(Hazard.ICE.bit() | Hazard.CRYSTAL.bit())
			.completed(TestWorld.DATA.getCharts().stream().map(Chart::getId).filter(i -> i % 7 == 0 || i < 30).collect(Collectors.toSet())).build();
		Set<String> northAndWest = Set.of("Northern Ocean", "Western Ocean");
		Set<String> excluded = TestWorld.DATA.getRegions().entrySet().stream().filter(e -> northAndWest.contains(e.getKey())).flatMap(e -> e.getValue().keySet().stream()).collect(Collectors.toSet());
		excluded.add("Soul Bay");
		Filter f = TestWorld.everything().excludedRegions(excluded).build();
		Route r = route(p, f);
		Overview following = Overview.of(Overview.Status.FOLLOWING, p, f, TestWorld.DATA, r, 2.5, false, null, "Board your boat at Port Sarim", TestWorld.GUIDE, true);
		assertTrue(following.getXp() > 5000);
		assertEquals(r.charts(), following.getReady());
		System.out.println("everything: " + Overview.xp(route(TestWorld.maxed().build(), TestWorld.everything().build()), TestWorld.maxed().build(), TestWorld.DATA) + " XP");
		render(following, excluded, "panel-following");
		Set<String> done = Set.of("Bay of Sarim", "Catherby Bay", "Dusk's Maw", "Misty Sea", "Sunset Bay");
		PlayerState some = TestWorld.maxed().completed(TestWorld.DATA.getCharts().stream().filter(c -> done.contains(c.getGroup()) || c.getId() == 77).map(Chart::getId).collect(Collectors.toSet())).build();
		Set<String> none = TestWorld.DATA.getRegions().values().stream().flatMap(m -> m.keySet().stream()).collect(Collectors.toSet());
		render(Overview.of(Overview.Status.READY, some, TestWorld.everything().build(), TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true), none, "panel-tree", "Ardent Ocean", "Arrow Passage");
		Set<String> north = Set.copyOf(TestWorld.DATA.getRegions().get("Northern Ocean").keySet());
		Set<String> notNorth = none.stream().filter(x -> !north.contains(x) && !x.equals("The Storm Tempor") && !x.equals("Porth Gwenith")).collect(Collectors.toSet());
		Filter mixed = TestWorld.everything().excludedRegions(notNorth).build();
		render(Overview.of(Overview.Status.READY, TestWorld.maxed().unsafe(31).build(), mixed, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true), notNorth, "panel-upgrades", "+need");
		render(Overview.of(Overview.Status.READY, TestWorld.maxed().unsafe(31).gearKnown(false).boat(null).build(), mixed, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true), notNorth, "panel-unseen");
		PlayerState novice = TestWorld.maxed().level(30).finished(java.util.EnumSet.of(net.runelite.api.Quest.PANDEMONIUM)).conchAccess(false).unsafe(31).build();
		render(Overview.of(Overview.Status.READY, novice, TestWorld.everything().build(), TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true), Set.of(), "panel-locked");
		PlayerState skiff = TestWorld.maxed().boat(BoatSize.SKIFF).slot(2).dock(TestWorld.DATA.getDocks().get(1)).spare(new Boat(1, BoatSize.RAFT, Boat.CAPSIZED, Hazard.ALL)).build();
		Set<String> raftSeas = none.stream().filter(x -> !Set.of("Grandroot Bay", "Kannski Tides").contains(x)).collect(Collectors.toSet());
		Filter raftTrip = TestWorld.everything().excludedRegions(raftSeas).build();
		RoutePlanner planner = new RoutePlanner(TestWorld.MAP, TestWorld.DATA);
		List<Stop> order = planner.order(PlayerState.PORT_SARIM, TestWorld.stops(skiff, c -> raftTrip.check(c, skiff) == null), skiff, DrinkPolicy.SHORTCUT, true, false, 300, () -> false);
		render(Overview.of(Overview.Status.FOLLOWING, skiff, raftTrip, TestWorld.DATA, planner.build(PlayerState.PORT_SARIM, order, skiff), 2.5, false, null, null, TestWorld.GUIDE, true), raftSeas, "panel-switch");
		render(Overview.of(Overview.Status.LOGGED_OUT, null, f, TestWorld.DATA, Route.EMPTY, 2.5, false, null, null, TestWorld.GUIDE, true), Set.of(), "panel-logged-out");
	}

	private static void render(Overview o, Set<String> excluded, String name, String... open) throws Exception
	{
		List<String> opened = List.of(open);
		PanelActions actions = org.mockito.Mockito.mock(PanelActions.class);
		Selection[] selection = {new Selection(excluded, Set.of())};
		org.mockito.Mockito.when(actions.selection()).thenAnswer(i -> selection[0]);
		org.mockito.Mockito.doAnswer(i -> selection[0] = i.getArgument(0)).when(actions).select(org.mockito.ArgumentMatchers.any());
		org.mockito.Mockito.when(actions.excludedTypes()).thenReturn(excluded.isEmpty() ? Set.of() : Set.of(ChartType.GENERIC));
		BufferedImage[] out = new BufferedImage[1];
		SwingUtilities.invokeAndWait(() ->
		{
			TravellingSailsmanPanel panel = new TravellingSailsmanPanel(TestWorld.DATA, actions, id -> icon(id));
			panel.update(o);
			opened.stream().filter(row -> !row.equals("+need")).forEach(row -> press(panel, row));
			if (opened.contains("+need"))
			{
				java.awt.Component head = label(panel, "need an adamant keel");
				head.getMouseListeners()[head.getMouseListeners().length - 1].mousePressed(new java.awt.event.MouseEvent(head, 0, 0, 0, 1, 1, 1, false));
			}
			if (opened.contains("Arrow Passage"))
			{
				find(panel, "Banana Daiquiri").ifPresent(b -> ((javax.swing.JCheckBox) b).doClick());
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
		OUT.mkdirs();
		ImageIO.write(out[0], "png", new File(OUT, name + ".png"));
	}

	/** Opens the row with this name. */
	private static void press(java.awt.Container panel, String name)
	{
		java.awt.Container row = find(panel, name).get().getParent();
		java.awt.Component arrow = ((java.awt.BorderLayout) row.getLayout()).getLayoutComponent(java.awt.BorderLayout.WEST);
		for (java.awt.event.MouseListener l : arrow.getMouseListeners())
		{
			l.mousePressed(new java.awt.event.MouseEvent(arrow, 0, 0, 0, 1, 1, 1, false));
		}
	}

	private static java.awt.Component label(java.awt.Container in, String text)
	{
		for (java.awt.Component c : in.getComponents())
		{
			if (c instanceof javax.swing.JLabel && String.valueOf(((javax.swing.JLabel) c).getText()).contains(text))
			{
				return c;
			}
			java.awt.Component inside = c instanceof java.awt.Container ? label((java.awt.Container) c, text) : null;
			if (inside != null)
			{
				return inside;
			}
		}
		return null;
	}

	private static java.util.Optional<java.awt.Component> find(java.awt.Container in, String name)
	{
		for (java.awt.Component c : in.getComponents())
		{
			if (c instanceof javax.swing.JCheckBox && ((javax.swing.JCheckBox) c).getText().startsWith(name))
			{
				return java.util.Optional.of(c);
			}
			java.util.Optional<java.awt.Component> inside = c instanceof java.awt.Container ? find((java.awt.Container) c, name) : java.util.Optional.empty();
			if (inside.isPresent())
			{
				return inside;
			}
		}
		return java.util.Optional.empty();
	}

	private static BufferedImage icon(int id)
	{
		BufferedImage i = new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = i.createGraphics();
		g.setColor(Color.getHSBColor(id % 17 / 17f, 0.5f, 0.8f));
		g.fillOval(8, 6, 20, 20);
		return i;
	}

	private static void layout(java.awt.Container c)
	{
		c.doLayout();
		for (java.awt.Component child : c.getComponents())
		{
			if (child instanceof java.awt.Container)
			{
				layout((java.awt.Container) child);
			}
		}
	}
}
