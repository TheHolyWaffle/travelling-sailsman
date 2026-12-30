import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.cache.ConfigType;
import net.runelite.cache.IndexType;
import net.runelite.cache.ObjectManager;
import net.runelite.cache.definitions.DBRowDefinition;
import net.runelite.cache.definitions.ObjectDefinition;
import net.runelite.cache.definitions.OverlayDefinition;
import net.runelite.cache.definitions.loaders.DBRowLoader;
import net.runelite.cache.definitions.loaders.OverlayLoader;
import net.runelite.cache.fs.Archive;
import net.runelite.cache.fs.FSFile;
import net.runelite.cache.fs.Store;
import net.runelite.cache.region.Location;
import net.runelite.cache.region.Region;
import net.runelite.cache.region.RegionLoader;

/** Reads the game's files, from a copy so that a running client isn't disturbed. */
class GameFiles implements AutoCloseable
{
	/** The surface, in tiles. */
	static final int X0 = 960, Y0 = 2048, X1 = 4032, Y1 = 4352;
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
		for (int x = X0 >> 6; x < X1 >> 6; x++)
		{
			for (int y = Y0 >> 6; y < CAVES >> 6; y++)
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

	/** Open water, by [y - Y0][x - X0]. */
	boolean[][] sea() throws IOException
	{
		Set<Integer> water = new HashSet<>();
		for (FSFile f : config(ConfigType.OVERLAY))
		{
			OverlayDefinition o = new OverlayLoader().load(f.getFileId(), f.getContents());
			// textured, and blue on the minimap, or greenish for fetid water
			if (o.getTexture() >= 0 && o.getOtherHue() >= 120 && o.getOtherHue() <= 170)
			{
				water.add(f.getFileId());
			}
		}
		boolean[][] sea = new boolean[Y1 - Y0][X1 - X0];
		for (Region r : regions)
		{
			for (int x = 0; x < Region.X; x++)
			{
				for (int y = 0; y < Region.Y; y++)
				{
					set(sea, r.getBaseX() + x, r.getBaseY() + y, (r.getTileSetting(0, x, y) & 1) == 0 && water.contains(r.getOverlayId(0, x, y) - 1));
				}
			}
		}
		for (Region r : regions)
		{
			for (Location l : r.getLocations())
			{
				int x = l.getPosition().getX();
				int y = l.getPosition().getY();
				// under a bridge, the ground is one level up
				int level = l.getPosition().getZ() - ((r.getTileSetting(1, x - r.getBaseX(), y - r.getBaseY()) & 2) != 0 ? 1 : 0);
				ObjectDefinition o = objects.getObject(l.getId());
				if (level != 0 || o == null || o.getInteractType() == 0 || l.getType() > 11 && (l.getType() != 22 || o.getInteractType() != 1) || l.getType() >= 4 && l.getType() <= 8)
				{
					continue;
				}
				boolean turned = (l.getOrientation() & 1) == 1;
				int w = l.getType() < 9 ? 1 : turned ? o.getSizeY() : o.getSizeX();
				int h = l.getType() < 9 ? 1 : turned ? o.getSizeX() : o.getSizeY();
				for (int i = 0; i < w; i++)
				{
					for (int j = 0; j < h; j++)
					{
						set(sea, x + i, y + j, false);
					}
				}
			}
		}
		return sea;
	}

	private static void set(boolean[][] sea, int x, int y, boolean open)
	{
		if (x >= X0 && x < X1 && y >= Y0 && y < Y1)
		{
			sea[y - Y0][x - X0] = open;
		}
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
