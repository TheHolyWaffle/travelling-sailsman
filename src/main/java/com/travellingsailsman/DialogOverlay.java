package com.travellingsailsman;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Marks the dialogue choice that starts the chart. */
class DialogOverlay extends Overlay
{
	private final Client client;
	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;

	@Inject
	DialogOverlay(Client client, TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (!config.highlight() || plugin.getRoute().isEmpty())
		{
			return null;
		}
		Widget options = client.getWidget(InterfaceID.Chatmenu.OPTIONS);
		Widget[] choices = options == null || options.isHidden() ? null : options.getChildren();
		if (choices == null)
		{
			return null;
		}
		for (Widget w : choices)
		{
			if (w != null && isChoice(w.getText()))
			{
				Rectangle at = w.getBounds();
				Color c = config.nextColor();
				g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 70));
				g.fill(at);
				g.setColor(c);
				g.draw(at);
			}
		}
		return null;
	}

	static boolean isChoice(String text)
	{
		return Guide.ASK_TO_DIVE.equals(text) || Guide.ASK_TO_HELP.equals(text);
	}
}
