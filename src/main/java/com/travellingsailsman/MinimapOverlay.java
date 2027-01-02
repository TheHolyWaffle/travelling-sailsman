package com.travellingsailsman;

import com.google.common.collect.ImmutableMap;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.CameraFocusableEntity;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.SpriteID;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.util.ColorUtil;

/** Draws the line to sail on the minimap. */
class MinimapOverlay extends Overlay
{
	private static final Stroke CASING = new BasicStroke(3.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke LINE = new BasicStroke(1.75f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	/** How far past the next stop to draw, in tiles; zoomed out, the minimap doesn't show more than this. */
	private static final double AHEAD = 100;
	/** The minimap in each layout of the game, and the picture of which part of it can be seen. */
	private static final Map<Integer, Integer> MASKS = ImmutableMap.of(
		InterfaceID.Toplevel.MINIMAP, SpriteID.FIXED_MODE_MINIMAP_ALPHA_MASK,
		InterfaceID.ToplevelOsrsStretch.MINIMAP, SpriteID.RESIZEABLE_MODE_MINIMAP_ALPHA_MASK,
		InterfaceID.ToplevelPreEoc.MINIMAP, SpriteID.RESIZEABLE_MODE_MINIMAP_ALPHA_MASK);

	private final Client client;
	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;
	private final SpriteManager sprites;
	/** The part that can be seen, around its middle, by mask. */
	private final Map<Integer, Shape> shapes = new HashMap<>();

	@Inject
	MinimapOverlay(Client client, TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config, SpriteManager sprites)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		this.sprites = sprites;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setPriority(PRIORITY_LOW);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.courseMinimap())
		{
			return null;
		}
		List<Route.Leg> legs = plugin.getRoute().laid(AHEAD);
		Pilot.Pose boat = plugin.boatAsDrawn();
		WorldView top = client.getTopLevelWorldView();
		LocalPoint middle = middle(top);
		if (legs.isEmpty() || boat == null || middle == null || top.isInstance())
		{
			return null;
		}
		for (Map.Entry<Integer, Integer> e : MASKS.entrySet())
		{
			Widget map = client.getWidget(e.getKey());
			if (map != null && !map.isHidden())
			{
				Graphics2D g = (Graphics2D) graphics.create();
				Point at = map.getCanvasLocation();
				g.translate(at.getX() + map.getWidth() / 2, at.getY() + map.getHeight() / 2);
				g.clip(shape(e.getValue(), map));
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
				draw(g, legs, boat, turned(top, middle));
				g.dispose();
				break;
			}
		}
		return null;
	}

	private void draw(Graphics2D g, List<Route.Leg> legs, Pilot.Pose boat, AffineTransform onMap)
	{
		// what comes first is drawn last, so it is on top
		for (int i = legs.size() - 1; i >= 0; i--)
		{
			Course course = legs.get(i).getCourse();
			double from = i > 0 ? 0 : course.bow(boat, plugin.getHull());
			if (from >= course.length())
			{
				continue;
			}
			Shape line = onMap.createTransformedShape(course.after(from).shape());
			Color color = i == 0 ? config.nextColor() : config.routeColor();
			g.setColor(ColorUtil.colorWithAlpha(Color.BLACK, color.getAlpha() * 120 / 255));
			g.setStroke(CASING);
			g.draw(line);
			g.setColor(color);
			g.setStroke(LINE);
			g.draw(line);
		}
	}

	/** What the minimap is centred on, or null when unknown. */
	private LocalPoint middle(WorldView top)
	{
		CameraFocusableEntity focus = client.getCameraFocusEntity();
		LocalPoint at = focus == null || top == null ? null : focus.getCameraFocus();
		if (at == null || focus.getWorldView() == null || at.getWorldView() == WorldView.TOPLEVEL)
		{
			return at;
		}
		WorldEntity boat = top.worldEntities().byIndex(focus.getWorldView().getId());
		return boat == null ? null : boat.transformToMainWorld(at);
	}

	/**
	 * From the world map, in tiles, to pixels from the middle of the minimap. Like {@link Perspective#localToMinimap}, but
	 * that rounds to whole pixels, which puts bends in a line that is straight.
	 */
	private AffineTransform turned(WorldView top, LocalPoint middle)
	{
		double zoom = client.getMinimapZoom();
		double yaw = client.getCameraYawTarget() * Perspective.UNIT14;
		double sin = Math.sin(yaw) * zoom;
		double cos = Math.cos(yaw) * zoom;
		AffineTransform onMap = new AffineTransform(cos, sin, sin, -cos, 0, 0);
		onMap.translate(-top.getBaseX() - (double) middle.getX() / Perspective.LOCAL_TILE_SIZE, -top.getBaseY() - (double) middle.getY() / Perspective.LOCAL_TILE_SIZE);
		return onMap;
	}

	private Shape shape(int mask, Widget map)
	{
		Shape known = shapes.get(mask);
		if (known != null)
		{
			return known;
		}
		BufferedImage sprite = sprites.getSprite(mask, 0);
		if (sprite == null)
		{
			// not downloaded yet
			return new Ellipse2D.Double(-map.getWidth() / 2.0, -map.getHeight() / 2.0, map.getWidth(), map.getHeight());
		}
		Shape shape = opening(sprite);
		shapes.put(mask, shape);
		return shape;
	}

	/** The part of a mask that is see-through, which is one stretch in every row. */
	private static Shape opening(BufferedImage mask)
	{
		int width = mask.getWidth();
		int height = mask.getHeight();
		Path2D opening = new Path2D.Double();
		for (int row = 0; row < height; row++)
		{
			int from = 0;
			int to = width;
			while (from < width && mask.getRGB(from, row) != 0)
			{
				from++;
			}
			while (to > from && mask.getRGB(to - 1, row) != 0)
			{
				to--;
			}
			opening.append(new Rectangle(from - width / 2, row - height / 2, to - from, 1), false);
		}
		return new Area(opening);
	}
}
