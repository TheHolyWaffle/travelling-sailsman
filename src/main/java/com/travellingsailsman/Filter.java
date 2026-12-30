package com.travellingsailsman;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import net.runelite.api.Quest;

/** Decides whether a chart belongs in the route, and if not, why. */
@Value
@Builder
class Filter
{
	@RequiredArgsConstructor
	enum Reason
	{
		DONE("already charted"),
		REGION("outside your regions"),
		TYPE("chart type turned off"),
		SKIPPED("not ticked"),
		LEVEL("need a higher Sailing level"),
		QUEST("need a quest"),
		GEAR("in water your boat can't handle"),
		BOAT("need a smaller boat"),
		DRINK("drinks you turned off");

		final String label;
	}

	/** Region keys, see {@link #region(Chart)}. */
	Set<String> excludedRegions;
	Set<ChartType> types;
	Set<Integer> skipped;
	int boost;
	DrinkPolicy drinks;
	boolean harmfulDrinks;

	static String region(Chart c)
	{
		return c.getGroup();
	}

	/** Charts on foot are on the Great Conch, except for the one in the Pandemonium's cave. */
	private static boolean needsConch(Chart c)
	{
		return c.onFoot() && c.getLocation().getY() < 5000;
	}

	/** Null when the chart should be in the route. */
	Reason check(Chart c, PlayerState p)
	{
		if (p.getCompleted().contains(c.getId()))
		{
			return Reason.DONE;
		}
		if (excludedRegions.contains(region(c)))
		{
			return Reason.REGION;
		}
		if (!types.contains(c.getType()))
		{
			return Reason.TYPE;
		}
		if (skipped.contains(c.getId()))
		{
			return Reason.SKIPPED;
		}
		Reason lock = lock(c, p);
		if (lock != null)
		{
			return lock;
		}
		Drink d = c.getDrink();
		if (d != null && (d.movesBoat() ? drinks == DrinkPolicy.SKIP : !harmfulDrinks))
		{
			return Reason.DRINK;
		}
		return null;
	}

	/** What the player still has to unlock for this chart, whatever they chose to plan. */
	private Reason lock(Chart c, PlayerState p)
	{
		if (p.getLevel() + boost < c.getLevel())
		{
			return Reason.LEVEL;
		}
		if (!p.getFinished().contains(c.getType().getQuest()) || needsConch(c) && !p.isConchAccess())
		{
			return Reason.QUEST;
		}
		if (c.getHazard() != null && (p.getUnsafe() & c.getHazard().bit()) != 0)
		{
			return Reason.GEAR;
		}
		if (c.isBoatRequired() && p.getBoat() != null && p.getBoat().compareTo(c.getMaxBoat()) > 0)
		{
			return Reason.BOAT;
		}
		return null;
	}

	/**
	 * Tells why none of these charts can be done yet.
	 *
	 * @return null when at least one can, when they are all done, or when it depends on a boat we haven't seen
	 */
	String locked(Collection<Chart> charts, PlayerState p)
	{
		List<String> easiest = null;
		int level = 0;
		for (Chart c : charts)
		{
			if (p.getCompleted().contains(c.getId()))
			{
				continue;
			}
			Reason r = lock(c, p);
			if (r == null || !p.isGearKnown() && (r == Reason.GEAR || r == Reason.BOAT))
			{
				return null;
			}
			List<String> needs = needs(c, p);
			if (easiest == null || needs.size() < easiest.size() || needs.size() == easiest.size() && c.getLevel() < level)
			{
				easiest = needs;
				level = c.getLevel();
			}
		}
		return easiest == null ? null : "Locked: needs " + String.join(" and ", easiest);
	}

	private List<String> needs(Chart c, PlayerState p)
	{
		List<String> needs = new ArrayList<>();
		if (p.getLevel() + boost < c.getLevel())
		{
			needs.add("Sailing level " + c.getLevel());
		}
		if (!p.getFinished().contains(c.getType().getQuest()))
		{
			needs.add("the quest " + c.getType().getQuest().getName());
		}
		if (needsConch(c) && !p.isConchAccess())
		{
			needs.add("the quest " + Quest.TROUBLED_TORTUGANS.getName() + " started");
		}
		if (p.isGearKnown() && c.getHazard() != null && (p.getUnsafe() & c.getHazard().bit()) != 0)
		{
			needs.add(c.getHazard().getGear() + " on your boat");
		}
		if (c.isBoatRequired() && p.getBoat() != null && p.getBoat().compareTo(c.getMaxBoat()) > 0)
		{
			needs.add("a smaller boat");
		}
		return needs;
	}
}
