import com.travellingsailsman.GameMap;
import com.travellingsailsman.Water;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.IndexDataBase;
import net.runelite.cache.ConfigType;
import net.runelite.cache.IndexType;
import net.runelite.cache.ObjectManager;
import net.runelite.cache.definitions.DBRowDefinition;
import net.runelite.cache.definitions.ObjectDefinition;
import net.runelite.cache.definitions.loaders.DBRowLoader;
import net.runelite.cache.fs.Archive;
import net.runelite.cache.fs.ArchiveFiles;
import net.runelite.cache.fs.FSFile;
import net.runelite.cache.fs.Index;
import net.runelite.cache.fs.Store;
import net.runelite.cache.index.FileData;
import net.runelite.cache.region.Location;
import net.runelite.cache.region.Region;
import net.runelite.cache.region.RegionLoader;

/** Reads the game's files, from a copy so that a running client isn't disturbed. */
class GameFiles implements AutoCloseable
{
	/** How close a boat should be able to get to a chart, in tiles. Most can be charted from a little further. */
	private static final int CHART_FROM = 8;
	/** An object this close to where a chart is listed is that chart, in tiles. */
	private static final int NEARBY = 10;
	/** Caves are mapped north of the surface; the ones with a dock end here. */
	private static final int CAVES = 8960;

	private final Path copy = Files.createTempDirectory("osrs-cache");
	private final Store store;
	private final ObjectManager objects;
	private final List<Region> regions = new ArrayList<>();

	GameFiles(File cache) throws IOException
	{
		Runtime.getRuntime().addShutdownHook(new Thread(this::deleteCopy));
		File[] files = cache.listFiles((d, n) -> n.startsWith("main_file_cache."));
		UpdateData.check(files != null && files.length > 0, "no game files in " + cache + "; start the game once, or pass -Pcache=<dir>");
		for (File f : files)
		{
			Files.copy(f.toPath(), copy.resolve(f.getName()));
		}
		store = new Store(copy.toFile());
		store.load();
		objects = new ObjectManager(store);
		objects.load();
		RegionLoader loader = new RegionLoader(store, r -> null);
		for (int x = Water.X0 >> 6; x < Water.X1 >> 6; x++)
		{
			for (int y = Water.Y0 >> 6; y < CAVES >> 6; y++)
			{
				Region r = loader.loadRegionFromArchive(x << 8 | y);
				if (r != null)
				{
					regions.add(r);
				}
			}
		}
	}

	/** Rows of a game table, by row id. */
	Map<Integer, Object[][]> rows(int table) throws IOException
	{
		Map<Integer, Object[][]> rows = new HashMap<>();
		for (FSFile f : config(ConfigType.DBROW))
		{
			DBRowDefinition d = new DBRowLoader().load(f.getFileId(), f.getContents());
			if (d.getTableId() == table)
			{
				rows.put(d.getId(), d.getColumnValues());
			}
		}
		return rows;
	}

	private Collection<FSFile> config(ConfigType type) throws IOException
	{
		Archive archive = store.getIndex(IndexType.CONFIGS).getArchive(type.getId());
		return archive.getFiles(store.getStorage().loadArchive(archive)).getFiles();
	}

	/** Where an object stands, or null. */
	int[] find(int object)
	{
		for (Region r : regions)
		{
			for (Location l : r.getLocations())
			{
				if (l.getId() == object)
				{
					ObjectDefinition o = objects.getObject(object);
					return new int[]{l.getPosition().getX() + o.getSizeX() / 2, l.getPosition().getY() + o.getSizeY() / 2};
				}
			}
		}
		return null;
	}

	/** How many tiles wide and high an object is at this place, the way it is turned there. */
	int[] size(int object, int x, int y)
	{
		ObjectDefinition o = objects.getObject(object);
		int[] size = {o.getSizeX(), o.getSizeY()};
		// most are square, and some of those only appear while playing
		if (size[0] == size[1])
		{
			return size;
		}
		double closest = NEARBY;
		for (Region r : regions)
		{
			for (Location l : r.getLocations())
			{
				double d = l.getId() == object ? Math.hypot(l.getPosition().getX() - x, l.getPosition().getY() - y) : NEARBY;
				if (d < closest)
				{
					closest = d;
					size = size(o, l);
				}
			}
		}
		UpdateData.check(closest < NEARBY, "object " + object + " is not on the map near " + x + ", " + y);
		return size;
	}

	private static int[] size(ObjectDefinition o, Location at)
	{
		return (at.getOrientation() & 1) == 1 ? new int[]{o.getSizeY(), o.getSizeX()} : new int[]{o.getSizeX(), o.getSizeY()};
	}

	/** The water the way the plugin reads it. */
	Water water()
	{
		GameMap map = new GameMap(index(IndexType.CONFIGS), index(IndexType.MAPS));
		UpdateData.check(map.read(Long.MAX_VALUE), "some of the map is missing");
		return map.water();
	}

	/** The files the way the client hands them to the plugin. */
	private IndexDataBase index(IndexType type)
	{
		Index index = store.getIndex(type);
		return new IndexDataBase()
		{
			private int last = -1;
			private ArchiveFiles files;

			@Override
			public boolean isOverlayOutdated()
			{
				return false;
			}

			@Override
			public int[] getFileIds(int group)
			{
				Archive archive = index.getArchive(group);
				return archive == null ? null : Arrays.stream(archive.getFileData()).mapToInt(FileData::getId).toArray();
			}

			@Override
			public byte[] loadData(int group, int file)
			{
				if (group != last)
				{
					try
					{
						Archive archive = index.getArchive(group);
						files = archive.getFiles(store.getStorage().loadArchive(archive));
						last = group;
					}
					catch (IOException e)
					{
						throw new UncheckedIOException(e);
					}
				}
				FSFile f = files.findFile(file);
				return f == null ? null : f.getContents();
			}
		};
	}

	/** The hazard of the water at this place, as its index in {@link UpdateData#HAZARDS}; 0 when there is calm water close enough to chart from. */
	static int hazardAround(Water sea, int x, int y)
	{
		int hazard = 0;
		double least = Double.MAX_VALUE;
		for (int dx = -CHART_FROM; dx <= CHART_FROM; dx++)
		{
			for (int dy = -CHART_FROM; dy <= CHART_FROM; dy++)
			{
				int water = sea.kind(x + dx, y + dy);
				double d = Math.hypot(dx, dy);
				if (water == 1 && d <= CHART_FROM)
				{
					return 0;
				}
				if (water > 1 && d < least)
				{
					least = d;
					hazard = water - 1;
				}
			}
		}
		return hazard;
	}

	@Override
	public void close() throws IOException
	{
		store.close();
	}

	private void deleteCopy()
	{
		for (File f : copy.toFile().listFiles())
		{
			f.delete();
		}
		copy.toFile().delete();
	}
}
