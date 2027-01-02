package com.travellingsailsman;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class OverviewTest
{
	@Test
	public void tellsNearbyStopsApart()
	{
		// a tick is 0.6 seconds
		assertEquals("<5s", Overview.time(0, 3));
		assertEquals("20s", Overview.time(90, 3));
		assertEquals("40s", Overview.time(198, 3));
		assertEquals("1m", Overview.time(300, 3));
		assertEquals("1m 25s", Overview.time(423, 3));
		assertEquals("2m 5s", Overview.time(423, 2));
		assertEquals("9m 55s", Overview.time(2975, 3));
		assertEquals("10m", Overview.time(2995, 3));
		assertEquals("11m", Overview.time(3300, 3));
		assertEquals("2h 5m", Overview.time(37500, 3));
	}
}
