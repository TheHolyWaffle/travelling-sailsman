package com.travellingsailsman;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.coords.WorldPoint;

/**
 * Who can bring your boat over from elsewhere, for a fee. Locations are from the OSRS Wiki. Land's End, Port Piscarilius
 * and Red Rock are missing, because we can't tell whether the player is allowed to dock there.
 */
@Getter
@RequiredArgsConstructor
enum Shipwright
{
	PORT_SARIM(0, 3024, 3204),
	PANDEMONIUM(1, 3058, 2979),
	MUSA_POINT(3, 2946, 3147),
	CATHERBY(6, 2802, 3415),
	BRIMHAVEN(8, 2763, 3227),
	PORT_KHAZARD(10, 2662, 3155),
	CIVITAS(13, 1779, 3125),
	CORSAIR_COVE(14, 2562, 2851),
	ALDARIN(18, 1446, 2965),
	PORT_ROBERTS(21, 1883, 3296),
	RELLEKKA(23, 2638, 3686),
	DEEPFIN_POINT(26, 1937, 2758),
	PRIFDDINAS(29, 2173, 3334);

	/** The dock, by the id the game uses. */
	private final int dock;
	private final int x;
	private final int y;

	WorldPoint getLocation()
	{
		return new WorldPoint(x, y, 0);
	}

	/** The ones this player can dock at. */
	static List<Shipwright> open(PlayerState p, Map<Integer, Dock> docks)
	{
		return Arrays.stream(values()).filter(s -> docks.containsKey(s.dock) && docks.get(s.dock).isOpen(p)).collect(Collectors.toList());
	}
}
