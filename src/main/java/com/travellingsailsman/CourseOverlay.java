package com.travellingsailsman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.util.ColorUtil;

/** Draws the line to sail in the game view, from the bow of the boat on past the next stops. */
class CourseOverlay extends Overlay
{
	private static final Stroke CASING = new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke LINE = new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke TRACER = new BasicStroke(4.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND);
	/** The line under a tracer is this much fainter. */
	private static final double DIM = 0.4;
	/** From one tracer to the next, and how long they are, in tiles. */
	private static final double APART = 30;
	private static final double TAIL = 8;
	/** Tiles per second. */
	private static final double SPEED = 30;
	/** The line is drawn in pieces this long, because what is near looks larger. In tiles. */
	private static final double PIECE = 1;
	/** How far past the next stop to draw, in tiles; the game doesn't show more of the sea than this. */
	private static final double AHEAD = 300;

	private final Client client;
	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;

	@Inject
	CourseOverlay(Client client, TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
		setPriority(PRIORITY_LOW);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		List<Route.Leg> legs = plugin.getRoute().getLegs();
		Pilot.Pose boat = plugin.boatAsDrawn();
		if (!config.showCourse() || boat == null || legs.isEmpty() || legs.get(0).getCourse() == null)
		{
			return null;
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		// counted from the end of the first leg, which stays where it is while the boat sails on
		List<Double> starts = new ArrayList<>();
		double start = -legs.get(0).getCourse().length();
		for (Route.Leg leg : legs)
		{
			if (start >= AHEAD || leg.getCourse() == null)
			{
				break;
			}
			starts.add(start);
			start += leg.getCourse().length();
		}
		// what comes first is drawn last, so it is on top
		for (int i = starts.size() - 1; i >= 0; i--)
		{
			Course course = legs.get(i).getCourse();
			double from = i > 0 ? 0 : course.along(boat.getX(), boat.getY()) + plugin.getHull().front();
			draw(g, course, from, starts.get(i), i == 0 ? config.nextColor() : config.routeColor());
		}
		return null;
	}

	private void draw(Graphics2D g, Course course, double from, double start, Color color)
	{
		boolean tracer = config.courseStyle() == TravellingSailsmanConfig.CourseStyle.TRACER;
		Path2D line = piece(course, from, course.length());
		g.setColor(ColorUtil.colorWithAlpha(Color.BLACK, color.getAlpha() * (tracer ? 60 : 120) / 255));
		g.setStroke(CASING);
		g.draw(line);
		g.setColor(tracer ? ColorUtil.colorWithAlpha(color, (int) (color.getAlpha() * DIM)) : color);
		g.setStroke(LINE);
		g.draw(line);
		if (!tracer)
		{
			return;
		}
		g.setStroke(TRACER);
		double first = now() / 1e9 * SPEED - start;
		first -= Math.floor((first - from) / APART) * APART;
		for (double head = first; head - TAIL < course.length(); head += APART)
		{
			for (int k = 0; k < TAIL; k++)
			{
				double a = Math.max(from, head - k - 1);
				double b = Math.min(course.length(), head - k);
				if (a < b)
				{
					g.setColor(ColorUtil.colorWithAlpha(color, (int) (color.getAlpha() * (1 - k / TAIL))));
					g.draw(piece(course, a, b));
				}
			}
		}
	}

	/** In nanoseconds; tests have their own clock. */
	long now()
	{
		// short enough to still be exact after the computer has been on for a year
		return System.nanoTime() % 3_600_000_000_000L;
	}

	/** The part of the line between two places along it, as far as it is in view. */
	private Path2D piece(Course course, double from, double to)
	{
		WorldView top = client.getTopLevelWorldView();
		Path2D.Double path = new Path2D.Double();
		boolean on = false;
		int pieces = Math.max(1, (int) Math.ceil((to - from) / PIECE));
		for (int i = 0; i <= pieces && from <= to; i++)
		{
			double[] p = course.point(from + (to - from) * i / pieces);
			LocalPoint at = GameView.local(client, p[0], p[1]);
			Point canvas = at == null ? null : GameView.onCanvas(client, top, at, 0);
			if (canvas == null)
			{
				on = false;
			}
			else if (on)
			{
				path.lineTo(canvas.getX(), canvas.getY());
			}
			else
			{
				path.moveTo(canvas.getX(), canvas.getY());
				on = true;
			}
		}
		return path;
	}
}
