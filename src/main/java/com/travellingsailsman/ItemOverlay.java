package com.travellingsailsman;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import javax.inject.Inject;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

/** Highlights what to click in the inventory once you are at the stop. */
class ItemOverlay extends WidgetItemOverlay
{
	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;
	private final ItemManager items;

	@Inject
	ItemOverlay(TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config, ItemManager items)
	{
		this.plugin = plugin;
		this.config = config;
		this.items = items;
		showOnInterfaces(InterfaceID.INVENTORY);
	}

	@Override
	public void renderItemOverlay(Graphics2D g, int itemId, WidgetItem item)
	{
		if (!config.highlightItems() || !plugin.getItems().contains(itemId))
		{
			return;
		}
		Color color = config.nextColor();
		Rectangle at = item.getCanvasBounds();
		Composite before = g.getComposite();
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.25f));
		g.setColor(color);
		g.fillRoundRect(at.x, at.y, at.width, at.height, 6, 6);
		g.setComposite(before);
		BufferedImage outline = items.getItemOutline(itemId, item.getQuantity(), color);
		g.drawImage(outline, at.x, at.y, null);
	}
}
