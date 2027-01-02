package com.travellingsailsman;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.coords.WorldArea;
import net.runelite.api.coords.WorldPoint;

/** Where some objects stand on the game's map, and how big they are. Also used by the tools. */
public class MapObjects
{
	private final Map<Integer, WorldArea> sizes = new HashMap<>();
	private final Map<Integer, List<WorldArea>> places = new HashMap<>();

	/** The size of an object before it is turned, for when it isn't on the map. */
	public void size(int object, int width, int height)
	{
		sizes.put(object, new WorldArea(0, 0, width, height, 0));
		places.put(object, new ArrayList<>());
	}

	/** An object on the map: its south-western tile, and its size the way it is turned. */
	public void add(int object, int x, int y, int width, int height)
	{
		places.get(object).add(new WorldArea(x, y, width, height, 0));
	}

	/** Every place of this object. */
	public List<WorldArea> all(int object)
	{
		return places.getOrDefault(object, List.of());
	}

	/**
	 * The place of this object.
	 *
	 * @param near decides which one when there are several, and where it is when it isn't on the map. Can be null
	 * @return null when that is unknown
	 */
	public WorldArea find(int object, WorldPoint near)
	{
		List<WorldArea> all = all(object);
		if (near == null)
		{
			return all.size() == 1 ? all.get(0) : null;
		}
		return all.stream().min(Comparator.comparingInt(a -> a.distanceTo2D(near))).orElseGet(() -> at(object, near));
	}

	/** This object, if its south-western tile is here. */
	WorldArea at(int object, WorldPoint place)
	{
		WorldArea size = sizes.get(object);
		return new WorldArea(place, size == null ? 1 : size.getWidth(), size == null ? 1 : size.getHeight());
	}

	/** To read back with {@link #size} and {@link #add}: object, width and height, and for a place also x and y, by tabs. */
	public List<String> toLines()
	{
		List<String> lines = new ArrayList<>();
		sizes.forEach((id, s) ->
		{
			lines.add(id + "\t" + s.getWidth() + "\t" + s.getHeight());
			all(id).forEach(a -> lines.add(id + "\t" + a.getWidth() + "\t" + a.getHeight() + "\t" + a.getX() + "\t" + a.getY()));
		});
		return lines;
	}
}
