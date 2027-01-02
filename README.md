# Travelling Sailsman

A sea charting route planner for RuneLite. It plans your whole trip past the sea charts you still need as one efficient route, and guides you along it.

## Why a route, and not the nearest chart?

Always sailing to the nearest chart feels efficient, but it leaves stray charts behind that you have to come back for. This plugin looks at every chart you picked at once and works out a good order for all of them. It also won't sail right past a chart to come back for it later, unless that saves a real detour.

- **Less sailing.** For all 358 charts, the planned route is 20 to 26% shorter than going to the nearest chart each time. That was simulated from three starting points with a boat that can sail everywhere; your own trip will differ.
- **Real sailing distances.** Routes go around land and around seas your boat can't handle, not in a straight line.
- **Teleports are part of the plan.** Some crate drinks send your boat to a port. The route uses them where the free trip saves sailing.
- **Your trip, your choice.** Plan everything, one ocean, only the ducks, or a handful of charts.
- **From the dock to the last chart.** It tells you where to board, what to bring, and what to do at each stop.

## How to use it

1. Open the side panel and pick **what** to chart (oddities, spyglass, crates, ducks, diving, weather) and **where**: whole oceans, seas inside them, or single charts. Press **+** to open an ocean or a sea.
   What you've finished has a green tick. What you can't do yet has a padlock; hover to see what it needs.
2. Press **Plan route**. If you're ashore, it tells you where to board your boat.
3. Follow the line, in the game view or on the world map. The way to your next stop is bright, and the next twelve stops are numbered. In the game view the oddities, crates and trolls on your route are outlined. When you arrive, so is the item to click in your inventory: the spyglass, the duck, the weather station, the bottle from the crate or your diving gear. When you have to leave your boat, for a chart on land or to change boats, the gangplank is outlined.

The route updates as you chart. Do something out of order and the rest is planned again.

## It tells you what to do

A box on screen shows the current step in plain words, where the chart is, and how far along you are. That includes the answers to the mermaids' riddles (you can turn those off), a warning when you've left a tool behind, and the dialogue choice to pick.

## What it takes into account

- **Crate drinks that teleport you.** Nine drinks send your boat to a port. By default they are used as shortcuts, sampled where the free trip helps. You can also save them for the end or leave them out.
- **Weather charts.** Collecting the station, taking the reading and handing it in are separate stops, so other charts can go in between. You never teleport with a station in hand.
- **Your boat.** Seas it can't handle are avoided, for charts and for the course itself. So are the krakens and sharks that can hurt it, given its keel, unless there is no way around. In the game view, the water your route stays out of is shaded red, and the creatures that can hurt your boat are outlined. Board your boat once so the plugin can see its gear, or set it yourself in the settings. The panel then names the upgrades that would open more charts, how to get them, and which charts they open.
- **Your other boats.** Two charts can only be reached with a raft, and one is too tight for a sloop. If you own a smaller boat that can do them, the route includes a trip with it: dock, change boats, do those charts, and change back unless nothing is left for your main boat. With several smaller boats, it picks the ones that take the least sailing. A boat that capsized or got lost is picked up at a shipwright. One docked far away can also be brought over by a shipwright, for a fee, when that saves a lot of sailing.
- **Your account.** Sailing level, quests and charts you already have.
- **Ducks and walks.** After a duck, the route continues from where it ends up. Charts on land include the walk.

In the game view, an area around each chart shows from where you can chart it, as soon as that part of the map is loaded. To see them from further away, turn up **Extended map loading** in the GPU plugin. It lights up once you are in reach.

## A line to sail along

While you sail, the course is drawn in the game view and on the minimap too. It is the same line as on the world map, and it stays where it is for as long as you follow it, past each stop and on to the next.

- It has room for your boat. A raft gets through gaps that a sloop has to go around.
- It only has the turns your boat can make: one step of 22.5° at a time, and wider when you sail faster or catch a gust.
- It keeps away from the shore, and out of water your boat can't handle.
- It uses reverse and turns on the spot only to get out of tight places.

Leave the line by more than a few tiles and you get a new one that leads back to it. In the settings you can turn it off in either place, or choose the **Tracer** style: a fainter line with lights running along it in the direction to sail. **Course behind things** hides the parts of the line that are behind something: boats, creatures, rocks, buildings and land. It works with and without a GPU plugin. It is off at first, because it takes a bit of time for every frame.

With [Shortest Path](https://github.com/Skretzo/shortest-path) installed, planning while ashore immediately shows the way to the dock where your boat is. When a chart is on land, it leads you there once you have docked, and back to your boat afterwards. Both can be turned off in the settings.

## Development

    ./gradlew run     # RuneLite in developer mode with the plugin
    ./gradlew test    # also draws the panel and map to build/preview

## Data

The plugin reads as much as it can from the game itself each time the client starts, so it changes along with the game:

- from the map files: where the water is, what stands in it, where it is dangerous, and where oddities, gangplanks and buoys are
- from the game's tables: every chart's type, level, directions, sea and ocean, the docks with the level and quest they need, and what a boat needs for dangerous water

The rest is bundled, because the client doesn't have it: where the other charts are, names, riddle answers, boat limits, XP, where aggressive sea creatures live, and which object, NPC or bottle belongs to a chart. That comes from the [OSRS Wiki](https://oldschool.runescape.wiki/) (CC BY-NC-SA 3.0) and from RuneLite's names for things. To rebuild it after a game update, start the game once and run:

    ./gradlew -p tools run

This also writes what the client would tell to the test resources, so the tests show whether everything still fits together. Until then, the plugin leaves out charts it doesn't know or can't find, and says so in the log.
