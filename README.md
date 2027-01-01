# Travelling Sailsman

A sea charting route planner for RuneLite. It plans your whole trip past the sea charts you still need as one efficient route, and guides you along it.

## Why a route, and not the nearest chart?

Always sailing to the nearest chart feels efficient, but it leaves stray charts behind that you have to come back for. This plugin looks at every chart you picked at once and works out a good order for all of them.

- **Less sailing.** For all 358 charts, the planned route is 20 to 26% shorter than going to the nearest chart each time. That was simulated from three starting points with a boat that can sail everywhere; your own trip will differ.
- **Real sailing distances.** Routes go around land and around seas your boat can't handle, not in a straight line.
- **Teleports are part of the plan.** Some crate drinks send your boat to a port. The route uses them where the free trip saves sailing.
- **Your trip, your choice.** Plan everything, one ocean, only the ducks, or a handful of charts.
- **From the dock to the last chart.** It tells you where to board, what to bring, and what to do at each stop.

## How to use it

1. Open the side panel and pick **what** to chart (oddities, spyglass, crates, ducks, diving, weather) and **where**: whole oceans, seas inside them, or single charts. Press **+** to open an ocean or a sea.
   What you've finished has a green tick. What you can't do yet has a padlock; hover to see what it needs.
2. Press **Plan route**. If you're ashore, it tells you where to board your boat.
3. Follow the line on the world map. The way to your next stop is bright, and the next twelve stops are numbered. In the game view the oddities, crates and trolls on your route are outlined. When you arrive, so is the item to click in your inventory: the spyglass, the duck, the weather station, the bottle from the crate or your diving gear.

The route updates as you chart. Do something out of order and the rest is planned again.

## It tells you what to do

A box on screen shows the current step in plain words, where the chart is, and how far along you are. That includes the answers to the mermaids' riddles (you can turn those off), a warning when you've left a tool behind, and the dialogue choice to pick.

## What it takes into account

- **Crate drinks that teleport you.** Nine drinks send your boat to a port. By default they are used as shortcuts, sampled where the free trip helps. You can also save them for the end or leave them out.
- **Weather charts.** Collecting the station, taking the reading and handing it in are separate stops, so other charts can go in between. You never teleport with a station in hand.
- **Your boat.** Seas it can't handle are avoided, for charts and for the course itself. Board your boat once so the plugin can see its gear, or set it yourself in the settings. The panel then names the upgrades that would open more charts, how to get them, and which charts they open.
- **Your other boats.** Two charts can only be reached with a raft, and one is too tight for a sloop. If you own a smaller boat that can do them, the route includes a trip with it: dock, change boats, do those charts, and change back unless nothing is left for your main boat. With several smaller boats, it picks the ones that take the least sailing. A boat that capsized or got lost is picked up at a shipwright. One docked far away can also be brought over by a shipwright, for a fee, when that saves a lot of sailing.
- **Your account.** Sailing level, quests and charts you already have.
- **Ducks and walks.** After a duck, the route continues from where it ends up. Charts on land include the walk.

In the game view, an area around each chart shows from where you can chart it. It lights up once you are in reach.

With [Chart Plotter](https://github.com/Dazuzi/chart-plotter) installed, each next stop is sent to it for steering.

With [Shortest Path](https://github.com/Skretzo/shortest-path) installed, planning while ashore immediately shows the way to the dock where your boat is. When a chart is on land, it leads you there once you have docked, and back to your boat afterwards. Both can be turned off in the settings.

## Development

    ./gradlew run     # RuneLite in developer mode with the plugin
    ./gradlew test    # also draws the panel and map to build/preview

## Data

Everything the plugin knows about charts comes from two places: the game's own files and the [OSRS Wiki](https://oldschool.runescape.wiki/) (CC BY-NC-SA 3.0). To rebuild it after a game update, start the game once and run:

    ./gradlew -p tools run

From the wiki it fetches where each chart is, levels, riddle answers and XP. From the game's files it reads directions, docks, hazards, open water and the object or NPC of each chart. It stops if the two don't fit together.
