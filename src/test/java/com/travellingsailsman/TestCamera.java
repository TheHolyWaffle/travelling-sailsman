package com.travellingsailsman;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.client.ui.overlay.Overlay;

/** A fake game view that looks straight down at the sea. */
class TestCamera
{
	/** Of the loaded area, in tiles. */
	static final int SIZE = 104;
	/** Of the screen, in pixels. */
	static final int WIDTH = 800;
	static final int SEA = -2000;

	final Client client = mock(Client.class);
	final WorldView top = mock(WorldView.class);

	/** @param x and y of the south-western corner of the loaded area */
	TestCamera(int x, int y)
	{
		int[][][] heights = new int[4][SIZE + 1][SIZE + 1];
		for (int[] column : heights[0])
		{
			Arrays.fill(column, SEA);
		}
		when(top.getTileHeights()).thenReturn(heights);
		when(top.getTileSettings()).thenReturn(new byte[4][SIZE][SIZE]);
		when(top.getSizeX()).thenReturn(SIZE);
		when(top.getSizeY()).thenReturn(SIZE);
		when(top.getBaseX()).thenReturn(x);
		when(top.getBaseY()).thenReturn(y);
		contains(top, List.of(), List.of());
		when(client.getTopLevelWorldView()).thenReturn(top);
		when(client.getExpandedMapLoading()).thenReturn(3);
		when(client.getWorldView(anyInt())).thenReturn(top);
		when(client.getCameraX()).thenReturn(SIZE * 64);
		when(client.getCameraY()).thenReturn(SIZE * 64);
		when(client.getCameraZ()).thenReturn(-9000);
		when(client.getCameraPitch()).thenReturn(4096);
		when(client.getScale()).thenReturn(300);
		when(client.getViewportWidth()).thenReturn(WIDTH);
		when(client.getViewportHeight()).thenReturn(WIDTH);
	}

	/** Where a place on the sea is on the screen. @param x and y in tiles from the south-western corner of the loaded area */
	Point onCanvas(double x, double y)
	{
		return Perspective.localToCanvas(client, (int) (x * Perspective.LOCAL_TILE_SIZE), (int) (y * Perspective.LOCAL_TILE_SIZE), SEA);
	}

	boolean isVisible(Point p)
	{
		return p != null && p.getX() >= 0 && p.getY() >= 0 && p.getX() < WIDTH && p.getY() < WIDTH;
	}

	static Scene scene(Tile[][][] tiles, int[][][] heights)
	{
		Scene scene = mock(Scene.class);
		when(scene.getExtendedTiles()).thenReturn(tiles);
		when(scene.getTileHeights()).thenReturn(heights);
		return scene;
	}

	static void contains(WorldView view, List<NPC> npcs, List<WorldEntity> boats)
	{
		IndexedObjectSet<Player> nobody = set(List.of());
		IndexedObjectSet<NPC> creatures = set(npcs);
		IndexedObjectSet<WorldEntity> entities = set(boats);
		when(view.players()).thenAnswer(i -> nobody);
		when(view.npcs()).thenAnswer(i -> creatures);
		when(view.worldEntities()).thenAnswer(i -> entities);
	}

	@SuppressWarnings("unchecked")
	static <T> IndexedObjectSet<T> set(List<T> all)
	{
		IndexedObjectSet<T> set = mock(IndexedObjectSet.class);
		when(set.iterator()).thenAnswer(i -> all.iterator());
		doCallRealMethod().when(set).forEach(any());
		return set;
	}

	static BufferedImage draw(Overlay overlay)
	{
		BufferedImage image = new BufferedImage(WIDTH, WIDTH, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		overlay.render(g);
		g.dispose();
		return image;
	}

	static boolean isEmpty(Overlay overlay)
	{
		return Arrays.stream(pixels(overlay)).allMatch(p -> p == 0);
	}

	static int[] pixels(Overlay overlay)
	{
		return draw(overlay).getRGB(0, 0, WIDTH, WIDTH, null, 0, WIDTH);
	}
}
