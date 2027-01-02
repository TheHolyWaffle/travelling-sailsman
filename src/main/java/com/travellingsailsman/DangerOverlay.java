package com.travellingsailsman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.util.ColorUtil;

/** Shows the water that routes stay out of, and the sea creatures that attack and can hurt the boat. */
class DangerOverlay extends Overlay
{
	private static final int FILL_ALPHA = 45;

	private final Client client;
	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;

	@Inject
	DangerOverlay(Client client, TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		WorldView top = client.getTopLevelWorldView();
		if (!plugin.isAboard() || top == null)
		{
			return null;
		}
		if (config.showDanger())
		{
			water(g, top);
		}
		if (config.showCreatures())
		{
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setStroke(new BasicStroke(2));
			g.setColor(config.dangerColor());
			for (NPC n : top.npcs())
			{
				// a defeated one has another id
				Shape clickbox = plugin.canHurt(n.getId()) ? clickbox(n, top) : null;
				if (clickbox != null)
				{
					g.draw(clickbox);
				}
			}
		}
		return null;
	}

	/** In the same squares as the route is planned with. */
	private void water(Graphics2D g, WorldView top)
	{
		int cell = SeaMap.CELL;
		int beyond = GameView.beyond(client);
		int cols = (top.getSizeX() + 2 * beyond) / cell;
		int rows = (top.getSizeY() + 2 * beyond) / cell;
		int x0 = Math.floorDiv(top.getBaseX() - beyond, cell) * cell;
		int y0 = Math.floorDiv(top.getBaseY() - beyond, cell) * cell;
		// with a border of one more, to compare each square with the ones around it
		boolean[][] danger = new boolean[cols + 2][rows + 2];
		for (int x = 0; x < cols + 2; x++)
		{
			for (int y = 0; y < rows + 2; y++)
			{
				danger[x][y] = plugin.isAvoided(x0 + (x - 1) * cell, y0 + (y - 1) * cell);
			}
		}
		Point2D[][] corners = new Point2D[cols + 1][rows + 1];
		for (int x = 0; x <= cols; x++)
		{
			for (int y = 0; y <= rows; y++)
			{
				if (danger[x][y] || danger[x + 1][y] || danger[x][y + 1] || danger[x + 1][y + 1])
				{
					corners[x][y] = GameView.onCanvas(client, top, new LocalPoint((x0 + x * cell - top.getBaseX()) * Perspective.LOCAL_TILE_SIZE,
						(y0 + y * cell - top.getBaseY()) * Perspective.LOCAL_TILE_SIZE, top), 0);
				}
			}
		}
		Path2D area = new Path2D.Float(Path2D.WIND_NON_ZERO);
		Path2D border = new Path2D.Float();
		for (int x = 0; x < cols; x++)
		{
			// where the squares on top of each other started
			int start = -1;
			for (int y = 0; y <= rows; y++)
			{
				// what is behind the camera can't be drawn
				boolean shown = y < rows && danger[x + 1][y + 1]
					&& corners[x][y] != null && corners[x + 1][y] != null && corners[x + 1][y + 1] != null && corners[x][y + 1] != null;
				if (!shown)
				{
					if (start >= 0)
					{
						strip(area, corners, x, start, y);
						start = -1;
					}
					continue;
				}
				start = start < 0 ? y : start;
				Point2D a = corners[x][y];
				Point2D b = corners[x + 1][y];
				Point2D c = corners[x + 1][y + 1];
				Point2D d = corners[x][y + 1];
				edge(border, a, b, danger[x + 1][y]);
				edge(border, b, c, danger[x + 2][y + 1]);
				edge(border, c, d, danger[x + 1][y + 2]);
				edge(border, d, a, danger[x][y + 1]);
			}
		}
		Color color = config.dangerColor();
		g.setColor(ColorUtil.colorWithAlpha(color, Math.min(FILL_ALPHA, color.getAlpha())));
		g.fill(area);
		g.setColor(color);
		g.setStroke(new BasicStroke(1));
		g.draw(border);
	}

	/** Squares on top of each other as one shape, which is much faster to fill. With all their corners, as those don't lie exactly on a line. */
	private static void strip(Path2D area, Point2D[][] corners, int x, int from, int to)
	{
		area.moveTo(corners[x][from].getX(), corners[x][from].getY());
		for (int y = from; y <= to; y++)
		{
			area.lineTo(corners[x + 1][y].getX(), corners[x + 1][y].getY());
		}
		for (int y = to; y > from; y--)
		{
			area.lineTo(corners[x][y].getX(), corners[x][y].getY());
		}
		area.closePath();
	}

	private static void edge(Path2D border, Point2D from, Point2D to, boolean inside)
	{
		if (!inside)
		{
			border.moveTo(from.getX(), from.getY());
			border.lineTo(to.getX(), to.getY());
		}
	}

	private Shape clickbox(NPC n, WorldView top)
	{
		Model model = n.getModel();
		LocalPoint at = n.getLocalLocation();
		if (model == null || at == null || n.getComposition() == null)
		{
			return null;
		}
		int height = Perspective.getFootprintTileHeight(client, at, top.getPlane(), n.getComposition().getSize());
		return Perspective.getClickbox(client, top, model, n.getCurrentOrientation(), at.getX(), at.getY(), height);
	}
}
