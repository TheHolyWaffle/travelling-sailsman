package com.travellingsailsman;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import javax.swing.Icon;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.client.ui.ColorScheme;

/** Why something can't be picked, drawn as a tick or a padlock. */
@Getter
@RequiredArgsConstructor
enum Mark
{
	CHARTED(ColorScheme.PROGRESS_COMPLETE_COLOR, "#4fa34f"),
	LOCKED(new Color(0xFF981F), "#a08560");

	private static final int SIZE = 12;

	private final Color color;
	/** For the name next to it: softer than the mark. */
	private final String textColor;

	/** The mark in the middle of an icon of this size. */
	Icon icon(int width, int height)
	{
		return new Icon()
		{
			@Override
			public int getIconWidth()
			{
				return width;
			}

			@Override
			public int getIconHeight()
			{
				return height;
			}

			@Override
			public void paintIcon(Component c, Graphics g, int x, int y)
			{
				paint(g, x + (width - SIZE) / 2, y + (height - SIZE) / 2);
			}
		};
	}

	/** This icon faded, with the mark in its corner. */
	Icon over(Icon icon)
	{
		return new Icon()
		{
			@Override
			public int getIconWidth()
			{
				return icon.getIconWidth();
			}

			@Override
			public int getIconHeight()
			{
				return icon.getIconHeight();
			}

			@Override
			public void paintIcon(Component c, Graphics g, int x, int y)
			{
				Graphics2D faded = (Graphics2D) g.create();
				faded.setComposite(AlphaComposite.SrcOver.derive(0.4f));
				icon.paintIcon(c, faded, x, y);
				faded.dispose();
				paint(g, x + getIconWidth() - SIZE, y + getIconHeight() - SIZE);
			}
		};
	}

	private void paint(Graphics graphics, int x, int y)
	{
		Graphics2D g = (Graphics2D) graphics.create();
		g.translate(x, y);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.setColor(color);
		if (this == CHARTED)
		{
			Path2D tick = new Path2D.Double();
			tick.moveTo(1.5, 6.5);
			tick.lineTo(4.5, 9.5);
			tick.lineTo(10.5, 2.5);
			g.setStroke(new BasicStroke(2));
			g.draw(tick);
		}
		else
		{
			g.fill(new Rectangle2D.Double(1.5, 5.5, 9, 6));
			g.setStroke(new BasicStroke(1.6f));
			g.draw(new Arc2D.Double(3.3, 1.2, 5.4, 8, 0, 180, Arc2D.OPEN));
		}
		g.dispose();
	}
}
