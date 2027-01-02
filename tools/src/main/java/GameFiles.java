import com.travellingsailsman.GameMap;
import com.travellingsailsman.GameTables;
import com.travellingsailsman.MapObjects;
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
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.runelite.api.IndexDataBase;
import net.runelite.cache.ConfigType;
import net.runelite.cache.IndexType;
import net.runelite.cache.definitions.DBRowDefinition;
import net.runelite.cache.definitions.loaders.DBRowLoader;
import net.runelite.cache.definitions.loaders.DBTableLoader;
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
	/** Caves are mapped north of the surface; the ones with a dock end here. */
	private static final int CAVES = 8960;

	private final Path copy = Files.createTempDirectory("osrs-cache");
	private final Store store;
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

	/** The tables the way the plugin reads them. */
	GameTables tables() throws IOException
	{
		Map<Integer, Object[]> defaults = new HashMap<>();
		for (FSFile f : config(ConfigType.DBTABLE))
		{
			defaults.put(f.getFileId(), new DBTableLoader().load(f.getFileId(), f.getContents()).getDefaultColumnValues());
		}
		Map<Integer, DBRowDefinition> rows = new TreeMap<>();
		for (FSFile f : config(ConfigType.DBROW))
		{
			DBRowDefinition d = new DBRowLoader().load(f.getFileId(), f.getContents());
			rows.put(d.getId(), d);
		}
		return new GameTables(new GameTables.Source()
		{
			@Override
			public List<Integer> rows(int table)
			{
				return rows.values().stream().filter(r -> r.getTableId() == table).map(DBRowDefinition::getId).collect(Collectors.toList());
			}

			@Override
			public Object[] values(int row, int column)
			{
				DBRowDefinition r = rows.get(row);
				Object[] own = value(r.getColumnValues(), column);
				return own != null ? own : value(defaults.get(r.getTableId()), column);
			}
		});
	}

	private static Object[] value(Object[] columns, int column)
	{
		return columns == null || column >= columns.length ? null : (Object[]) columns[column];
	}

	private Collection<FSFile> config(ConfigType type) throws IOException
	{
		Archive archive = store.getIndex(IndexType.CONFIGS).getArchive(type.getId());
		return archive.getFiles(store.getStorage().loadArchive(archive)).getFiles();
	}

	/** Where an object stands when the plugin can't find it by itself, because it isn't on the surface or there are several. */
	String hint(MapObjects places, int object)
	{
		if (places.find(object, null) != null)
		{
			return UpdateData.NOWHERE;
		}
		for (Region r : regions)
		{
			for (Location l : r.getLocations())
			{
				if (l.getId() == object)
				{
					return l.getPosition().getX() + "\t" + l.getPosition().getY();
				}
			}
		}
		throw new IllegalStateException("object " + object + " is not on the map");
	}

	/** The map the way the plugin reads it. */
	GameMap map(Set<Integer> wanted)
	{
		GameMap map = new GameMap(index(IndexType.CONFIGS), index(IndexType.MAPS), wanted);
		UpdateData.check(map.read(Long.MAX_VALUE), "some of the map is missing");
		return map;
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
