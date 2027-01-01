package com.travellingsailsman;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Quest;
import net.runelite.api.coords.WorldPoint;

/**
 * Who can bring your boat over from elsewhere, for a fee. Locations and requirements are from the OSRS Wiki. Land's End,
 * Port Piscarilius and Red Rock are missing, because we can't tell whether the player is allowed to dock there.
 */
@Getter
@RequiredArgsConstructor
enum Shipwright
{
	PORT_SARIM(0, 1, null, 3024, 3204),
	PANDEMONIUM(1, 1, null, 3058, 2979),
	MUSA_POINT(3, 10, null, 2946, 3147),
	CATHERBY(6, 20, null, 2802, 3415),
	BRIMHAVEN(8, 25, null, 2763, 3227),
	PORT_KHAZARD(10, 30, null, 2662, 3155),
	CIVITAS(13, 38, Quest.CHILDREN_OF_THE_SUN, 1779, 3125),
	CORSAIR_COVE(14, 40, Quest.THE_CORSAIR_CURSE, 2562, 2851),
	ALDARIN(18, 46, Quest.CHILDREN_OF_THE_SUN, 1446, 2965),
	PORT_ROBERTS(21, 50, null, 1883, 3296),
	RELLEKKA(23, 62, Quest.THE_FREMENNIK_TRIALS, 2638, 3686),
	DEEPFIN_POINT(26, 67, null, 1937, 2758),
	PRIFDDINAS(29, 70, Quest.SONG_OF_THE_ELVES, 2173, 3334);

	/** The dock, by the id the game uses. */
	private final int dock;
	private final int level;
	/** Null when none is needed. */
	private final Quest quest;
	private final int x;
	private final int y;

	WorldPoint getLocation()
	{
		return new WorldPoint(x, y, 0);
	}

	/** The ones this player can dock at. */
	static List<Shipwright> open(PlayerState p)
	{
		return Arrays.stream(values()).filter(s -> p.getLevel() >= s.level && (s.quest == null || p.getFinished().contains(s.quest))).collect(Collectors.toList());
	}
}
