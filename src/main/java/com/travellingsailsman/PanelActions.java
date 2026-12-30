package com.travellingsailsman;

import java.util.Set;

/** What the panel can ask the plugin to do. Called on the Swing thread. */
interface PanelActions
{
	void plan();

	void stop();

	Selection selection();

	void select(Selection selection);

	Set<ChartType> excludedTypes();

	void setTypes(Set<ChartType> excluded);
}
