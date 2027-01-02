package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import net.runelite.api.IndexDataBase;
import net.runelite.api.gameval.ObjectID;
import org.junit.Before;
import org.junit.Test;

/** Reads a small map made for the test, in the format of the game's files. */
public class GameMapTest
{
	private static final int LAND = 1, SEA = 2, FETID = 3;
	private static final int ROCK = 100, SEAWEED = 101, STRANGE = 102, ARCH = 103;
	/** Of the region that isn't just sea. */
	private static final int HERE = 20 << 8 | 40;
	private static final int X = 20 * 64, Y = 40 * 64;

	private final IndexDataBase config = mock(IndexDataBase.class);
	private final IndexDataBase maps = mock(IndexDataBase.class);
	private final Map<Integer, byte[][]> regions = new HashMap<>();

	private static byte[] bytes(int... values)
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (int v : values)
		{
			out.write(v);
		}
		return out.toByteArray();
	}

	/** @param special tiles that are something else, and bridges: x, y, level, and what to write there */
	private static byte[] ground(int[]... special)
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (int level = 0; level < 4; level++)
		{
			for (int t = 0; t < 64 * 64; t++)
			{
				int[] here = null;
				for (int[] s : special)
				{
					here = s[0] * 64 + s[1] == t && s[2] == level ? s : here;
				}
				if (here != null)
				{
					for (int i = 3; i < here.length; i++)
					{
						out.write(here[i] >> 8);
						out.write(here[i]);
					}
				}
				else if (level == 0)
				{
					// the overlay, the height
					out.writeBytes(bytes(0, 2, 0, SEA + 1, 0, 1, 50));
					continue;
				}
				out.write(0);
				out.write(0);
			}
		}
		return out.toByteArray();
	}

	@Before
	public void files()
	{
		Map<Integer, byte[]> overlays = Map.of(
			LAND, bytes(1, 90, 140, 30, 2, 7, 7, 90, 140, 30, 0),
			SEA, bytes(1, 0, 0, 0, 2, 130, 5, 7, 40, 80, 150, 0),
			FETID, bytes(2, 176, 7, 40, 110, 110, 0));
		// with a name, three models, a colour and its parameters
		Map<Integer, byte[]> objects = Map.of(
			ROCK, bytes(2, 'R', 'o', 'c', 'k', 0, 1, 1, 0, 9, 10, 14, 2, 15, 3, 40, 1, 0, 1, 0, 2, 249, 1, 0, 0, 0, 7, 0, 0, 0, 1, 0),
			SEAWEED, bytes(17, 24, 0, 5, 0),
			STRANGE, bytes(201, 17, 1, 2, 3, 0),
			ARCH, bytes(74, 27, 0),
			ObjectID.SAILING_FETID_POOL_2X2, bytes(14, 2, 15, 2, 17, 0));
		when(config.getFileIds(anyInt())).thenReturn(new int[]{LAND, SEA, FETID});
		when(config.loadData(anyInt(), anyInt())).thenAnswer(i -> (i.<Integer>getArgument(0) == 4 ? overlays : objects).get(i.<Integer>getArgument(1)));
		byte[][] sea = {ground(), bytes(0)};
		for (int x = 15; x < 35; x++)
		{
			for (int y = 32; y < 60; y++)
			{
				regions.put(x << 8 | y, sea);
			}
		}
		when(maps.getFileIds(anyInt())).thenAnswer(i -> regions.containsKey(i.<Integer>getArgument(0)) ? IntStream.range(0, regions.get(i.<Integer>getArgument(0)).length).toArray() : null);
		when(maps.loadData(anyInt(), anyInt())).thenAnswer(i -> regions.get(i.<Integer>getArgument(0))[i.<Integer>getArgument(1)]);
	}

	private static byte[] smart(int v)
	{
		return v < 128 ? bytes(v) : bytes(v >> 8 | 0x80, v);
	}

	/** @param things object, x, y, level, shape and turn, in the order of their ids */
	private static byte[] objects(int[]... things)
	{
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		int id = -1;
		int at = 0;
		for (int[] t : things)
		{
			if (t[0] != id)
			{
				out.writeBytes(id < 0 ? bytes() : bytes(0));
				int skip = t[0] - id;
				for (; skip >= 0x7FFF; skip -= 0x7FFF)
				{
					out.writeBytes(smart(0x7FFF));
				}
				out.writeBytes(smart(skip));
				id = t[0];
				at = 0;
			}
			int place = t[3] << 12 | t[1] << 6 | t[2];
			out.writeBytes(smart(place - at + 1));
			at = place;
			out.write(t[4] << 2 | t[5]);
		}
		out.writeBytes(bytes(0, 0));
		return out.toByteArray();
	}

	private Water read()
	{
		return map().water();
	}

	private GameMap map(Integer... wanted)
	{
		GameMap map = new GameMap(config, maps, Set.of(wanted));
		assertTrue(map.read(Long.MAX_VALUE));
		return map;
	}

	@Test
	public void tellsWaterFromLandAndCalmFromDangerous()
	{
		regions.put(HERE, new byte[][]{ground(new int[]{5, 6, 0, 2, LAND + 1}, new int[]{7, 8, 0, 2, FETID + 1}, new int[]{9, 9, 0}, new int[]{9, 10, 0, 50, 2, SEA + 1}), bytes(0)});
		Water water = read();
		assertEquals(1, water.kind(X, Y));
		assertTrue(water.isOpen(X, Y));
		assertEquals("grass", 0, water.kind(X + 5, Y + 6));
		assertFalse(water.isOpen(X + 5, Y + 6));
		assertEquals(Hazard.FETID.ordinal() + 2, water.kind(X + 7, Y + 8));
		assertEquals("nothing", 0, water.kind(X + 9, Y + 9));
		assertEquals("blocked", 0, water.kind(X + 9, Y + 10));
		assertEquals("no map there", 0, water.kind(3900, 4300));
		assertEquals("off the map", 0, water.kind(10, 10));
	}

	@Test
	public void findsWhatIsInTheWay()
	{
		regions.put(HERE, new byte[][]{ground(new int[]{30, 30, 1, 51}), objects(
			new int[]{ROCK, 10, 10, 0, 10, 0}, new int[]{ROCK, 20, 10, 0, 10, 1}, new int[]{ROCK, 30, 30, 0, 10, 0}, new int[]{ROCK, 40, 10, 0, 22, 0}, new int[]{ROCK, 50, 10, 1, 10, 0},
			new int[]{SEAWEED, 10, 20, 0, 10, 0}, new int[]{STRANGE, 20, 20, 0, 10, 0}, new int[]{ARCH, 30, 20, 0, 10, 0},
			new int[]{ObjectID.SAILING_FETID_POOL_2X2, 40, 40, 0, 10, 0})});
		GameMap map = map(ROCK);
		Water water = map.water();
		List<String> places = new ArrayList<>();
		map.objects().all(ROCK).forEach(a -> places.add(a.getX() - X + "," + (a.getY() - Y) + " " + a.getWidth() + "x" + a.getHeight()));
		assertEquals(List.of("10,10 2x3", "20,10 3x2", "40,10 2x3"), places);
		assertFalse(water.isOpen(X + 11, Y + 12));
		assertTrue("2 wide", water.isOpen(X + 12, Y + 10));
		assertFalse("turned", water.isOpen(X + 22, Y + 11));
		assertTrue("turned", water.isOpen(X + 20, Y + 12));
		assertTrue("lies on the ground", water.isOpen(X + 40, Y + 10));
		assertTrue("one level up", water.isOpen(X + 50, Y + 10));
		assertTrue("under a bridge that is one level up", water.isOpen(X + 30, Y + 30));
		assertTrue(water.isOpen(X + 10, Y + 20));
		assertTrue("something from a later version of the game", water.isOpen(X + 20, Y + 20));
		assertTrue("hollow", water.isOpen(X + 30, Y + 20));
		// in the way of a boat, but there is water
		assertFalse(water.isOpen(X + 41, Y + 41));
		assertEquals(1, water.kind(X + 41, Y + 41));
	}

	@Test
	public void waitsForWhatIsStillBeingDownloaded()
	{
		byte[][] late = regions.put(HERE, new byte[][]{null, null});
		GameMap map = new GameMap(config, maps, Set.of());
		assertFalse(map.read(Long.MAX_VALUE));
		assertFalse(map.read(Long.MAX_VALUE));
		regions.put(HERE, late);
		assertTrue(map.read(Long.MAX_VALUE));
		assertTrue(map.water().isOpen(X, Y));
	}

	@Test
	public void readsARegionWithoutObjects()
	{
		regions.put(HERE, new byte[][]{ground()});
		assertTrue(read().isOpen(X, Y));
	}

	@Test(timeout = 20_000)
	public void readsABitAtATime()
	{
		GameMap map = new GameMap(config, maps, Set.of());
		int times = 1;
		// even when there is no time at all
		while (!map.read(0))
		{
			times++;
		}
		assertTrue(times + " times", times > 100);
	}

	/** Then something is wrong, and a route over it would be as well. */
	@Test
	public void refusesAMapWithHardlyAnyWater()
	{
		regions.keySet().removeIf(r -> r != HERE);
		assertThrows(IllegalStateException.class, this::read);
	}
}
