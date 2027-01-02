package com.travellingsailsman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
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
	private final SeaLayer layer;

	@Inject
	CourseOverlay(Client client, TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config, SeaLayer layer)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		this.layer = layer;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
		setPriority(PRIORITY_LOW);
	}

	@Override
	public Dimension render(Graphics2D screen)
	{
		boolean behind = config.courseBehind();
		if (!behind)
		{
			layer.release();
		}
		List<Route.Leg> legs = plugin.getRoute().laid(AHEAD);
		Pilot.Pose boat = plugin.boatAsDrawn();
		if (!config.showCourse() || boat == null || legs.isEmpty())
		{
			return null;
		}
		Graphics2D g = behind ? layer.start() : screen;
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		// counted from the end of the first leg, which stays where it is while the boat sails on
		double start = legs.stream().skip(1).mapToDouble(l -> l.getCourse().length()).sum();
		// what comes first is drawn last, so it is on top
		for (int i = legs.size() - 1; i >= 0; i--)
		{
			Course course = legs.get(i).getCourse();
			start -= course.length();
			double from = i > 0 ? 0 : course.bow(boat, plugin.getHull());
			Path2D line = piece(course, from, course.length());
			if (behind)
			{
				layer.add(course, from, line);
			}
			draw(g, course, line, from, start, i == 0 ? config.nextColor() : config.routeColor());
		}
		if (behind)
		{
			g.dispose();
			layer.show(screen);
		}
		return null;
	}

	private void draw(Graphics2D g, Course course, Path2D line, double from, double start, Color color)
	{
		boolean tracer = config.courseStyle() == TravellingSailsmanConfig.CourseStyle.TRACER;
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

	/** Frees the memory it takes to hide parts of the line. */
	void release()
	{
		layer.release();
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
		Path2D.Double path = new Path2D.Double();
		boolean on = false;
		int pieces = Math.max(1, (int) Math.ceil((to - from) / PIECE));
		for (int i = 0; i <= pieces && from <= to; i++)
		{
			double[] p = course.point(from + (to - from) * i / pieces);
			Point2D canvas = GameView.onCanvas(client, p[0], p[1]);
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
