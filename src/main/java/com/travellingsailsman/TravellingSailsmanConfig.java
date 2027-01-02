package com.travellingsailsman;

import java.awt.Color;
import lombok.RequiredArgsConstructor;
import net.runelite.client.config.Alpha;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup(TravellingSailsmanConfig.GROUP)
public interface TravellingSailsmanConfig extends Config
{
	String GROUP = "travellingsailsman";
	String EXCLUDED_REGIONS = "excludedRegions";
	String EXCLUDED_TYPES = "excludedTypes";
	String SKIPPED = "skipped";

	@RequiredArgsConstructor
	enum Gear
	{
		AUTO("Detect"), YES("Have it"), NO("Don't have it");

		private final String label;

		@Override
		public String toString()
		{
			return label;
		}
	}

	@RequiredArgsConstructor
	enum Boat
	{
		AUTO("Detect"), RAFT("Raft"), SKIFF("Skiff"), SLOOP("Sloop");

		private final String label;

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigSection(name = "Planning", description = "What the route may include", position = 0)
	String planning = "planning";

	@ConfigItem(keyName = "teleportDrinks", name = "Teleport drinks", section = planning, position = 0,
		description = "Nine crate drinks teleport you and send your boat to a port.<br>Shortcuts: sample them where the free trip helps.<br>Save for the end: nothing interrupts your trip until everything else is done.")
	default DrinkPolicy teleportDrinks()
	{
		return DrinkPolicy.SHORTCUT;
	}

	@ConfigItem(keyName = "harmfulDrinks", name = "Include harmful drinks", section = planning, position = 1,
		description = "Drinks that hurt you, drain you, or spawn a monster")
	default boolean harmfulDrinks()
	{
		return true;
	}

	@ConfigItem(keyName = "carryStations", name = "Chart with weather station", section = planning, position = 2,
		description = "Visit other charts between collecting and returning a weather station.<br>Turn off to finish each weather chart in one go.")
	default boolean carryStations()
	{
		return true;
	}

	@Range(max = 20)
	@ConfigItem(keyName = "boost", name = "Sailing boost", section = planning, position = 3,
		description = "Include charts up to this many levels above yours")
	default int boost()
	{
		return 0;
	}

	@ConfigItem(keyName = "autoReplan", name = "Re-plan automatically", section = planning, position = 4,
		description = "Improve the route when you chart something out of order or end up somewhere else")
	default boolean autoReplan()
	{
		return true;
	}

	@ConfigItem(keyName = "avoidCreatures", name = "Avoid aggressive creatures", section = planning, position = 5,
		description = "Sail around krakens and sharks that can hurt your boat, unless there is no way around.<br>A better keel makes more of them harmless.")
	default boolean avoidCreatures()
	{
		return true;
	}

	@Range(min = 100, max = 1_000_000)
	@ConfigItem(keyName = "searchSteps", name = "Search steps per stop", section = planning, position = 6,
		description = "How long to look for a good route. More steps can find a slightly shorter one, but planning takes longer.")
	default int searchSteps()
	{
		return 20_000;
	}

	@ConfigSection(name = "Boat", description = "What your boat can handle", position = 1, closedByDefault = true)
	String boatSection = "boat";

	@ConfigItem(keyName = "boat", name = "Boat size", section = boatSection, position = 0, description = "Some charts can't be reached with a bigger boat")
	default Boat boat()
	{
		return Boat.AUTO;
	}

	@ConfigItem(keyName = "ice", name = "Eternal brazier", section = boatSection, position = 1, description = "Needed for icy seas")
	default Gear ice()
	{
		return Gear.AUTO;
	}

	@ConfigItem(keyName = "crystal", name = "Adamant keel or better", section = boatSection, position = 2, description = "Needed for crystal-flecked waters")
	default Gear crystal()
	{
		return Gear.AUTO;
	}

	@ConfigItem(keyName = "fetid", name = "Inoculation station", section = boatSection, position = 3, description = "Needed for fetid waters")
	default Gear fetid()
	{
		return Gear.AUTO;
	}

	@ConfigItem(keyName = "kelp", name = "Adamant helm or better", section = boatSection, position = 4, description = "Needed for tangled kelp")
	default Gear kelp()
	{
		return Gear.AUTO;
	}

	@ConfigItem(keyName = "storm", name = "Oak mast or better", section = boatSection, position = 5, description = "Needed for stormy seas")
	default Gear storm()
	{
		return Gear.AUTO;
	}

	@ConfigSection(name = "World map", description = "How the route is drawn on the world map", position = 2)
	String mapSection = "map";

	@ConfigItem(keyName = "showMap", name = "Show route", section = mapSection, position = 0, description = "Draw the route on the world map")
	default boolean showMap()
	{
		return true;
	}

	@Range(min = 1, max = 450)
	@ConfigItem(keyName = "mapStops", name = "Stops to show", section = mapSection, position = 1, description = "How far ahead to draw the route")
	default int mapStops()
	{
		return 450;
	}

	@Alpha
	@ConfigItem(keyName = "nextColor", name = "Next stop colour", section = mapSection, position = 2, description = "The line to your next stop, and the highlight on it")
	default Color nextColor()
	{
		return new Color(0xFFFFD21F, true);
	}

	@Alpha
	@ConfigItem(keyName = "routeColor", name = "Rest of route colour", section = mapSection, position = 3, description = "The line past all the stops after that")
	default Color routeColor()
	{
		return new Color(0xFFE8FBFF, true);
	}

	@ConfigSection(name = "While sailing", description = "Guidance in the game view", position = 3)
	String sceneSection = "scene";

	@ConfigItem(keyName = "showCourse", name = "Show course", section = sceneSection, position = 0,
		description = "Draw the line to sail in the game view. It has room for your boat, and only the turns it can make at its speed.<br>It has the colours of the line on the world map.")
	default boolean showCourse()
	{
		return true;
	}

	enum CourseStyle
	{
		SOLID, TRACER
	}

	@ConfigItem(keyName = "courseStyle", name = "Course style", section = sceneSection, position = 0,
		description = "Solid is a plain line. Tracer is a fainter one with lights running along it in the direction to sail.")
	default CourseStyle courseStyle()
	{
		return CourseStyle.SOLID;
	}

	@ConfigItem(keyName = "courseBehind", name = "Course behind things", section = sceneSection, position = 0,
		description = "Hide the parts of the course that are behind something, such as boats, creatures, rocks and land.<br>Can lower your frame rate a little.")
	default boolean courseBehind()
	{
		return false;
	}

	@ConfigItem(keyName = "courseMinimap", name = "Course on minimap", section = sceneSection, position = 0,
		description = "Draw the line to sail on the minimap, also when Show course is off")
	default boolean courseMinimap()
	{
		return true;
	}

	@ConfigItem(keyName = "highlight", name = "Highlight charts", section = sceneSection, position = 0,
		description = "Outline the objects and NPCs on your route, the gangplank when you have to leave your boat,<br>and the dialogue choice that starts a chart")
	default boolean highlight()
	{
		return true;
	}

	@Alpha
	@ConfigItem(keyName = "reachColor", name = "In reach colour", section = sceneSection, position = 0,
		description = "The area around a chart shows from where you can chart it.<br>It fills with this colour once you are inside.")
	default Color reachColor()
	{
		return new Color(0xFF4CD964, true);
	}

	@ConfigItem(keyName = "showDanger", name = "Show water to avoid", section = sceneSection, position = 0,
		description = "Shade the water that routes stay out of: seas your boat can't handle,<br>and where creatures live that can hurt it. Only while you are aboard.")
	default boolean showDanger()
	{
		return true;
	}

	@ConfigItem(keyName = "showCreatures", name = "Mark dangerous creatures", section = sceneSection, position = 0,
		description = "Outline the clickbox of krakens and sharks that attack and can hurt your boat")
	default boolean showCreatures()
	{
		return true;
	}

	@Alpha
	@ConfigItem(keyName = "dangerColor", name = "Danger colour", section = sceneSection, position = 0, description = "The water to avoid and dangerous creatures")
	default Color dangerColor()
	{
		return new Color(0xFFFF3B30, true);
	}

	@ConfigItem(keyName = "highlightItems", name = "Highlight items", section = sceneSection, position = 0,
		description = "Highlight what to click in your inventory when you reach a chart:<br>spyglass, duck, weather station, bottle or diving gear")
	default boolean highlightItems()
	{
		return true;
	}

	@ConfigItem(keyName = "showAnswers", name = "Show riddle answers", section = sceneSection, position = 0,
		description = "Tell you the answer to each mermaid's riddle. Turn off to work them out yourself.")
	default boolean showAnswers()
	{
		return true;
	}

	@ConfigItem(keyName = "infoBox", name = "Progress box", section = sceneSection, position = 1, description = "Show your current goal and how much of the plan is done")
	default boolean infoBox()
	{
		return true;
	}

	@ConfigItem(keyName = "hintArrow", name = "Hint arrow", section = sceneSection, position = 2, description = "Point the game's yellow arrow at the next stop, or at your boat while ashore")
	default boolean hintArrow()
	{
		return true;
	}

	@ConfigItem(keyName = "shortestPath", name = "Walk with Shortest Path", section = sceneSection, position = 4,
		description = "When you are ashore, let the Shortest Path plugin show the way to your boat, or to a chart on land once you docked for it, if you have it.<br>This replaces a path you set there yourself.")
	default boolean shortestPath()
	{
		return true;
	}

	@ConfigItem(keyName = EXCLUDED_REGIONS, name = "", description = "", hidden = true)
	default String excludedRegions()
	{
		return "";
	}

	@ConfigItem(keyName = EXCLUDED_TYPES, name = "", description = "", hidden = true)
	default String excludedTypes()
	{
		return "";
	}

	@ConfigItem(keyName = SKIPPED, name = "", description = "", hidden = true)
	default String skipped()
	{
		return "";
	}
}
