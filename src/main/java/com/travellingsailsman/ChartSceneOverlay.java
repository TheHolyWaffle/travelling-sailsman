package com.travellingsailsman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.NPC;
import net.runelite.api.Point;
import net.runelite.api.TileObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;
import net.runelite.client.util.ColorUtil;

/** Highlights the charts on the route in the game view, with the area from which each can be charted, and the way off the boat when that comes first. */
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
		WorldView top = client.getTopLevelWorldView();
		if (top == null)
		{
			return null;
		}
		LocalPoint player = plugin.playerPosition();
		Map<Chart, Integer> numbers = new LinkedHashMap<>();
		List<Route.Leg> legs = route.getLegs();
		for (int i = 0; i < legs.size(); i++)
		{
			if (!legs.get(i).getStop().isSwitch())
			{
				numbers.putIfAbsent(legs.get(i).getStop().getChart(), i + 1);
			}
		}
		numbers.forEach((chart, number) ->
		{
			Reach reach = plugin.reach(chart);
			// once the duck swims, only its end point matters
			if (reach == null || chart == next.getChart() && next.getKind() == Stop.Kind.DUCK_END)
			{
				return;
			}
			boolean active = chart == next.getChart() && !next.isSpot();
			Color color = area(g, top, reach, player, active ? config.nextColor() : chart.getType().getColor());
			label(g, top, reach.getCenter(), chart, number, color);
			// the model itself has to be loaded
			GameObject object = plugin.getObjects().get(chart);
			if (object != null)
			{
				outlines.drawOutline(object, active ? 4 : 2, color, active ? 3 : 0);
			}
			NPC npc = plugin.getNpcs().get(chart);
			if (npc != null)
			{
				outlines.drawOutline(npc, active ? 4 : 2, color, active ? 3 : 0);
			}
		});
		TileObject gangplank = plugin.gangplank();
		if (gangplank != null)
		{
			outlines.drawOutline(gangplank, 4, config.nextColor(), 3);
		}
		// the calm spot and the duck's end point have no object of their own
		Reach spot = next.isSpot() ? Reach.of(client, next) : null;
		if (spot != null)
		{
			label(g, top, spot.getCenter(), next.getChart(), 1, area(g, top, spot, player, config.nextColor()));
		}
		return null;
	}

	/** Draws from where something can be charted, filled once the player is there. Returns the colour for the rest of the highlight. */
	private Color area(Graphics2D g, WorldView top, Reach reach, LocalPoint player, Color color)
	{
		boolean inside = reach.contains(player);
		Color shown = inside ? config.reachColor() : color;
		Path2D area = new Path2D.Double();
		int points = 0;
		for (LocalPoint p : reach.outline())
		{
			Point2D on = GameView.onCanvas(client, top, p, 0);
			// what is behind the camera can't be drawn
			if (on != null)
			{
				if (points++ == 0)
				{
					area.moveTo(on.getX(), on.getY());
				}
				else
				{
					area.lineTo(on.getX(), on.getY());
				}
			}
		}
		if (points > 2)
		{
			area.closePath();
			OverlayUtil.renderPolygon(g, area, shown, ColorUtil.colorWithAlpha(shown, inside ? 70 : 0), new BasicStroke(inside ? 3 : 1));
		}
		return shown;
	}

	private void label(Graphics2D g, WorldView top, LocalPoint at, Chart chart, int number, Color color)
	{
		String text = number + ". " + chart.getName();
		Point2D above = GameView.onCanvas(client, top, at, 180);
		if (above == null)
		{
			return;
		}
		int width = g.getFontMetrics().stringWidth(text);
		Point p = new Point((int) Math.round(above.getX()) - width / 2, (int) Math.round(above.getY()));
		OverlayUtil.renderTextLocation(g, p, text, color);
		BufferedImage icon = items.getImage(chart.getType().getIcon());
		g.drawImage(icon, p.getX() + width / 2 - icon.getWidth() / 2, p.getY() - icon.getHeight() - 12, null);
	}
}
