package com.travellingsailsman;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.gameval.DBTableID.SailingBoatBrazier;
import net.runelite.api.gameval.DBTableID.SailingBoatFacility;
import net.runelite.api.gameval.DBTableID.SailingBoatFacilityStats;
import net.runelite.api.gameval.DBTableID.SailingBoatKeel;
import net.runelite.api.gameval.DBTableID.SailingBoatSail;
import net.runelite.api.gameval.DBTableID.SailingBoatSteering;
import net.runelite.api.gameval.DBTableID.SailingChartingCore;
import net.runelite.api.gameval.DBTableID.SailingDock;
import net.runelite.api.gameval.DBTableID.SailingSea;
import net.runelite.api.gameval.DBTableID.SailingSeaHazard;

/** A copy of the game's own tables about charts, seas, docks and boat parts, so they can be used on any thread. Also used by the tools. */
public class GameTables
{
	/** Where the columns of boat parts are in {@link #COLUMNS}: each kind of part has its own table, with other numbers for the same columns. */
	static final int NAME = 0, SAILING = 1, CONSTRUCTION = 2, STATS = 3;

	/** What is copied: the columns of each table. */
	public static final Map<Integer, int[]> COLUMNS = new LinkedHashMap<>();

	static
	{
		COLUMNS.put(SailingChartingCore.ID, new int[]{SailingChartingCore.COL_UNIQUE_ID, SailingChartingCore.COL_HINT, SailingChartingCore.COL_SAILING_SEA,
			SailingChartingCore.COL_SAILING_SEA_SECONDARY, SailingChartingCore.COL_CHARTING_TYPE, SailingChartingCore.COL_HAZARD, SailingChartingCore.COL_REQUIRED_DOCK});
		COLUMNS.put(SailingSea.ID, new int[]{SailingSea.COL_UNIQUE_ID, SailingSea.COL_NAME, SailingSea.COL_TYPE, SailingSea.COL_OCEAN, SailingSea.COL_REQUIRED_LEVEL, SailingSea.COL_XP_LEVEL});
		COLUMNS.put(SailingSeaHazard.ID, new int[]{SailingSeaHazard.COL_NAME});
		COLUMNS.put(SailingDock.ID, new int[]{SailingDock.COL_DOCK_ID, SailingDock.COL_NICE_NAME, SailingDock.COL_LEVEL_REQUIRED, SailingDock.COL_QUEST_REQUIRED});
		COLUMNS.put(SailingBoatFacility.ID, new int[]{SailingBoatFacility.COL_NAME, SailingBoatFacility.COL_SAILING_REQUIREMENT,
			SailingBoatFacility.COL_CONSTRUCTION_REQUIREMENT, SailingBoatFacility.COL_FACILITY_STATS});
		COLUMNS.put(SailingBoatKeel.ID, new int[]{SailingBoatKeel.COL_NAME, SailingBoatKeel.COL_SAILING_REQUIREMENT,
			SailingBoatKeel.COL_CONSTRUCTION_REQUIREMENT, SailingBoatKeel.COL_FACILITY_STATS});
		COLUMNS.put(SailingBoatSail.ID, new int[]{SailingBoatSail.COL_NAME, SailingBoatSail.COL_SAILING_REQUIREMENT,
			SailingBoatSail.COL_CONSTRUCTION_REQUIREMENT, SailingBoatSail.COL_FACILITY_STATS});
		COLUMNS.put(SailingBoatSteering.ID, new int[]{SailingBoatSteering.COL_NAME, SailingBoatSteering.COL_SAILING_REQUIREMENT,
			SailingBoatSteering.COL_CONSTRUCTION_REQUIREMENT, SailingBoatSteering.COL_FACILITY_STATS});
		COLUMNS.put(SailingBoatBrazier.ID, new int[]{SailingBoatBrazier.COL_NAME, SailingBoatBrazier.COL_SAILING_REQUIREMENT,
			SailingBoatBrazier.COL_CONSTRUCTION_REQUIREMENT, SailingBoatBrazier.COL_FACILITY_STATS});
		COLUMNS.put(SailingBoatFacilityStats.ID, new int[]{SailingBoatFacilityStats.COL_BOAT_ICY_SEAS_RESISTANT, SailingBoatFacilityStats.COL_BOAT_CRYSTAL_FLECKED_RESISTANT,
			SailingBoatFacilityStats.COL_BOAT_FETID_WATER_RESISTANT, SailingBoatFacilityStats.COL_BOAT_TANGLED_KELP_RESISTANT, SailingBoatFacilityStats.COL_BOAT_STORMRESISTANCE});
	}

	/** Where the tables come from. */
	public interface Source
	{
		List<Integer> rows(int table);

		/** What a row has in a column: a number, a text or another row; possibly several, or nothing. */
		Object[] values(int row, int column);
	}

	/** One row of a table. */
	public static class Row
	{
		private final Map<Integer, Object[]> values = new HashMap<>();

		/** All numbers in this column. */
		public int[] numbers(int column)
		{
			Object[] v = values.get(column);
			int[] numbers = new int[v.length];
			for (int i = 0; i < v.length; i++)
			{
				numbers[i] = (Integer) v[i];
			}
			return numbers;
		}

		/** The number in this column, or -1 when there is none. */
		public int number(int column)
		{
			Object[] v = values.get(column);
			return v.length == 0 ? -1 : (Integer) v[0];
		}

		public String text(int column)
		{
			Object[] v = values.get(column);
			return v.length == 0 ? "" : (String) v[0];
		}
	}

	private final Map<Integer, Map<Integer, Row>> tables = new HashMap<>();

	public GameTables(Source source)
	{
		COLUMNS.forEach((table, columns) ->
		{
			Map<Integer, Row> rows = new LinkedHashMap<>();
			for (int id : source.rows(table))
			{
				Row row = new Row();
				for (int column : columns)
				{
					Object[] values = source.values(id, column);
					row.values.put(column, values == null ? new Object[0] : values);
				}
				rows.put(id, row);
			}
			tables.put(table, rows);
		});
	}

	/** The rows of a table, by the number other tables use for them. */
	public Map<Integer, Row> table(int table)
	{
		return tables.get(table);
	}

	/** In the form that {@link #COLUMNS} describes, to read back as a {@link Source}: table, row, column and values, by tabs. */
	public List<String> toLines()
	{
		List<String> lines = new ArrayList<>();
		COLUMNS.forEach((table, columns) -> tables.get(table).forEach((id, row) ->
		{
			for (int column : columns)
			{
				StringBuilder line = new StringBuilder().append(table).append('\t').append(id).append('\t').append(column);
				for (Object v : row.values.get(column))
				{
					line.append('\t').append(v instanceof String ? "s" : "n").append(v);
				}
				lines.add(line.toString());
			}
		}));
		return lines;
	}
}
