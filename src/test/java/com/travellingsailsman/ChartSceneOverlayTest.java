package com.travellingsailsman;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.Point;
import net.runelite.api.TileObject;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.Before;
import org.junit.Test;

public class ChartSceneOverlayTest
{
	private static final int ICON = Color.MAGENTA.getRGB();

	private final Map<Chart, GameObject> objects = new HashMap<>();
	private final TravellingSailsmanPlugin plugin = mock(TravellingSailsmanPlugin.class);
	private final ModelOutlineRenderer outlines = mock(ModelOutlineRenderer.class);
	private TestCamera camera;
	/** The setting of the GPU plugin for extra map on each side, in chunks of 8 tiles. */
	private int expanded = 3;

	@Before
	public void nothingIsLoaded()
	{
		when(plugin.getObjects()).thenReturn(objects);
		when(plugin.getNpcs()).thenReturn(Map.of());
		when(plugin.reach(any())).thenAnswer(i -> objects.isEmpty() ? Reach.of(camera.client, i.<Chart>getArgument(0)) : Reach.of(objects.values().iterator().next(), i.getArgument(0)));
	}

	/** What is drawn for this stop, with the south-western corner of the loaded area this far from its chart. */
	private int[] look(Stop stop, int dx, int dy)
	{
		camera = new TestCamera(stop.getChart().getLocation().getX() - dx, stop.getChart().getLocation().getY() - dy);
		when(camera.client.getExpandedMapLoading()).thenReturn(expanded);
		when(plugin.getRoute()).thenReturn(new Route(List.of(new Route.Leg(stop, List.of(), 0))));
		AsyncBufferedImage icon = new AsyncBufferedImage(mock(ClientThread.class), 36, 32, BufferedImage.TYPE_INT_ARGB);
		for (int x = 0; x < 36; x++)
		{
			for (int y = 0; y < 32; y++)
			{
				icon.setRGB(x, y, ICON);
			}
		}
		ItemManager items = mock(ItemManager.class);
		when(items.getImage(anyInt())).thenReturn(icon);
		return TestCamera.pixels(TestCamera.draw(new ChartSceneOverlay(camera.client, plugin, new TravellingSailsmanConfig()
		{
		}, items, outlines)));
	}

	private static long icons(int[] pixels)
	{
		return Arrays.stream(pixels).filter(p -> p == ICON).count();
	}

	@Test
	public void showsAChartBeforeItsObjectIsLoaded()
	{
		// a crate of 2x2, a wreck of 3x7
		for (Chart c : List.of(TestWorld.DATA.getCharts().get(333), TestWorld.DATA.getCharts().stream().filter(c -> c.getHeight() == 7).findFirst().get()))
		{
			objects.clear();
			int[] before = look(TestWorld.stop(c), 50, 50);
			assertEquals(c.getName(), 36 * 32, icons(before));
			verify(outlines, never()).drawOutline(any(TileObject.class), anyInt(), any(), anyInt());

			// the border of the area is where the chart gets in reach
			Point on = camera.onCanvas(50 - c.getType().getReach(), 50 + c.getHeight() / 2.0);
			assertFalse(c.getName(), Stream.of(-1, 0, 1).allMatch(dx -> before[on.getY() * TestCamera.WIDTH + on.getX() + dx] == 0));

			GameObject object = mock(GameObject.class);
			LocalPoint middle = new LocalPoint(50 * 128 + c.getWidth() * 64, 50 * 128 + c.getHeight() * 64, camera.top);
			when(object.getLocalLocation()).thenReturn(middle);
			when(object.sizeX()).thenReturn(c.getWidth());
			when(object.sizeY()).thenReturn(c.getHeight());
			objects.put(c, object);
			assertArrayEquals("only the model is new", before, look(TestWorld.stop(c), 50, 50));
			verify(outlines).drawOutline(eq(object), eq(4), any(), eq(3));
			org.mockito.Mockito.clearInvocations(outlines);
		}
	}

	@Test
	public void showsChartsPastTheLoadedArea()
	{
		Chart c = TestWorld.DATA.getCharts().get(333);
		assertEquals(36 * 32, icons(look(TestWorld.stop(c), -10, 50)));
		expanded = 1;
		assertEquals("that part of the map isn't loaded", 0, Arrays.stream(look(TestWorld.stop(c), -10, 50)).filter(p -> p != 0).count());
	}

	@Test
	public void outlinesTheGangplankToLeaveTheBoatBy()
	{
		Stop stop = TestWorld.stop(TestWorld.DATA.getCharts().get(333));
		look(stop, 50, 50);
		verify(outlines, never()).drawOutline(any(TileObject.class), anyInt(), any(), anyInt());
		GroundObject gangplank = mock(GroundObject.class);
		when(plugin.gangplank()).thenReturn(gangplank);
		look(stop, 50, 50);
		verify(outlines).drawOutline(eq((TileObject) gangplank), anyInt(), any(), anyInt());
	}

	@Test
	public void showsOnlyTheEndOnceTheDuckSwims()
	{
		Chart duck = TestWorld.DATA.getCharts().get(328);
		Stop end = Stop.of(duck, Stop.Stage.DUCK_RELEASED, TestWorld.maxed().build()).get(0);
		// both places are in view
		int[] before = look(TestWorld.stop(duck), 10, 80);
		int[] after = look(end, 10, 80);
		assertEquals(36 * 32, icons(before));
		assertEquals(36 * 32, icons(after));
		for (int i = 0; i < before.length; i++)
		{
			assertFalse("not where it was released", before[i] == ICON && after[i] == ICON);
		}
	}
}
