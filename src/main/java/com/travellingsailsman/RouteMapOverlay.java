package com.travellingsailsman;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Point2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.worldmap.WorldMap;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;

class RouteMapOverlay extends Overlay
{
	private final Client client;
	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;
	private final TooltipManager tooltips;
	private final RouteMapPainter painter = new RouteMapPainter();

	@Inject
	RouteMapOverlay(Client client, TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config, TooltipManager tooltips)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		this.tooltips = tooltips;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.MANUAL);
		setPriority(PRIORITY_LOW);
		drawAfterInterface(InterfaceID.WORLDMAP);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Route route = plugin.getRoute();
		Widget container = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		WorldMap worldMap = client.getWorldMap();
		if (!config.showMap() || route.isEmpty() || container == null || container.isHidden() || worldMap == null)
		{
			painter.forget();
			return null;
		}
		net.runelite.api.coords.WorldPoint sample = route.next().getStop().getTarget();
		if (!worldMap.getWorldMapData().surfaceContainsPosition(sample.getX(), sample.getY()))
		{
			return null;
		}
		Rectangle view = container.getBounds();
		double zoom = worldMap.getWorldMapZoom();
		Point centre = worldMap.getWorldMapPosition();
		// the game centres the map on whole tiles
		int wide = (int) Math.ceil(view.width / zoom);
		int high = (int) Math.ceil(view.height / zoom);
		double left = view.x - (centre.getX() - wide / 2) * zoom;
		double bottom = view.y + view.height + (centre.getY() - high / 2) * zoom;
		Point m = client.getMouseCanvasPosition();
		java.awt.Point mouse = new java.awt.Point(m.getX(), m.getY());

		Graphics2D g = (Graphics2D) graphics.create();
		Shape clip = visibleMap(view);
		g.clip(clip);
		int hovered = painter.paint(g, route, p -> new Point2D.Double(left + (p.getX() + 0.5) * zoom, bottom - (p.getY() + 0.5) * zoom),
			view, config.mapStops(), config.nextColor(), config.routeColor(), mouse, FontManager.getRunescapeSmallFont(), Math.max(1, graphics.getTransform().getScaleX()));
		g.dispose();
		if (hovered >= 0 && clip.contains(mouse) && !client.isMenuOpen())
		{
			tooltips.add(new Tooltip(String.join("</br>", RouteMapPainter.tooltip(route, hovered, plugin.getSpeed(), plugin.step(route.getLegs().get(hovered).getStop())))));
		}
		return null;
	}

	/** Leaves out the parts of the map that are covered by its own controls. */
	private Shape visibleMap(Rectangle view)
	{
		Area area = new Area(view);
		for (int id : new int[]{InterfaceID.Worldmap.OVERVIEW_CONTAINER, InterfaceID.Worldmap.MAPLIST_BOX_GRAPHIC0})
		{
			Widget w = client.getWidget(id);
			if (w != null && !w.isHidden())
			{
				area.subtract(new Area(w.getBounds()));
			}
		}
		return area.isRectangular() ? area.getBounds() : area;
	}
}
