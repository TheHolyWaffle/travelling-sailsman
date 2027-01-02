package com.travellingsailsman;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.Builder;
import lombok.Value;
import net.runelite.api.Quest;

/** Decides whether a chart belongs in the route, and if not, why. */
@Value
@Builder
class Filter
{
	enum Reason
	{
		DONE, REGION, TYPE, SKIPPED, LEVEL, QUEST,
		/** It is in water the boat can't handle. */
		GEAR,
		/** It takes a smaller boat. */
		BOAT,
		DRINK
	}

	/** Groups of charts, see {@link Chart#getGroup}. */
	Set<String> excludedRegions;
	Set<ChartType> types;
	Set<Integer> skipped;
	int boost;
	DrinkPolicy drinks;
	boolean harmfulDrinks;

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
		if (excludedRegions.contains(c.getGroup()))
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
		if (p.needsSpare(c))
		{
			return null;
		}
		if (c.getHazard() != null && (p.getUnsafe() & c.getHazard().bit()) != 0)
		{
			return Reason.GEAR;
		}
		if (p.isTooBig(c))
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
		if (p.needsSpare(c))
		{
			return needs;
		}
		if (p.isGearKnown() && c.getHazard() != null && (p.getUnsafe() & c.getHazard().bit()) != 0)
		{
			needs.add(c.getUpgrade().getName() + " on your boat");
		}
		if (p.isTooBig(c))
		{
			needs.add("a smaller boat");
		}
		return needs;
	}
}
