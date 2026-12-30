package com.travellingsailsman;

import java.util.Set;
import lombok.Value;

/** How much of the plan is done. Re-planning keeps what was already charted for it. */
@Value
class Progress
{
	static final Progress NONE = new Progress(0, 0);

	int done;
	int total;

	/** @param goals every chart that was ever part of the plan */
	static Progress of(Set<Integer> goals, Set<Integer> completed, Route route)
	{
		int done = (int) goals.stream().filter(completed::contains).count();
		int left = (int) route.getLegs().stream().map(l -> l.getStop().getChart().getId()).distinct().filter(id -> !completed.contains(id)).count();
		return new Progress(done, done + left);
	}

	boolean isFinished()
	{
		return total > 0 && done == total;
	}
}
