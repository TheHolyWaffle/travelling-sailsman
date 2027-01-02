import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.travellingsailsman.GameMap;
import com.travellingsailsman.GameTables;
import com.travellingsailsman.MapObjects;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.GZIPOutputStream;
import java.lang.reflect.Field;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.runelite.api.gameval.DBTableID.SailingChartingCore;
import net.runelite.api.gameval.DBTableID.SailingDock;
import net.runelite.api.gameval.DBTableID.SailingSea;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;

/**
 * Writes every data file of the plugin: what the client can't tell it while it runs.
 * From the OSRS Wiki: where charts are that aren't objects on the map, riddle answers, boat limits and completion XP.
 * From the names RuneLite gives to things: which objects, NPC and bottles belong to a chart or a dock.
 * For the tests it also writes what the client does tell.
 *
 * usage: UpdateData (game cache dir) (output dir) (output dir for the tests)
 */
public class UpdateData
{
	private static final Map<String, String> TYPES = Map.of("Generic", "GENERIC", "Spyglass", "SPYGLASS", "Crate", "DRINK_CRATE",
		"Current", "CURRENT_DUCK", "Diving", "MERMAID_GUIDE", "Weather", "WEATHER");
	private static final Pattern BOAT = Pattern.compile("(raft|skiff) is (necessary|recommended)");
	/** Charts on foot the game doesn't list a dock for: Cape Conch and the cave on the Pandemonium. */
	private static final Map<Integer, Integer> WALK = Map.of(58, 17, 357, 1);
	/** Charts whose object isn't named after the chart. */
	private static final Map<Integer, String> OBJECT = Map.of(0, "PORT_TASK_BOARD_PORT_SARIM", 1, "SAILING_PORT_SALVAGING_STATION_PORT_SARIM",
		33, "SAILING_CHARTING_GENERIC_ROWBOAT_STRAIT_OF_KHAZARD");
	/** How far apart, in tiles, two positions of a chart can be before one of them must be wrong. */
	private static final int FAR = 30;
	static final String NOWHERE = "-\t-";
	private static final String CRATE = "SAILING_CHARTING_DRINK_CRATE_";

	public static void main(String[] args) throws Exception
	{
		File out = new File(args[1]);
		Map<String, Integer> varbits = constants(VarbitID.class);
		Map<String, Integer> objects = constants(ObjectID.class);
		Map<String, Integer> npcs = constants(NpcID.class);
		Map<String, Integer> items = constants(ItemID.class);
		Map<Integer, String> chartFlag = new HashMap<>();
		varbits.forEach((k, v) ->
		{
			if (k.startsWith("SAILING_CHARTING_") && k.endsWith("_COMPLETE"))
			{
				chartFlag.put(v, k.substring(0, k.length() - "_COMPLETE".length()));
			}
		});

		try (GameFiles game = new GameFiles(new File(args[0])))
		{
			GameTables tables = game.tables();
			Map<Integer, GameTables.Row> tasks = new TreeMap<>();
			tables.table(SailingChartingCore.ID).values().forEach(r -> tasks.put(r.number(SailingChartingCore.COL_UNIQUE_ID), r));
			int firstFlag = varbits.get("SAILING_CHARTING_GENERIC_BOARD_PORT_SARIM_COMPLETE");

			Map<Integer, int[]> dockObjects = new TreeMap<>();
			for (GameTables.Row r : tables.table(SailingDock.ID).values())
			{
				String key = r.text(SailingDock.COL_NICE_NAME).toUpperCase().replace("'", "").replace(' ', '_').replace("CAVERN", "CAVE");
				Integer buoy = objects.get("SAILING_DOCKING_BUOY_" + key);
				Integer plank = objects.getOrDefault("SAILING_GANGPLANK_" + key, objects.get("SAILING_MOORING_" + key));
				check(buoy != null && plank != null, "no gangplank or buoy is named after " + key);
				dockObjects.put(r.number(SailingDock.COL_DOCK_ID), new int[]{buoy, plank});
			}
			Map<Integer, Integer> oddities = new TreeMap<>();
			for (int id : tasks.keySet())
			{
				String flag = chartFlag.getOrDefault(firstFlag + id, "");
				if (flag.startsWith("SAILING_CHARTING_GENERIC"))
				{
					oddities.put(id, objects.get(OBJECT.getOrDefault(id, flag)));
				}
			}
			Set<Integer> wanted = new TreeSet<>(oddities.values());
			dockObjects.values().forEach(o -> wanted.addAll(List.of(o[0], o[1])));
			wanted.addAll(List.of(ObjectID.SAILING_CHARTING_HINT_MARKER_SPYGLASS, ObjectID.SAILING_CHARTING_HINT_MARKER_DUCK, ObjectID.SAILING_CHARTING_DRINK_CRATE));
			GameMap read = game.map(wanted);
			MapObjects places = read.objects();

			List<String> docks = new ArrayList<>();
			dockObjects.forEach((id, o) -> docks.add(row(id, o[0], o[1], game.hint(places, o[0]), game.hint(places, o[1]))));
			write(out, "docks.tsv", "game dock id\tbuoy\tgangplank\tbuoy x, if the plugin can't find it\ty\tgangplank x\ty", docks);

			List<Mermaid> mermaids = mermaids(npcs.entrySet().stream().filter(e -> e.getKey().startsWith("SAILING_CHARTING_MERMAID_GUIDE_")).map(Map.Entry::getValue).collect(Collectors.toSet()));
			List<JsonObject> wiki = new ArrayList<>();
			wiki("action=bucket&format=json&query=" + encode("bucket('seachart').select('id','description','type','location','location2').limit(500).run()"))
				.getAsJsonArray("bucket").forEach(e -> wiki.add(e.getAsJsonObject()));
			wiki.sort(Comparator.comparingInt(r -> r.get("id").getAsInt()));
			check(wiki.size() == tasks.size(), "the wiki has " + wiki.size() + " charts, the game " + tasks.size());

			Map<Integer, int[]> map = wikiMap();
			List<String> charts = new ArrayList<>();
			Map<Integer, GameTables.Row> seas = tables.table(SailingSea.ID);
			for (JsonObject w : wiki)
			{
				int id = w.get("id").getAsInt();
				GameTables.Row task = tasks.get(id);
				check(task != null, "the game has no chart " + id);
				String type = TYPES.get(w.get("type").getAsString());
				String flag = chartFlag.get(firstFlag + id);
				check(flag != null && flag.startsWith("SAILING_CHARTING_" + (type.equals("WEATHER") ? "WEATHER" : type)), id + " is " + type + " but its flag " + flag);
				String text = w.get("description").getAsString();
				String plain = plain(text);
				String hint = task.text(SailingChartingCore.COL_HINT);
				int[] at = point(w.get("location").getAsString());
				int[] onMap = map.get(id);
				if (onMap != null && Math.hypot(onMap[0] - at[0], onMap[1] - at[1]) > FAR)
				{
					System.out.println("chart " + id + " is at " + Arrays.toString(at) + " in the wiki's list but at " + Arrays.toString(onMap) + " on its map, using the map: " + hint);
					at = onMap;
				}
				String then = w.has("location2") ? row(Arrays.stream(point(w.get("location2").getAsString())).boxed().toArray()) : NOWHERE;
				// the listed level is for a guest; an own boat needs an inoculation station
				String hazard = plain.contains("board another player's boat") && plain.contains("fetid waters") ? "FETID" : "-";
				String place = row(at[0], at[1]);
				String ids = "-";
				Object npc = "-";
				Mermaid mermaid = null;
				switch (type)
				{
					case "GENERIC":
						place = places.all(oddities.get(id)).size() == 1 ? NOWHERE : place;
						break;
					case "SPYGLASS":
					case "CURRENT_DUCK":
					case "WEATHER":
						break;
					case "DRINK_CRATE":
						String drink = flag.substring(CRATE.length());
						ids = items.entrySet().stream().filter(e -> e.getKey().equals(CRATE + drink) || e.getKey().startsWith(CRATE + drink + "_"))
							.map(Map.Entry::getValue).sorted().map(String::valueOf).collect(Collectors.joining(","));
						check(!ids.isEmpty(), "no bottle for " + flag);
						break;
					default:
						int[] spot = at;
						mermaid = mermaids.stream().min(Comparator.comparingDouble(m -> Math.hypot(m.x - spot[0], m.y - spot[1]))).orElseThrow();
						check(Math.hypot(mermaid.x - at[0], mermaid.y - at[1]) < 30, "no mermaid near " + id);
						npc = mermaid.npc;
				}
				String answer = "";
				if (mermaid != null)
				{
					Matcher m = Pattern.compile("Answer to the riddle:[ ']*(.*?) *\\.?(?:''|<br|$)").matcher(text.replaceAll("\\s+", " "));
					answer = m.find() ? plain(m.group(1)) : mermaid.answer;
					answer = answer.substring(0, 1).toUpperCase() + answer.substring(1);
				}
				charts.add(row(id, title(flag), oddities.containsKey(id) ? oddities.get(id) : "-", npc, place, then, boatLimit(plain), hazard,
					WALK.containsKey(id) ? WALK.get(id) : "-", ids, answer));
			}
			write(out, "charts.tsv", "id\tname\tobject\tnpc\tx, if the plugin can't find it\ty\tx2\ty2\tboat\thazard the game doesn't list\tdock the game doesn't list\tbottles\triddle answer", charts);
			xp(out, seas.values());
			creatures(out, npcs);
			// the plugin reads these from the client, which its tests don't have
			zip(new File(args[2], "water.bin.gz"), read.water().toBytes());
			zip(new File(args[2], "tables.tsv.gz"), String.join("\n", tables.toLines()).getBytes(StandardCharsets.UTF_8));
			zip(new File(args[2], "objects.tsv.gz"), String.join("\n", places.toLines()).getBytes(StandardCharsets.UTF_8));
		}
	}

	private static void zip(File file, byte[] content) throws IOException
	{
		try (OutputStream o = new GZIPOutputStream(new FileOutputStream(file)))
		{
			o.write(content);
		}
	}

	/** Writes which creatures attack passing boats, where they live and the keel it takes to not be hurt: 1 for bronze up to 8 for none that will do. */
	private static void creatures(File out, Map<String, Integer> npcs) throws Exception
	{
		// name, hitpoints, the most it hits with no keel and then each keel, and whether it is aggressive
		Matcher m = Pattern.compile("\\|\\[\\[([^\\]|]+)[^\\n]*\\n\\|\\d+\\n\\|([^\\n]*)\\n\\|\\{\\{No\\|Yes\\}\\}").matcher(page("Sea creature"));
		List<String> rows = new ArrayList<>();
		while (m.find())
		{
			List<Integer> hits = Pattern.compile("\\|(\\d+)\\}\\}").matcher(m.group(2)).results().map(r -> Integer.valueOf(r.group(1))).collect(Collectors.toList());
			check(hits.size() == 8, "the wiki has " + hits.size() + " keels for " + m.group(1));
			int keel = hits.contains(0) ? hits.indexOf(0) : 8;
			List<String> spawns = Pattern.compile("\\|(?:x:)?(\\d{3,4}),(?:y:)?(\\d{3,4})(?=[|\\s},])").matcher(page(m.group(1))).results()
				.map(r -> r.group(1) + "," + r.group(2)).collect(Collectors.toList());
			check(!spawns.isEmpty(), "no spawns of " + m.group(1));
			System.out.println(m.group(1) + ": " + spawns.size() + " spawns, harmless from keel " + keel);
			Integer npc = npcs.get("SAILING_" + m.group(1).toUpperCase().replace(' ', '_'));
			check(npc != null, "no NPC for " + m.group(1));
			rows.add(row(npc, m.group(1), keel, String.join(" ", spawns)));
		}
		check(rows.size() >= 5, "only " + rows.size() + " aggressive creatures on the wiki");
		write(out, "creatures.tsv", "npc\tname\tkeel it takes to not be hurt\twhere they live", rows);
	}

	/** Writes the XP for completing a sea. It only depends on the level of the sea, which the game does list. */
	private static void xp(File out, Collection<GameTables.Row> seas) throws Exception
	{
		Map<String, Integer> bonus = new HashMap<>();
		Matcher m = Pattern.compile("\\|(?:\\[\\[([^\\]|]+)\\]\\]|Bonus \\[\\[[^|]+\\|(\\w+)\\]\\])\\n\\|\\d+\\n\\|([\\d,]+)").matcher(page("Sea charting/By oceans"));
		while (m.find())
		{
			bonus.put(m.group(1) != null ? m.group(1) : "Bonus " + m.group(2), Integer.valueOf(m.group(3).replace(",", "")));
		}
		Map<Integer, Integer> levels = new TreeMap<>();
		for (GameTables.Row sea : seas)
		{
			String name = sea.text(SailingSea.COL_NAME);
			Integer xp = bonus.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst().orElse(null);
			if (sea.number(SailingSea.COL_OCEAN) >= 0 && xp == null)
			{
				System.out.println("no XP for " + name + ", so it has no charts");
			}
			else if (xp != null)
			{
				Integer other = levels.put(Math.max(sea.number(SailingSea.COL_REQUIRED_LEVEL), sea.number(SailingSea.COL_XP_LEVEL)), xp);
				check(other == null || other.equals(xp), name + " gives " + xp + " XP, another sea of that level " + other);
			}
		}
		write(out, "xp.tsv", "level of a sea\txp for completing it", levels.entrySet().stream().map(e -> row(e.getKey(), e.getValue())).collect(Collectors.toList()));
	}

	/** Where the wiki's interactive map puts the charts. */
	private static Map<Integer, int[]> wikiMap() throws Exception
	{
		Map<Integer, int[]> positions = new HashMap<>();
		// {"categoryId": "spyglass_charting", "position": [x, y], ... "id": "231"}
		collect(new Gson().fromJson(page("Map:Sailing"), JsonElement.class), positions);
		check(!positions.isEmpty(), "no charts on the wiki's map");
		return positions;
	}

	private static void collect(JsonElement e, Map<Integer, int[]> positions)
	{
		if (e.isJsonArray())
		{
			e.getAsJsonArray().forEach(c -> collect(c, positions));
		}
		else if (e.isJsonObject())
		{
			JsonObject o = e.getAsJsonObject();
			if (o.has("position") && o.has("id") && o.has("categoryId") && o.get("categoryId").getAsString().endsWith("_charting") && o.get("id").getAsString().matches("\\d+"))
			{
				JsonArray p = o.getAsJsonArray("position");
				positions.putIfAbsent(o.get("id").getAsInt(), new int[]{p.get(0).getAsInt(), p.get(1).getAsInt()});
			}
			o.entrySet().forEach(c -> collect(c.getValue(), positions));
		}
	}

	private static class Mermaid
	{
		private int npc;
		private int x;
		private int y;
		private String answer;
	}

	private static List<Mermaid> mermaids(Collection<Integer> guides) throws Exception
	{
		List<Mermaid> all = new ArrayList<>();
		Matcher names = Pattern.compile("\\{\\{:([^}]+)\\}\\}").matcher(page("Mermaid guide"));
		while (names.find())
		{
			String page = page(names.group(1));
			// some also play a part in a quest, under another id
			int npc = Pattern.compile("(?m)^\\|id\\d* *=(.*)$").matcher(page).results().flatMap(r -> Arrays.stream(r.group(1).split(",")))
				.map(id -> Integer.parseInt(id.trim())).filter(guides::contains).findFirst().orElseThrow(() -> new IllegalStateException("no id on that page"));
			for (String row : page.split("\n\\|-"))
			{
				Matcher at = Pattern.compile("\\{\\{Map[^}]*\\|(?:x=)?(\\d+)(?:\\|y=|,)(\\d+)").matcher(row);
				Matcher answers = Pattern.compile("(?m)^\\*(.*)$").matcher(row);
				if (at.find())
				{
					Mermaid m = new Mermaid();
					m.npc = npc;
					m.x = Integer.parseInt(at.group(1));
					m.y = Integer.parseInt(at.group(2));
					m.answer = answers.results().map(a -> plain(a.group(1))).collect(Collectors.joining(", "));
					all.add(m);
				}
			}
		}
		return all;
	}

	/** Narrow spots. Lower case: a smaller boat is easier, upper case: a larger one doesn't fit. */
	private static String boatLimit(String text)
	{
		Matcher m = BOAT.matcher(text);
		return !m.find() ? "-" : m.group(2).equals("necessary") ? m.group(1).toUpperCase() : m.group(1);
	}

	/** Without links, templates and formatting. */
	private static String plain(String wikitext)
	{
		return wikitext.replaceAll("\\[\\[(?:[^\\]|]*\\|)?([^\\]]*)\\]\\]", "$1").replaceAll("\\{\\{[^}]*\\}\\}", "").replaceAll("<[^>]*>", " ")
			.replaceAll("'{2,}", "").replaceAll("\\s*\\[\\s*sic\\s*\\]", "").replaceAll("\\s+", " ").trim();
	}

	/** SAILING_CHARTING_DRINK_CRATE_SLUG_BALM to Slug Balm */
	private static String title(String flag)
	{
		String name = flag.replaceFirst("SAILING_CHARTING_(GENERIC|SPYGLASS|DRINK_CRATE|CURRENT_DUCK|MERMAID_GUIDE|WEATHER_TROLL|WEATHER)_", "");
		String[] words = name.toLowerCase().split("_");
		for (int i = 0; i < words.length; i++)
		{
			if (i == 0 || !words[i].matches("of|the|and|in|at"))
			{
				words[i] = words[i].substring(0, 1).toUpperCase() + words[i].substring(1);
			}
		}
		return String.join(" ", words);
	}

	private static Map<String, Integer> constants(Class<?> c) throws IllegalAccessException
	{
		Map<String, Integer> all = new HashMap<>();
		for (Field f : c.getFields())
		{
			if (f.getType() == int.class)
			{
				f.setAccessible(true);
				all.put(f.getName(), f.getInt(null));
			}
		}
		return all;
	}

	private static int[] point(String s)
	{
		return Arrays.stream(s.split(",")).map(String::trim).mapToInt(Integer::parseInt).toArray();
	}

	private static String page(String title) throws Exception
	{
		return wiki("action=parse&prop=wikitext&formatversion=2&format=json&redirects=1&page=" + encode(title)).getAsJsonObject("parse").get("wikitext").getAsString();
	}

	private static JsonObject wiki(String query) throws IOException, InterruptedException
	{
		HttpRequest request = HttpRequest.newBuilder(URI.create("https://oldschool.runescape.wiki/api.php?" + query)).header("User-Agent", "osrs-data-build/1.0").build();
		HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
		check(response.statusCode() == 200, "the wiki answered " + response.statusCode());
		return new Gson().fromJson(response.body(), JsonObject.class);
	}

	private static String encode(String s)
	{
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	private static String row(Object... cells)
	{
		return Arrays.stream(cells).map(String::valueOf).collect(Collectors.joining("\t"));
	}

	private static void write(File dir, String name, String header, List<String> rows) throws IOException
	{
		Files.write(Path.of(dir.getPath(), name), ("#" + header + "\n" + String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8));
		System.out.println(name + ": " + rows.size() + " rows");
	}

	static void check(boolean ok, String problem)
	{
		if (!ok)
		{
			throw new IllegalStateException(problem);
		}
	}
}
