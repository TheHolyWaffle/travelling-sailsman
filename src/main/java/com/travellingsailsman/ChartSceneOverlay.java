package com.travellingsailsman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;

/** Highlights the charts on the route in the game view, with the area from which each can be charted. */
class ChartSceneOverlay extends Overlay
{
	private final Client client;
	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;
	private final ItemManager items;
	private final ModelOutlineRenderer outlines;

	@Inject
	ChartSceneOverlay(Client client, TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config, ItemManager items, ModelOutlineRenderer outlines)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		this.items = items;
		this.outlines = outlines;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		Route route = plugin.getRoute();
		if (!config.highlight() || route.isEmpty())
		{
			return null;
		}
		Stop next = route.next().getStop();
		if (plugin.getObjects().isEmpty() && plugin.getNpcs().isEmpty() && !next.isSpot())
		{
			return null;
		}
		LocalPoint player = plugin.playerPosition();
		Map<Chart, Integer> numbers = new HashMap<>();
		List<Route.Leg> legs = route.getLegs();
		for (int i = 0; i < legs.size(); i++)
		{
			numbers.putIfAbsent(legs.get(i).getStop().getChart(), i + 1);
		}
		for (Map.Entry<GameObject, Chart> e : plugin.getObjects().entrySet())
		{
			Integer number = numbers.get(e.getValue());
			// once the duck swims, only its end point matters
			if (number == null || e.getValue() == next.getChart() && next.getKind() == Stop.Kind.DUCK_END)
			{
				continue;
			}
			boolean active = e.getValue() == next.getChart();
			Color color = active ? config.nextColor() : e.getValue().getType().getColor();
			GameObject object = e.getKey();
			color = area(g, Reach.of(object, e.getValue()), player, color);
			outlines.drawOutline(object, active ? 4 : 2, color, active ? 3 : 0);
			label(g, object.getLocalLocation(), e.getValue(), number, color);
		}
		for (Map.Entry<NPC, Chart> e : plugin.getNpcs().entrySet())
		{
			Integer number = numbers.get(e.getValue());
			if (number == null)
			{
				continue;
			}
			boolean active = e.getValue() == next.getChart() && next.getKind() != Stop.Kind.READING;
			Color color = active ? config.nextColor() : e.getValue().getType().getColor();
			color = area(g, Reach.of(e.getKey(), e.getValue()), player, color);
			outlines.drawOutline(e.getKey(), active ? 4 : 2, color, active ? 3 : 0);
			label(g, e.getKey().getLocalLocation(), e.getValue(), number, color);
		}
		// the calm spot and the duck's end point have no object of their own
		if (next.isSpot())
		{
			LocalPoint spot = LocalPoint.fromWorld(client.getTopLevelWorldView(), next.getTarget());
			if (spot != null)
			{
				Color color = area(g, Reach.of(spot, next), player, config.nextColor());
				label(g, spot, next.getChart(), 1, color);
			}
		}
		return null;
	}

	/** Draws from where something can be charted, filled once the player is there. Returns the colour for the rest of the highlight. */
	private Color area(Graphics2D g, Reach reach, LocalPoint player, Color color)
	{
		boolean inside = reach.contains(player);
		Color shown = inside ? config.reachColor() : color;
		Polygon area = new Polygon();
		for (LocalPoint p : reach.outline())
		{
			Point on = Perspective.localToCanvas(client, p, client.getTopLevelWorldView().getPlane());
			// what is behind the camera can't be drawn
			if (on != null)
			{
				area.addPoint(on.getX(), on.getY());
			}
		}
		if (area.npoints > 2)
		{
			OverlayUtil.renderPolygon(g, area, shown, new Color(shown.getRed(), shown.getGreen(), shown.getBlue(), inside ? 70 : 0), new BasicStroke(inside ? 3 : 1));
		}
		return shown;
	}

	private void label(Graphics2D g, LocalPoint at, Chart chart, int number, Color color)
	{
		String text = number + ". " + chart.getName();
		Point p = at == null ? null : Perspective.getCanvasTextLocation(client, g, at, text, 180);
		if (p == null)
		{
			return;
		}
		OverlayUtil.renderTextLocation(g, p, text, color);
		BufferedImage icon = items.getImage(chart.getType().getIcon());
		int width = g.getFontMetrics().stringWidth(text);
		g.drawImage(icon, p.getX() + width / 2 - icon.getWidth() / 2, p.getY() - icon.getHeight() - 12, null);
	}
}
