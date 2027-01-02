package com.travellingsailsman;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.basic.BasicHTML;
import javax.swing.text.View;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.AsyncBufferedImage;

class TravellingSailsmanPanel extends PluginPanel
{
	private static final int ROWS = 25;
	/** What the borders leave of the side panel. */
	private static final int WIDTH = PANEL_WIDTH - 20;
	/** The same next to the icon and the skip button of a stop. */
	private static final int STOP_WIDTH = WIDTH - 72;
	private static final int INDENT = 14;
	private static final String DONE = "All charted";
	private static final Color GOLD = new Color(0xFFD21F);

	private ChartData data;
	private final PanelActions actions;
	private final IntFunction<BufferedImage> icons;

	private final JLabel boat = wrapping(WIDTH);
	private final Map<ChartType, JToggleButton> types = new EnumMap<>(ChartType.class);
	private final Map<String, JCheckBox> oceans = new HashMap<>();
	private final Map<String, JLabel> oceanCounts = new HashMap<>();
	private final Map<String, JCheckBox> groups = new HashMap<>();
	private final Map<String, JLabel> groupCounts = new HashMap<>();
	private final JPanel leftOut = column();
	private final JLabel ready = new JLabel();
	private final JButton plan = new JButton("Plan route");
	private boolean planning;
	/** How far the planning is, 0 while that isn't shown. */
	private int percent;
	private final JButton stop = new JButton("Stop");
	private final JLabel message = wrapping(WIDTH);
	private final JPanel stops = column();
	private final Map<Chart, JCheckBox> charts = new HashMap<>();
	private Set<Integer> done = Set.of();
	/** Boat upgrades that are opened. */
	private final Set<String> openNeeds = new HashSet<>();
	private Map<Integer, String> lockedCharts = Map.of();
	private Map<String, String> lockedRegions = Map.of();
	private Map<ChartType, String> lockedTypes = Map.of();
	private final Map<Integer, ImageIcon> smallIcons = new HashMap<>();
	private final Map<Mark, Icon> marks = new EnumMap<>(Mark.class);
	private final Map<JComponent, String> tooltips = new HashMap<>();

	TravellingSailsmanPanel(PanelActions actions, IntFunction<BufferedImage> icons)
	{
		this.actions = actions;
		this.icons = icons;
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
		plan.setFont(FontManager.getRunescapeBoldFont());
		plan.addActionListener(e -> actions.plan());
		stop.addActionListener(e -> actions.stop());
		ready.setForeground(Color.WHITE);
		show(ChartData.NONE);
	}

	/** Starts over with these charts. */
	final void show(ChartData data)
	{
		this.data = data;
		removeAll();
		List.of(types, oceans, oceanCounts, groups, groupCounts, charts, tooltips).forEach(Map::clear);

		JLabel title = new JLabel("Travelling Sailsman");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(Color.WHITE);
		add(left(title));
		add(left(boat));

		add(heading("What to chart"));
		JPanel grid = new JPanel(new GridLayout(2, 3, 4, 4));
		grid.setOpaque(false);
		for (ChartType t : ChartType.values())
		{
			grid.add(typeButton(t));
		}
		add(left(grid));

		add(heading("Where"));
		add(left(links()));
		for (String ocean : data.getRegions().keySet())
		{
			add(left(ocean(ocean)));
		}

		add(Box.createVerticalStrut(12));
		add(left(ready));
		add(left(leftOut));
		add(Box.createVerticalStrut(6));
		JPanel buttons = new JPanel(new BorderLayout(4, 0));
		buttons.setOpaque(false);
		buttons.add(plan, BorderLayout.CENTER);
		buttons.add(stop, BorderLayout.EAST);
		add(left(buttons));
		add(left(message));
		add(left(stops));
		showSelection();
	}

	// ---- building blocks ----

	private static JLabel small(String text)
	{
		JLabel l = new JLabel(text);
		l.setFont(FontManager.getRunescapeSmallFont());
		l.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		return l;
	}

	/** A label that wraps: Swing asks for the height of HTML as if it were on one line. */
	private static JLabel wrapping(int width)
	{
		JLabel l = new JLabel()
		{
			@Override
			public Dimension getPreferredSize()
			{
				View html = (View) getClientProperty(BasicHTML.propertyKey);
				if (html == null)
				{
					return super.getPreferredSize();
				}
				html.setSize(width, 0);
				return new Dimension(width + getInsets().left, (int) Math.ceil(html.getPreferredSpan(View.Y_AXIS)) + getInsets().top + getInsets().bottom);
			}

			@Override
			public Dimension getMinimumSize()
			{
				return getPreferredSize();
			}
		};
		l.setFont(FontManager.getRunescapeSmallFont());
		l.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		return l;
	}

	private static JPanel column()
	{
		JPanel p = new JPanel();
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		p.setOpaque(false);
		return p;
	}

	/** Full width and left aligned, which BoxLayout does not do by itself. */
	private static JComponent left(JComponent c)
	{
		c.setAlignmentX(Component.LEFT_ALIGNMENT);
		c.setMaximumSize(new Dimension(Integer.MAX_VALUE, c instanceof JLabel ? Integer.MAX_VALUE : c.getMaximumSize().height));
		return c;
	}

	private static JComponent heading(String text)
	{
		JLabel l = new JLabel(text);
		l.setFont(FontManager.getRunescapeBoldFont());
		l.setForeground(ColorScheme.BRAND_ORANGE);
		l.setBorder(BorderFactory.createEmptyBorder(12, 0, 4, 0));
		return left(l);
	}

	private static JLabel link(String text, String tooltip, Runnable action)
	{
		JLabel l = small("<html><u>" + text + "</u></html>");
		l.setToolTipText(tooltip);
		l.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
		l.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				action.run();
			}
		});
		return l;
	}

	private ImageIcon icon(int item, JComponent owner)
	{
		BufferedImage image = icons.apply(item);
		if (image instanceof AsyncBufferedImage)
		{
			((AsyncBufferedImage) image).onLoaded(owner::repaint);
		}
		return new ImageIcon(image);
	}

	private JToggleButton typeButton(ChartType type)
	{
		JToggleButton b = new JToggleButton(type.getLabel());
		b.setIcon(icon(type.getIcon(), b));
		b.setFont(FontManager.getRunescapeSmallFont());
		b.setVerticalTextPosition(SwingConstants.BOTTOM);
		b.setHorizontalTextPosition(SwingConstants.CENTER);
		b.setMargin(new java.awt.Insets(3, 0, 3, 0));
		b.setFocusPainted(false);
		b.addActionListener(e ->
		{
			// starts from the saved choice, because locked types look off without being turned off
			Set<ChartType> off = EnumSet.noneOf(ChartType.class);
			off.addAll(actions.excludedTypes());
			if (b.isSelected())
			{
				off.remove(type);
			}
			else
			{
				off.add(type);
			}
			actions.setTypes(off);
			showSelection();
		});
		types.put(type, b);
		return b;
	}

	private JPanel links()
	{
		JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
		p.setOpaque(false);
		p.add(link("All", "Chart everywhere", () -> select(new Selection(Set.of(), Set.of()))));
		p.add(Box.createHorizontalStrut(10));
		Set<String> every = new HashSet<>();
		data.getRegions().values().forEach(g -> every.addAll(g.keySet()));
		p.add(link("None", "Clear the selection, then pick the seas or charts you want", () -> select(new Selection(every, Set.of()))));
		p.setBorder(BorderFactory.createEmptyBorder(0, 2, 4, 0));
		return p;
	}

	private void select(Selection selection)
	{
		actions.select(selection);
		showSelection();
	}

	private JPanel ocean(String ocean)
	{
		Map<String, List<Chart>> seas = data.getRegions().get(ocean);
		JCheckBox box = box(ocean, FontManager.getRunescapeFont());
		tooltips.put(box, String.format("%,d bonus XP for completing all of it", data.xp(ocean)));
		box.addActionListener(e -> toggleSeas(seas.keySet(), box.isSelected()));
		oceans.put(ocean, box);
		JPanel list = column();
		list.setBorder(BorderFactory.createEmptyBorder(0, INDENT, 6, 0));
		seas.forEach((sea, charts) -> list.add(sea(sea, charts)));
		return branch(box, count(oceanCounts, ocean), "Show the seas in this ocean", list, () -> { });
	}

	private JPanel sea(String sea, List<Chart> charts)
	{
		JCheckBox box = box(sea, FontManager.getRunescapeSmallFont());
		int level = charts.stream().mapToInt(Chart::getLevel).max().orElse(1);
		tooltips.put(box, String.format("Completing it needs level %d and gives %,d bonus XP", level, data.xp(sea)));
		box.addActionListener(e -> toggleSeas(Set.of(sea), box.isSelected()));
		groups.put(sea, box);
		JPanel list = column();
		list.setBorder(BorderFactory.createEmptyBorder(0, INDENT, 4, 0));
		return branch(box, count(groupCounts, sea), "Show the charts in this sea", list, () ->
		{
			// hundreds of rows, so only the ones that are looked at
			if (list.getComponentCount() == 0)
			{
				charts.forEach(c -> list.add(chart(c)));
				showSelection();
			}
		});
	}

	private JPanel chart(Chart c)
	{
		JCheckBox box = box(c.getName(), FontManager.getRunescapeSmallFont());
		tooltips.put(box, c.describe() + ". Level " + c.getLevel() + ", " + c.getType().getXp() + " XP");
		box.addActionListener(e -> select(actions.selection().withChart(c, box.isSelected(), data)));
		charts.put(c, box);
		JLabel type = new JLabel();
		type.setToolTipText(c.getType().getLabel());
		type.setIcon(smallIcon(c.getType().getIcon()));
		return row(box, type);
	}

	/** A row that opens to show what is inside. */
	private JPanel branch(JCheckBox box, JLabel count, String tooltip, JPanel list, Runnable onOpen)
	{
		list.setVisible(false);
		JLabel arrow = small("+");
		arrow.setPreferredSize(new Dimension(12, 16));
		arrow.setHorizontalAlignment(SwingConstants.CENTER);
		JPanel head = row(box, count);
		head.add(arrow, BorderLayout.WEST);
		MouseAdapter expand = new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				onOpen.run();
				list.setVisible(!list.isVisible());
				arrow.setText(list.isVisible() ? "-" : "+");
				revalidate();
			}
		};
		for (JComponent c : new JComponent[]{arrow, count})
		{
			c.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
			c.setToolTipText(tooltip);
			c.addMouseListener(expand);
		}
		JPanel p = column();
		// not left(): that fixes the height, and rows are added later
		list.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.add(head);
		p.add(list);
		return p;
	}

	/** Shared between rows, because scaling is slow and the rows are made again on every change. */
	private ImageIcon smallIcon(int item)
	{
		return smallIcons.computeIfAbsent(item, id ->
		{
			BufferedImage image = icons.apply(id);
			ImageIcon icon = new ImageIcon(small(image));
			if (image instanceof AsyncBufferedImage)
			{
				((AsyncBufferedImage) image).onLoaded(() -> SwingUtilities.invokeLater(() ->
				{
					icon.setImage(small(image));
					repaint();
				}));
			}
			return icon;
		});
	}

	private static Image small(BufferedImage image)
	{
		return image.getScaledInstance(18, 16, Image.SCALE_SMOOTH);
	}

	private static JLabel count(Map<String, JLabel> into, String key)
	{
		JLabel l = small("");
		into.put(key, l);
		return l;
	}

	private static JCheckBox box(String text, Font font)
	{
		JCheckBox b = new JCheckBox(text);
		b.setFont(font);
		b.setOpaque(false);
		b.setFocusPainted(false);
		return b;
	}

	private static JPanel row(JComponent main, JComponent side)
	{
		JPanel p = new JPanel(new BorderLayout(2, 0));
		p.setOpaque(false);
		p.add(main, BorderLayout.CENTER);
		p.add(side, BorderLayout.EAST);
		p.setMaximumSize(new Dimension(Integer.MAX_VALUE, main.getPreferredSize().height));
		p.setAlignmentX(Component.LEFT_ALIGNMENT);
		return p;
	}

	private void toggleSeas(Set<String> seas, boolean on)
	{
		select(actions.selection().withSeas(seas, on, data));
	}

	/** Puts the ticks where they belong. What is done or locked can't be ticked; the saved choice stays as it was. */
	private void showSelection()
	{
		Selection selection = actions.selection();
		Set<ChartType> typesOff = actions.excludedTypes();
		charts.forEach((c, box) ->
		{
			String why = done.contains(c.getId()) ? "Already charted" : lockedCharts.get(c.getId());
			Mark mark = mark(why, done.contains(c.getId()));
			if (why == null && typesOff.contains(c.getType()))
			{
				why = c.getType().getLabel() + " are turned off above";
			}
			show(box, c.getName(), why, mark, selection.contains(c) ? 1 : 0, 1);
		});
		data.getRegions().forEach((ocean, seas) ->
		{
			int oceanPicked = 0;
			int oceanOpen = 0;
			int touched = 0;
			boolean oceanDone = true;
			for (Map.Entry<String, List<Chart>> sea : seas.entrySet())
			{
				List<Chart> todo = sea.getValue().stream().filter(c -> !done.contains(c.getId())).collect(Collectors.toList());
				List<Chart> open = todo.stream().filter(c -> !lockedCharts.containsKey(c.getId())).collect(Collectors.toList());
				int picked = (int) open.stream().filter(selection::contains).count();
				String why = todo.isEmpty() ? DONE : lockedRegions.get(sea.getKey());
				show(groups.get(sea.getKey()), sea.getKey(), why, mark(why, todo.isEmpty()), picked, open.size());
				oceanDone &= todo.isEmpty();
				oceanPicked += picked;
				oceanOpen += open.size();
				touched += picked > 0 ? 1 : 0;
			}
			String why = oceanDone ? DONE : oceanOpen == 0 ? "Locked: open it to see what each sea needs" : null;
			show(oceans.get(ocean), ocean, why, mark(why, oceanDone), oceanPicked, oceanOpen);
			if (oceanPicked > 0 && oceanPicked < oceanOpen)
			{
				oceans.get(ocean).setText(ocean + " (" + touched + ")");
			}
		});
		Set<ChartType> off = actions.excludedTypes();
		types.forEach((t, b) ->
		{
			boolean charted = data.getCharts().stream().allMatch(c -> c.getType() != t || done.contains(c.getId()));
			String locked = charted ? DONE : lockedTypes.get(t);
			Mark mark = mark(locked, charted);
			b.setEnabled(locked == null);
			b.setDisabledIcon(mark == null ? null : mark.over(b.getIcon()));
			disabledText(b, mark);
			b.setSelected(!off.contains(t) && locked == null);
			b.setToolTipText(locked != null ? locked : t.getLabel() + ": " + t.getXp() + " XP each. " + (b.isSelected() ? "Included" : "Left out"));
			b.setForeground(b.isSelected() ? Color.WHITE : ColorScheme.MEDIUM_GRAY_COLOR);
		});
	}

	private static Mark mark(String whyNot, boolean charted)
	{
		return whyNot == null ? null : charted ? Mark.CHARTED : Mark.LOCKED;
	}

	/** The look and feel ignores the foreground of what is disabled. */
	private static void disabledText(JComponent c, Mark mark)
	{
		// setting a style also resets the font
		Font font = c.getFont();
		c.putClientProperty("FlatLaf.style", mark == null ? null : "disabledText: " + mark.getTextColor());
		c.setFont(font);
	}

	private void show(JCheckBox box, String name, String whyNot, Mark mark, int picked, int open)
	{
		boolean some = whyNot == null && picked > 0;
		boolean all = some && picked == open;
		box.setEnabled(whyNot == null);
		Icon icon = mark == null ? null : marks.computeIfAbsent(mark, m ->
		{
			// takes the place of the box, so it has to be as large
			Icon normal = UIManager.getIcon("CheckBox.icon");
			return m.icon(normal.getIconWidth(), normal.getIconHeight());
		});
		box.setIcon(icon);
		box.setDisabledIcon(icon);
		disabledText(box, mark);
		box.setToolTipText(whyNot == null ? tooltips.get(box) : whyNot);
		box.setSelected(all);
		// partly selected: named in gold so it isn't mistaken for off
		box.setForeground(all ? Color.WHITE : some ? GOLD : ColorScheme.LIGHT_GRAY_COLOR);
		box.setText(some && !all ? name + " (" + picked + ")" : name);
	}

	// ---- content ----

	void update(Overview o)
	{
		lockedRegions = o.getLockedRegions();
		lockedTypes = o.getLockedTypes();
		lockedCharts = o.getLockedCharts();
		done = o.getPlayer() == null ? Set.of() : o.getPlayer().getCompleted();
		showSelection();
		PlayerState p = o.getPlayer();
		boat.setText(p == null ? "Log in to see your charts" : "<html>" + boatLine(p) + "</html>");
		for (Map.Entry<String, Map<String, List<Chart>>> ocean : data.getRegions().entrySet())
		{
			int done = 0;
			int total = 0;
			for (Map.Entry<String, List<Chart>> sea : ocean.getValue().entrySet())
			{
				int d = o.getDone().getOrDefault(sea.getKey(), 0);
				progress(groupCounts.get(sea.getKey()), d, sea.getValue().size());
				done += d;
				total += sea.getValue().size();
			}
			progress(oceanCounts.get(ocean.getKey()), done, total);
		}

		ready.setText(p == null ? "" : o.getReady() == 0 && !following(o) ? "Nothing left to chart here" : o.getReady() + (o.getReady() == 1 ? " chart" : " charts") + " to go");
		leftOut.removeAll();
		if (p != null)
		{
			boatNeeds(o, p);
		}

		planning = o.getStatus() == Overview.Status.PLANNING;
		boolean following = !o.getRoute().isEmpty();
		plan.setText(planning ? planningText() : !following ? "Plan route" : o.isOutdated() ? "Update route" : "Re-plan");
		plan.setEnabled(p != null && !planning && o.getReady() > 0);
		stop.setVisible(following);
		message.setText(o.getMessage() == null ? following && o.isOutdated() ? "<html>Your filters changed since this route</html>" : "" : "<html>" + o.getMessage() + "</html>");
		message.setForeground(NextStopOverlay.WARNING);

		stops.removeAll();
		if (following)
		{
			list(o);
		}
		revalidate();
		repaint();
	}

	/** Shows how far the planning is, for when it takes long. Starts again from 0 for every plan. */
	void planning(int percent)
	{
		this.percent = percent;
		if (planning)
		{
			plan.setText(planningText());
		}
	}

	private String planningText()
	{
		return percent == 0 ? "Planning..." : "Planning " + percent + "%";
	}

	/**
	 * What the boat still needs for charts that are picked. Charts waiting for a level or a quest aren't repeated here:
	 * they have a padlock in the list, with the reason.
	 */
	private void boatNeeds(Overview o, PlayerState p)
	{
		List<Chart> water = o.getLeftOut().getOrDefault(Filter.Reason.GEAR, List.of());
		List<Chart> size = o.getLeftOut().getOrDefault(Filter.Reason.BOAT, List.of());
		if (!p.isGearKnown())
		{
			if (!water.isEmpty())
			{
				JLabel l = wrapping(WIDTH);
				l.setText("<html>" + water.size() + " left out until I know your boat's upgrades. Board it once so I can check them.</html>");
				l.setForeground(GOLD);
				leftOut.add(left(l));
			}
			return;
		}
		for (Hazard h : Hazard.values())
		{
			Upgrade u = data.getUpgrades().get(h);
			if (u == null)
			{
				// still reading the game's files
				return;
			}
			need(u.getName(), h.getLabel() + ". " + u.how() + ".", water.stream().filter(c -> c.getHazard() == h).collect(Collectors.toList()));
		}
		for (BoatSize max : BoatSize.values())
		{
			need("a " + max.toString().toLowerCase() + (max == BoatSize.RAFT ? "" : " or smaller"), "Your boat is too big, and you have no smaller one that can get there. Shipwrights sell them.",
				size.stream().filter(c -> c.getMaxBoat() == max).collect(Collectors.toList()));
		}
	}

	/** One thing to get, which opens to show how and for which charts. */
	private void need(String what, String how, List<Chart> charts)
	{
		if (charts.isEmpty())
		{
			return;
		}
		if (leftOut.getComponentCount() == 0)
		{
			JLabel title = small("Left out, your boat can't get there:");
			title.setToolTipText("These charts are not in the count above and not in the route");
			title.setBorder(BorderFactory.createEmptyBorder(4, 0, 2, 0));
			leftOut.add(left(title));
		}
		boolean open = openNeeds.contains(what);
		JLabel head = small((open ? "-  " : "+  ") + charts.size() + (charts.size() == 1 ? " needs " : " need ") + what);
		head.setForeground(GOLD);
		head.setToolTipText("Show how, and which charts");
		head.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
		JLabel details = wrapping(WIDTH - INDENT);
		StringBuilder text = new StringBuilder("<html>").append(how);
		charts.forEach(c -> text.append("<br><span style='color:white'>").append(c.getName()).append("</span> (").append(c.getType().getLabel().toLowerCase()).append(")"));
		details.setText(text.append("</html>").toString());
		details.setBorder(BorderFactory.createEmptyBorder(2, INDENT, 6, 0));
		details.setVisible(open);
		head.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				boolean show = !details.isVisible();
				if (show)
				{
					openNeeds.add(what);
				}
				else
				{
					openNeeds.remove(what);
				}
				details.setVisible(show);
				head.setText((show ? "-" : "+") + head.getText().substring(1));
				revalidate();
			}
		});
		leftOut.add(left(head));
		leftOut.add(left(details));
	}

	private static String boatLine(PlayerState p)
	{
		if (!p.isGearKnown())
		{
			return "Board your boat once so I can see which seas it can handle";
		}
		StringBuilder missing = new StringBuilder();
		for (Hazard h : Hazard.values())
		{
			if ((p.getUnsafe() & h.bit()) != 0)
			{
				missing.append(missing.length() == 0 ? "" : ", ").append(h.getLabel().toLowerCase());
			}
		}
		return (p.getBoat() == null ? "Your boat" : p.getBoat().toString()) + (missing.length() == 0 ? ", ready for every sea" : ". Can't enter yet: " + missing);
	}

	private static void progress(JLabel label, int done, int total)
	{
		label.setText(done + "/" + total);
		label.setForeground(done == total ? ColorScheme.PROGRESS_COMPLETE_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
	}

	private static boolean following(Overview o)
	{
		return !o.getRoute().isEmpty();
	}

	private void list(Overview o)
	{
		Route route = o.getRoute();
		JLabel totals = wrapping(WIDTH);
		totals.setText(String.format("%s, %,.0f tiles, %,d XP", Overview.time(route.tiles(), o.getSpeed()), route.tiles(), o.getXp()));
		totals.setForeground(Color.WHITE);
		totals.setToolTipText("About how long you'll sail, how far, and the XP including completion bonuses");
		totals.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));
		stops.add(left(totals));
		if (o.getBoarding() != null)
		{
			JLabel board = wrapping(WIDTH);
			board.setText("<html>" + o.getBoarding() + "</html>");
			board.setForeground(GOLD);
			board.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
			stops.add(left(board));
		}
		tools(route, o.getGuide());
		List<Route.Leg> legs = route.getLegs();
		for (int i = 0; i < Math.min(ROWS, legs.size()); i++)
		{
			stops.add(stop(i, legs.get(i), o));
			stops.add(Box.createVerticalStrut(2));
		}
		if (legs.size() > ROWS)
		{
			stops.add(left(small("and " + (legs.size() - ROWS) + " more stops")));
		}
	}

	/** The tools the route takes that aren't with the player, or all of them while we can't tell. */
	private void tools(Route route, Guide guide)
	{
		Set<Tool> needed = Tool.neededFor(route.chartList().collect(Collectors.toSet()));
		if (needed.isEmpty())
		{
			return;
		}
		boolean unknown = guide.getInventory() == null;
		String list = needed.stream().filter(t -> unknown || guide.lacks(t)).map(Tool::getLabel).collect(Collectors.joining(", "));
		if (list.isEmpty())
		{
			return;
		}
		JLabel l = wrapping(WIDTH);
		l.setText("<html>" + (unknown ? "Bring: " : "Missing: ") + list + "</html>");
		if (!unknown)
		{
			l.setForeground(NextStopOverlay.WARNING);
			l.setToolTipText("Take them from the cargo hold of your boat");
		}
		l.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
		stops.add(left(l));
	}

	private JComponent stop(int i, Route.Leg leg, Overview o)
	{
		Stop s = leg.getStop();
		Chart c = s.getChart();
		JPanel p = new JPanel(new BorderLayout(6, 0));
		p.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, i == 0 ? GOLD : s.color()), BorderFactory.createEmptyBorder(i == 0 ? 4 : 2, 6, i == 0 ? 4 : 2, 6)));
		Drink drink = s.getKind() == Stop.Kind.CHART ? c.getDrink() : null;
		String name = i + 1 + ". " + s.title();
		JLabel image = new JLabel();
		JLabel label;
		if (i == 0)
		{
			image.setIcon(icon(s.icon(), image));
			label = wrapping(STOP_WIDTH);
			label.setText("<html><span style='color:white'>" + name + "</span><br>" + details(leg, drink, o.isShowAnswers()) + "</html>");
		}
		else
		{
			// one line; the rest is in the tooltip
			image.setIcon(smallIcon(s.icon()));
			label = small(name + part(s));
			label.setForeground(drink == null ? Color.WHITE : NextStopOverlay.WARNING);
		}
		p.add(image, BorderLayout.WEST);
		p.add(label, BorderLayout.CENTER);
		if (!s.isSwitch())
		{
			JLabel skip = small("x");
			skip.setToolTipText("Skip this chart. Tick it again under Where to put it back");
			skip.setVerticalAlignment(SwingConstants.TOP);
			skip.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
			skip.addMouseListener(new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent e)
				{
					select(actions.selection().withChart(c, false, data));
				}
			});
			p.add(skip, BorderLayout.EAST);
		}
		// the step already has the answer
		p.setToolTipText("<html>" + details(leg, drink, false) + "<br>" + o.getGuide().step(s, data, o.isShowAnswers()) + "</html>");
		p.setAlignmentX(Component.LEFT_ALIGNMENT);
		return p;
	}

	/** Where it is, how far, and what to watch out for. */
	private static String details(Route.Leg leg, Drink drink, boolean showAnswer)
	{
		Stop s = leg.getStop();
		Chart c = s.getChart();
		String step = step(s);
		return s.describe()
			+ (showAnswer && !s.isSwitch() && !c.getAnswer().isEmpty() ? "<br><span style='color:white'>Answer: " + c.getAnswer() + "</span>" : "")
			+ "<br>" + Math.round(leg.getTiles()) + " tiles" + (step == null ? "" : ", " + step)
			+ (drink == null ? "" : "<br><span style='color:#ffb347'>" + drink.getWarning() + "</span>");
	}

	/** Tells the stops of a weather chart apart. A duck is only ever one stop in the list. */
	private static String part(Stop s)
	{
		switch (s.getKind())
		{
			case COLLECT:
				return " (1/3)";
			case READING:
				return " (2/3)";
			case RETURN:
				return " (3/3)";
			default:
				return "";
		}
	}

	private static String step(Stop s)
	{
		switch (s.getKind())
		{
			case COLLECT:
				return "collect station";
			case READING:
				return "take reading";
			case RETURN:
				return "return station";
			case DUCK:
				return "release duck";
			case DUCK_END:
				return "meet duck";
			case SWITCH:
				return s.getSwap().getShipwright() == null ? "change boats" : "ask the shipwright for it";
			default:
				return s.getChart().onFoot() ? "on foot" : null;
		}
	}
}
