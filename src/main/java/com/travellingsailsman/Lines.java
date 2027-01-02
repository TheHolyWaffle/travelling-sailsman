package com.travellingsailsman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;

/** How lines are drawn on every map and in the game view. */
final class Lines
{
	private Lines()
	{
	}

	static Stroke round(float width)
	{
		return new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	}

	static void smooth(Graphics2D g)
	{
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
	}

	/** A line with a dark edge, so that it stands out from any background. */
	static void draw(Graphics2D g, Shape line, Stroke casing, int darkness, Stroke stroke, Color color)
	{
		g.setColor(new Color(0, 0, 0, darkness));
		g.setStroke(casing);
		g.draw(line);
		g.setColor(color);
		g.setStroke(stroke);
		g.draw(line);
	}
}
