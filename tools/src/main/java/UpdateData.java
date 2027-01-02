import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.travellingsailsman.Water;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;

/**
 * Writes every data file of the plugin.
 * From the OSRS Wiki: where each chart is, its level, directions, riddle answers and completion XP.
 * From the game's files: docks, hazards, water, and which object, NPC and progress flag belongs to a chart.
 *
 * usage: UpdateData (game cache dir) (output dir)
 */
public class UpdateData
{
	private static final Map<String, String> TYPES = Map.of("Generic", "GENERIC", "Spyglass", "SPYGLASS", "Crate", "DRINK_CRATE",
		"Current", "CURRENT_DUCK", "Diving", "MERMAID_GUIDE", "Weather", "WEATHER");
	private static final Map<String, String> BONUS = Map.of("CURRENT_DUCK", "Bonus currents", "DRINK_CRATE", "Bonus drinks",
		"MERMAID_GUIDE", "Bonus dives", "WEATHER", "Bonus weather");
	static final List<String> HAZARDS = List.of("-", "ICE", "CRYSTAL", "FETID", "KELP", "STORM");
	private static final Map<String, String> HAZARD = Map.of("Icy seas", "ICE", "Crystal-flecked waters", "CRYSTAL", "Fetid waters", "FETID",
		"Tangled kelp", "KELP", "Stormy seas", "STORM");
	private static final Map<String, Pattern> PLACE = Map.of(
		"GENERIC", Pattern.compile("(?:Find|Look at|Interact with) (.*?)\\.(?: |$)"),
		"SPYGLASS", Pattern.compile("spyglass to (.*?)\\.(?: |$)"),
		"DRINK_CRATE", Pattern.compile("[Ss]ealed crate (.*?)(?: and sample|\\.)"),
		"CURRENT_DUCK", Pattern.compile("[Tt]est the currents? (.*?)\\.(?: |$)"),
		"MERMAID_GUIDE", Pattern.compile("water depth (.*?)\\.(?: |$)"),
		"WEATHER", Pattern.compile("local weather (.*?)\\.(?: |$)"));
	private static final Pattern BOAT = Pattern.compile("(raft|skiff) is (necessary|recommended)");
	/** Charts on foot the game doesn't list a dock for: Cape Conch and the cave on the Pandemonium. */
	private static final Map<Integer, Integer> WALK = Map.of(58, 17, 357, 1);
	/** Charts whose object isn't named after the chart. */
	private static final Map<Integer, String> OBJECT = Map.of(0, "PORT_TASK_BOARD_PORT_SARIM", 1, "SAILING_PORT_SALVAGING_STATION_PORT_SARIM",
		33, "SAILING_CHARTING_GENERIC_ROWBOAT_STRAIT_OF_KHAZARD");
	/** How far apart, in tiles, two positions of a chart can be before one of them must be wrong. */
	private static final int FAR = 30;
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
			Water water = game.water();
			Map<Integer, Object[][]> hazardRows = game.rows(DBTableID.SailingSeaHazard.ID);
			Map<Integer, Object[][]> dockRows = game.rows(DBTableID.SailingDock.ID);
			Map<Integer, Object[][]> tasks = new TreeMap<>();
			game.rows(DBTableID.SailingChartingCore.ID).values().forEach(r -> tasks.put((Integer) r[DBTableID.SailingChartingCore.COL_UNIQUE_ID][0], r));

			Map<Integer, int[]> gangplanks = new TreeMap<>();
			List<String> docks = new ArrayList<>();
			List<Object[][]> sorted = new ArrayList<>(dockRows.values());
			sorted.sort(Comparator.comparingInt(r -> (Integer) r[DBTableID.SailingDock.COL_DOCK_ID][0]));
			for (Object[][] r : sorted)
			{
				int id = (Integer) r[DBTableID.SailingDock.COL_DOCK_ID][0];
				String name = (String) r[DBTableID.SailingDock.COL_NICE_NAME][0];
				String key = name.toUpperCase().replace("'", "").replace(' ', '_').replace("CAVERN", "CAVE");
				int object = objects.getOrDefault("SAILING_GANGPLANK_" + key, objects.getOrDefault("SAILING_MOORING_" + key, -1));
				int[] plank = game.find(object);
				int[] buoy = game.find(objects.getOrDefault("SAILING_DOCKING_BUOY_" + key, -1));
				if (plank == null || buoy == null)
				{
					System.out.println("skipped dock " + id + " " + name + ": not on the map");
					continue;
				}
				gangplanks.put(id, plank);
				docks.add(row(id, name, buoy[0], buoy[1], plank[0], plank[1], object));
			}
			write(out, "docks.tsv", "game dock id\tname\tmooring x\ty\tgangplank x\ty\tobject", docks);

			List<Mermaid> mermaids = mermaids(npcs.entrySet().stream().filter(e -> e.getKey().startsWith("SAILING_CHARTING_MERMAID_GUIDE_")).map(Map.Entry::getValue).collect(Collectors.toSet()));
			List<JsonObject> wiki = new ArrayList<>();
			wiki("action=bucket&format=json&query=" + encode("bucket('seachart').select('id','description','level','type','sea','ocean','location','location2','hazard').limit(500).run()"))
				.getAsJsonArray("bucket").forEach(e -> wiki.add(e.getAsJsonObject()));
			wiki.sort(Comparator.comparingInt(r -> r.get("id").getAsInt()));
			check(wiki.size() == tasks.size(), "the wiki has " + wiki.size() + " charts, the game " + tasks.size());

			Map<Integer, int[]> map = wikiMap();
			List<String[]> charts = new ArrayList<>();
			List<String> guide = new ArrayList<>();
			List<String> bottles = new ArrayList<>();
			Map<String, Integer> groups = new LinkedHashMap<>();
			for (JsonObject w : wiki)
			{
				int id = w.get("id").getAsInt();
				Object[][] task = tasks.get(id);
				String type = TYPES.get(w.get("type").getAsString());
				int varbit = varbits.get("SAILING_CHARTING_GENERIC_BOARD_PORT_SARIM_COMPLETE") + id;
				String flag = chartFlag.get(varbit);
				check(flag != null && flag.startsWith("SAILING_CHARTING_" + (type.equals("WEATHER") ? "WEATHER" : type)), id + " is " + type + " but its flag " + flag);
				String text = w.get("description").getAsString();
				String plain = plain(text);
				String hint = (String) task[DBTableID.SailingChartingCore.COL_HINT][0];
				int[] at = point(w.get("location").getAsString());
				int[] onMap = map.get(id);
				if (onMap != null && Math.hypot(onMap[0] - at[0], onMap[1] - at[1]) > FAR)
				{
					System.out.println("chart " + id + " is at " + Arrays.toString(at) + " in the wiki's list but at " + Arrays.toString(onMap) + " on its map, using the map: " + hint);
					at = onMap;
				}
				int[] then = w.has("location2") ? point(w.get("location2").getAsString()) : new int[]{-1, -1};
				int level = w.get("level").getAsInt();
				Object[] hz = task[DBTableID.SailingChartingCore.COL_HAZARD];
				String hazard = hz == null ? "-" : HAZARD.get((String) hazardRows.get((Integer) hz[0])[DBTableID.SailingSeaHazard.COL_NAME][0]);
				if (plain.contains("board another player's boat") && plain.contains("fetid waters"))
				{
					// the listed level is for a guest; an own boat needs an inoculation station
					level = 40;
					hazard = "FETID";
				}
				Object[] required = task[DBTableID.SailingChartingCore.COL_REQUIRED_DOCK];
				Integer dock = WALK.get(id);
				if (required != null)
				{
					dock = (Integer) dockRows.get((Integer) required[0])[DBTableID.SailingDock.COL_DOCK_ID][0];
				}
				int[] boat = dock == null ? at : gangplanks.get(dock);
				if (hazard.equals("-"))
				{
					// the game doesn't always say so
					hazard = HAZARDS.get(GameFiles.hazardAround(water, boat[0], boat[1]));
					if (!hazard.equals("-"))
					{
						System.out.println("chart " + id + " has no hazard in the game's list, but the water around it is " + hazard);
					}
				}
				String sea = w.get("sea").getAsString();
				String ocean = w.get("ocean").getAsString();
				String group = sea;
				if (ocean.equals("Bonus charts") && !BONUS.containsKey(type))
				{
					ocean = wiki.stream().filter(o -> o.get("sea").getAsString().equals(sea)).map(o -> o.get("ocean").getAsString())
						.filter(o -> !o.equals("Bonus charts")).findFirst().orElseThrow();
				}
				else if (ocean.equals("Bonus charts"))
				{
					ocean = "Miscellaneous";
					group = BONUS.get(type);
				}
				groups.merge(ocean + "\t" + group, 1, Integer::sum);

				int object = -1;
				int npc = -1;
				Mermaid mermaid = null;
				switch (type)
				{
					case "GENERIC":
						object = objects.get(OBJECT.getOrDefault(id, flag));
						break;
					case "SPYGLASS":
						object = ObjectID.SAILING_CHARTING_HINT_MARKER_SPYGLASS;
						break;
					case "CURRENT_DUCK":
						object = ObjectID.SAILING_CHARTING_HINT_MARKER_DUCK;
						break;
					case "DRINK_CRATE":
						object = ObjectID.SAILING_CHARTING_DRINK_CRATE;
						String drink = flag.substring(CRATE.length());
						String ids = items.entrySet().stream().filter(e -> e.getKey().equals(CRATE + drink) || e.getKey().startsWith(CRATE + drink + "_"))
							.map(Map.Entry::getValue).sorted().map(String::valueOf).collect(Collectors.joining(","));
						check(!ids.isEmpty(), "no bottle for " + flag);
						bottles.add(id + "\t" + ids);
						break;
					case "WEATHER":
						npc = 15154;
						break;
					default:
						int[] spot = at;
						mermaid = mermaids.stream().min(Comparator.comparingDouble(m -> Math.hypot(m.x - spot[0], m.y - spot[1]))).orElseThrow();
						check(Math.hypot(mermaid.x - at[0], mermaid.y - at[1]) < 30, "no mermaid near " + id);
						npc = mermaid.npc;
				}
				int[] size = object < 0 ? new int[]{1, 1} : game.size(object, at[0], at[1]);
				charts.add(row(id, title(flag), type, at[0], at[1], then[0], then[1], boat[0], boat[1], level, ocean, group, sea, hazard,
					boatLimit(plain), varbit, object, npc, size[0], size[1]).split("\t"));

				Matcher place = PLACE.get(type).matcher(hint);
				check(place.find(), "no directions in " + hint);
				String answer = "";
				if (mermaid != null)
				{
					Matcher m = Pattern.compile("Answer to the riddle:[ ']*(.*?) *\\.?(?:''|<br|$)").matcher(text.replaceAll("\\s+", " "));
					answer = m.find() ? plain(m.group(1)) : mermaid.answer;
					answer = answer.substring(0, 1).toUpperCase() + answer.substring(1);
				}
				guide.add(row(id, place.group(1), answer));
			}
			write(out, "charts.tsv", "id\tname\ttype\tx\ty\tx2\ty2\tboatX\tboatY\tlevel\tocean\tgroup\tsea\thazard\tboat\tvarbit\tobject\tnpc\twidth\theight",
				charts.stream().map(c -> String.join("\t", c)).collect(Collectors.toList()));
			write(out, "guide.tsv", "chart\tplace\triddle answer", guide);
			write(out, "bottles.tsv", "chart\titems", bottles);
			seas(out, groups);
			creatures(out, npcs);
			// the plugin reads this from the client, which its tests don't have
			try (OutputStream o = new GZIPOutputStream(new FileOutputStream(new File(args[2], "water.bin.gz"))))
			{
				o.write(water.toBytes());
			}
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

	private static void seas(File out, Map<String, Integer> groups) throws Exception
	{
		Map<String, String[]> bonus = new HashMap<>();
		Matcher m = Pattern.compile("\\|(?:\\[\\[([^\\]|]+)\\]\\]|Bonus \\[\\[[^|]+\\|(\\w+)\\]\\])\\n\\|(\\d+)\\n\\|([\\d,]+)").matcher(page("Sea charting/By oceans"));
		while (m.find())
		{
			bonus.put(m.group(1) != null ? m.group(1) : "Bonus " + m.group(2).toLowerCase(), new String[]{m.group(3), m.group(4).replace(",", "")});
		}
		List<String> rows = new ArrayList<>();
		groups.forEach((g, n) ->
		{
			String[] b = bonus.get(g.split("\t")[1]);
			check(b != null, "no XP for " + g);
			if (!b[0].equals(n.toString()))
			{
				System.out.println(g.replace('\t', '/') + " has " + n + " charts, the wiki's XP table says " + b[0]);
			}
			rows.add(g + "\t" + b[1]);
		});
		write(out, "seas.tsv", "ocean\tgroup\tcompletion xp", rows);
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
