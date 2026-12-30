package com.travellingsailsman;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.coords.WorldPoint;

/** Draws a route on a map, independent of the game client so it can be tested. */
class RouteMapPainter
{
	interface Projection
	{
		Point2D.Double project(WorldPoint p);
	}

	private static final int NUMBERED = 12;
	private static final Color SHADOW = new Color(0, 0, 0, 150);
	private static final Stroke CASING = new BasicStroke(4.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke LINE = new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke NEXT_CASING = new BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke NEXT_LINE = new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke JUMP = new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1, new float[]{3, 6}, 0);

	private BufferedImage drawn;
	private List<Object> drawnFor;

	/**
	 * Draws the route and finds the stop under the mouse. Hundreds of lines are too slow to draw every frame, so the
	 * picture is kept for as long as the map doesn't move.
	 *
	 * @param scale resolution of the screen, 2 on most high density displays
	 */
	int paint(Graphics2D g, Route route, Projection map, Rectangle view, int stops, Color next, Color later, java.awt.Point mouse, Font font, double scale)
	{
		int w = (int) Math.ceil(view.width * scale);
		int h = (int) Math.ceil(view.height * scale);
		// two points pin down the position and the zoom of the map
		List<Object> key = List.of(System.identityHashCode(route), new Rectangle(view), stops, next, later, scale,
			map.project(new WorldPoint(0, 0, 0)), map.project(new WorldPoint(4000, 4000, 0)));
		if (!key.equals(drawnFor))
		{
			if (drawn == null || drawn.getWidth() != w || drawn.getHeight() != h)
			{
				drawn = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
			}
			Graphics2D into = drawn.createGraphics();
			into.setComposite(AlphaComposite.Clear);
			into.fillRect(0, 0, w, h);
			into.setComposite(AlphaComposite.SrcOver);
			into.scale(scale, scale);
			into.translate(-view.x, -view.y);
			draw(into, route, map, view, stops, next, later, font);
			into.dispose();
			drawnFor = key;
		}
		g.drawImage(drawn, view.x, view.y, view.width, view.height, null);
		return hovered(route, map, stops, mouse);
	}

	void forget()
	{
		drawn = null;
		drawnFor = null;
	}

	/** @return the leg whose stop is under the mouse, or -1 */
	private static int hovered(Route route, Projection map, int stops, java.awt.Point mouse)
	{
		int hovered = -1;
		double closest = 12;
		for (int i = Math.min(stops, route.getLegs().size()) - 1; i >= 0; i--)
		{
			double d = map.project(route.getLegs().get(i).getStop().getTarget()).distance(mouse);
			if (d < closest)
			{
				closest = d;
				hovered = i;
			}
		}
		return hovered;
	}

	private static void draw(Graphics2D g, Route route, Projection map, Rectangle view, int stops, Color next, Color later, Font font)
	{
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		List<Route.Leg> legs = route.getLegs();
		int n = Math.min(stops, legs.size());
		Rectangle visible = new Rectangle(view);
		visible.grow(20, 20);

		// furthest legs first, so what comes next is always on top
		for (int i = n - 1; i >= 0; i--)
		{
			Route.Leg leg = legs.get(i);
			Path2D.Double line = line(leg.getPath(), map);
			Color c = i == 0 ? next : fade(later, i);
			if (line != null && line.intersects(visible) || line != null && i == 0)
			{
				g.setColor(new Color(0, 0, 0, i == 0 ? 170 : c.getAlpha() / 2));
				g.setStroke(i == 0 ? NEXT_CASING : CASING);
				g.draw(line);
				g.setColor(c);
				g.setStroke(i == 0 ? NEXT_LINE : LINE);
				g.draw(line);
			}
			if (leg.getStop().isJump() && i + 1 < n)
			{
				List<WorldPoint> jump = List.of(leg.getStop().getTarget(), leg.getStop().getEnd());
				Path2D.Double hop = line(jump, map);
				if (hop != null)
				{
					g.setColor(fade(leg.getStop().getChart().getType().getColor(), i));
					g.setStroke(JUMP);
					g.draw(hop);
				}
			}
		}

		for (int i = n - 1; i >= 0; i--)
		{
			Stop s = legs.get(i).getStop();
			Point2D.Double p = map.project(s.getTarget());
			if (i == 0 && !view.contains(p.x, p.y))
			{
				edgeMarker(g, p, view, next);
				continue;
			}
			if (!visible.contains(p.x, p.y))
			{
				continue;
			}
			double r = i == 0 ? 9 : i < NUMBERED ? 7.5 : 3.5;
			Color fill = s.getChart().getType().getColor();
			g.setColor(i == 0 ? next : SHADOW);
			g.fill(new Ellipse2D.Double(p.x - r - 1.5, p.y - r - 1.5, 2 * r + 3, 2 * r + 3));
			g.setColor(fill);
			g.fill(new Ellipse2D.Double(p.x - r, p.y - r, 2 * r, 2 * r));
			if (i < NUMBERED)
			{
				text(g, String.valueOf(i + 1), p.x, p.y, font);
			}
		}
	}

	private static Color fade(Color c, int i)
	{
		double strength = i < NUMBERED ? 0.95 : Math.max(0.35, 0.75 - i / 200.0);
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), (int) (c.getAlpha() * strength));
	}

	private static Path2D.Double line(List<WorldPoint> points, Projection map)
	{
		if (points.size() < 2)
		{
			return null;
		}
		Path2D.Double line = new Path2D.Double();
		for (int i = 0; i < points.size(); i++)
		{
			Point2D.Double p = map.project(points.get(i));
			if (i == 0)
			{
				line.moveTo(p.x, p.y);
			}
			else
			{
				line.lineTo(p.x, p.y);
			}
		}
		return line;
	}

	/** Shows which way the next stop is when it is off the visible part of the map. */
	private static void edgeMarker(Graphics2D g, Point2D.Double p, Rectangle view, Color color)
	{
		double cx = view.getCenterX();
		double cy = view.getCenterY();
		double dx = p.x - cx;
		double dy = p.y - cy;
		double scale = Math.min((view.width / 2.0 - 18) / Math.max(1e-6, Math.abs(dx)), (view.height / 2.0 - 18) / Math.max(1e-6, Math.abs(dy)));
		double angle = Math.atan2(dy, dx);
		Path2D.Double arrow = new Path2D.Double();
		double x = cx + dx * scale;
		double y = cy + dy * scale;
		arrow.moveTo(x + 12 * Math.cos(angle), y + 12 * Math.sin(angle));
		arrow.lineTo(x + 10 * Math.cos(angle + 2.4), y + 10 * Math.sin(angle + 2.4));
		arrow.lineTo(x + 10 * Math.cos(angle - 2.4), y + 10 * Math.sin(angle - 2.4));
		arrow.closePath();
		g.setStroke(CASING);
		g.setColor(SHADOW);
		g.draw(arrow);
		g.setColor(color);
		g.fill(arrow);
	}

	private static void text(Graphics2D g, String s, double x, double y, Font font)
	{
		g.setFont(font);
		FontMetrics m = g.getFontMetrics();
		g.setColor(Color.BLACK);
		g.drawString(s, (float) (x - m.stringWidth(s) / 2.0 + 0.5), (float) (y + m.getAscent() / 2.0 - 0.5));
	}

	static List<String> tooltip(Route route, int i, double speed, String step)
	{
		Stop s = route.getLegs().get(i).getStop();
		List<String> lines = new ArrayList<>();
		lines.add(i + 1 + ". " + s.getChart().getName());
		lines.add(s.getChart().describe());
		lines.add(step);
		if (s.getKind() == Stop.Kind.CHART && s.getChart().getDrink() != null)
		{
			lines.add(s.getChart().getDrink().getWarning());
		}
		double tiles = route.getLegs().subList(0, i + 1).stream().mapToDouble(Route.Leg::getTiles).sum();
		lines.add(s.getChart().getSea() + ", " + Overview.time(tiles, speed) + " away");
		return lines;
	}
}
