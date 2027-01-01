package com.travellingsailsman;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import javax.inject.Inject;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.ProgressBarComponent;

/** Shows the current goal and how far along the plan is. */
class NextStopOverlay extends OverlayPanel
{
	static final Color WARNING = new Color(0xFFB347);

	private static final int WIDTH = 200;
	private static final long FINISHED_NANOS = 60_000_000_000L;

	private final TravellingSailsmanPlugin plugin;
	private final TravellingSailsmanConfig config;

	@Inject
	NextStopOverlay(TravellingSailsmanPlugin plugin, TravellingSailsmanConfig config)
	{
		super(plugin);
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.TOP_LEFT);
		panelComponent.setGap(new Point(0, 3));
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		Route route = plugin.getRoute();
		Progress progress = plugin.getProgress();
		if (!config.infoBox())
		{
			return null;
		}
		panelComponent.setPreferredSize(new Dimension(WIDTH, 0));
		if (route.isEmpty())
		{
			if (!progress.isFinished() || System.nanoTime() - plugin.getFinishedAt() > FINISHED_NANOS)
			{
				return null;
			}
			title("Plan complete!");
			bar(progress);
			return super.render(g);
		}

		Route.Leg leg = route.next();
		Stop stop = leg.getStop();
		Chart chart = stop.getChart();
		String boarding = plugin.getBoarding();
		if (boarding != null)
		{
			title(boarding);
			line("Then", stop.title());
		}
		else
		{
			title(stop.title());
			text(stop.describe(), Color.LIGHT_GRAY);
			text(plugin.step(stop), Color.WHITE);
			String missing = plugin.missing(stop);
			if (missing != null)
			{
				text(missing, WARNING);
			}
			if (stop.getKind() == Stop.Kind.CHART && chart.getDrink() != null)
			{
				text(chart.getDrink().getWarning(), WARNING);
			}
			if (!stop.isSwitch() && chart.getMaxBoat() != null && plugin.isBoatTooBig(chart))
			{
				text("Easier with a " + chart.getMaxBoat().toString().toLowerCase(), WARNING);
			}
			line("Distance", Math.round(leg.getTiles()) + " tiles");
			route.getLegs().stream().skip(1).map(Route.Leg::getStop).filter(s -> stop.isSwitch() || s.getChart() != chart).findFirst()
				.ifPresent(s -> line("Then", s.title()));
		}
		bar(progress);
		line("Sailing left", Overview.time(route.tiles(), plugin.getSpeed()));
		return super.render(g);
	}

	private void title(String text)
	{
		panelComponent.getChildren().add(LineComponent.builder().left(text).leftColor(config.nextColor()).leftFont(FontManager.getRunescapeBoldFont()).build());
	}

	private void text(String text, Color color)
	{
		panelComponent.getChildren().add(LineComponent.builder().left(text).leftColor(color).build());
	}

	private void line(String left, String right)
	{
		panelComponent.getChildren().add(LineComponent.builder().left(left).leftColor(Color.LIGHT_GRAY).right(right).build());
	}

	private void bar(Progress progress)
	{
		ProgressBarComponent bar = new ProgressBarComponent();
		bar.setMaximum(progress.getTotal());
		bar.setValue(progress.getDone());
		bar.setLabelDisplayMode(ProgressBarComponent.LabelDisplayMode.TEXT_ONLY);
		bar.setCenterLabel(progress.getDone() + " / " + progress.getTotal() + " charts");
		bar.setBackgroundColor(new Color(0, 0, 0, 110));
		panelComponent.getChildren().add(bar);
	}
}
