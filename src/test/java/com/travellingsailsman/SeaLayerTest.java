package com.travellingsailsman;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.Constants;
import net.runelite.api.DynamicObject;
import net.runelite.api.GameObject;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Projection;
import net.runelite.api.Renderable;
import net.runelite.api.Scene;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Tile;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.callback.RenderCallback;
import net.runelite.client.callback.RenderCallbackManager;
import org.junit.Before;
import org.junit.Test;

public class SeaLayerTest
{
	private static final int X = 2600;
	private static final int Y = 2800;
	private static final int AROUND = 40;
	private static final int SEA = TestCamera.SEA;
	/** Half the width of everything here. */
	private static final int HALF = 128;

	private final TestCamera camera = new TestCamera(X, Y);
	private final RenderCallbackManager callbacks = new RenderCallbackManager();
	private final SeaLayer layer = new SeaLayer(camera.client, callbacks);
	/** Right past the middle of the view, from west to east. */
	private final Course course = new Course(new double[]{X + 35.5, X + 69.5}, new double[]{Y + 50.5, Y + 50.5}, 12);
	private final Tile[][][] tiles = new Tile[4][Constants.EXTENDED_SCENE_SIZE][Constants.EXTENDED_SCENE_SIZE];
	private final int[][][] heights = new int[4][Constants.EXTENDED_SCENE_SIZE + 1][Constants.EXTENDED_SCENE_SIZE + 1];
	private final int[][][] roofs = new int[4][Constants.EXTENDED_SCENE_SIZE][Constants.EXTENDED_SCENE_SIZE];

	@Before
	public void emptySea()
	{
		for (int[] column : heights[0])
		{
			Arrays.fill(column, SEA);
		}
		Scene scene = TestCamera.scene(tiles, heights);
		when(scene.getRoofs()).thenReturn(roofs);
		when(camera.top.getScene()).thenReturn(scene);
		when(camera.top.getTileHeight(anyInt(), anyInt(), anyInt())).thenReturn(SEA);
	}

	/** A flat square of two by two tiles that is seen from above. Its west and its east side can be at different heights. */
	private static Model square(int west, int east)
	{
		Model model = mock(Model.class);
		when(model.getModel()).thenReturn(model);
		when(model.getVerticesCount()).thenReturn(4);
		when(model.getVerticesX()).thenReturn(new float[]{-HALF, HALF, HALF, -HALF});
		when(model.getVerticesZ()).thenReturn(new float[]{-HALF, -HALF, HALF, HALF});
		when(model.getVerticesY()).thenReturn(new float[]{-west, -east, -east, -west});
		when(model.getFaceCount()).thenReturn(2);
		when(model.getFaceIndices1()).thenReturn(new int[]{0, 0});
		when(model.getFaceIndices2()).thenReturn(new int[]{1, 2});
		when(model.getFaceIndices3()).thenReturn(new int[]{2, 3});
		when(model.getFaceColors3()).thenReturn(new int[2]);
		when(model.getModelHeight()).thenReturn(Math.max(west, east));
		when(model.getBottomY()).thenReturn(-Math.min(west, east));
		when(model.getXYZMag()).thenReturn(182);
		return model;
	}

	private static Tile tile(Renderable thing, int x, int y, int ground)
	{
		GameObject object = mock(GameObject.class);
		when(object.getRenderable()).thenReturn(thing);
		when(object.getX()).thenReturn(x);
		when(object.getY()).thenReturn(y);
		when(object.getZ()).thenReturn(ground);
		when(object.sizeX()).thenReturn(2);
		when(object.sizeY()).thenReturn(2);
		Tile tile = mock(Tile.class);
		when(tile.getGameObjects()).thenReturn(new GameObject[]{object, null});
		return tile;
	}

	/** Puts something in the middle of the line, from the tile before this one to the end of this one. */
	private void place(Renderable thing, int level, int x)
	{
		tiles[level][x + AROUND][50 + AROUND] = tile(thing, x * 128, 50 * 128 + 64, SEA);
	}

	private BufferedImage draw()
	{
		BufferedImage screen = new BufferedImage(TestCamera.WIDTH, TestCamera.WIDTH, BufferedImage.TYPE_INT_ARGB_PRE);
		Graphics2D g = screen.createGraphics();
		g.setColor(Color.GREEN);
		g.fillRect(0, 0, TestCamera.WIDTH, 100);
		Path2D line = new Path2D.Double();
		Point2D from = GameView.onCanvas(camera.client, X + 35.5, Y + 50.5);
		Point2D to = GameView.onCanvas(camera.client, X + 69.5, Y + 50.5);
		line.moveTo(from.getX(), from.getY());
		line.lineTo(to.getX(), to.getY());
		Graphics2D sea = layer.start();
		sea.setColor(Color.RED);
		sea.setStroke(new BasicStroke(5));
		sea.draw(line);
		sea.dispose();
		layer.add(course, 0);
		layer.mark(line);
		layer.show(g);
		g.dispose();
		return screen;
	}

	/** For each tile along the line, whether it is visible: a dash is a piece of line. */
	private String line()
	{
		BufferedImage screen = draw();
		assertEquals("what others drew stays", Color.GREEN.getRGB(), screen.getRGB(400, 50));
		StringBuilder out = new StringBuilder();
		for (int x = 40; x < 60; x++)
		{
			Point2D p = GameView.onCanvas(camera.client, X + x + 0.5, Y + 50.5);
			out.append(screen.getRGB((int) p.getX(), (int) p.getY()) == Color.RED.getRGB() ? '-' : ' ');
		}
		return out.toString();
	}

	@Test
	public void showsAllOfTheLineWhenNothingIsInFront()
	{
		assertEquals("--------------------", line());
	}

	@Test
	public void hidesWhatIsBehindAnObject()
	{
		place(square(10, 10), 0, 50);
		assertEquals("---------  ---------", line());
		tiles[0][50 + AROUND][50 + AROUND] = null;
		assertEquals("nothing stays hidden", "--------------------", line());
	}

	@Test
	public void hidesWhatIsBehindSomethingThatReachesPastTheCamera()
	{
		// a ramp with its high end a bit above the camera
		place(square(7100, 10), 0, 50);
		assertEquals("-----      ---------", line());
	}

	@Test
	public void showsTheLineOverWhatIsUnderWater()
	{
		place(square(-10, -10), 0, 50);
		assertEquals("--------------------", line());
		// its eastern half sticks out
		place(square(-10, 10), 0, 50);
		assertEquals("---------- ---------", line());
	}

	@Test
	public void showsTheLineThroughWhatIsNotDrawn()
	{
		Model model = square(10, 10);
		place(model, 0, 50);
		when(model.getFaceTransparencies()).thenReturn(new byte[]{(byte) 200, (byte) 200});
		assertEquals("nearly transparent", "--------------------", line());
		when(model.getFaceTransparencies()).thenReturn(new byte[]{50, 50});
		assertEquals("nearly solid", "---------  ---------", line());
		when(model.getFaceColors3()).thenReturn(new int[]{-2, -2});
		assertEquals("no colour", "--------------------", line());
		when(model.getFaceColors3()).thenReturn(new int[2]);
		when(model.getFaceIndices2()).thenReturn(new int[]{2, 3});
		when(model.getFaceIndices3()).thenReturn(new int[]{1, 2});
		assertEquals("seen from behind", "--------------------", line());
	}

	@Test
	public void showsTheLineWhereARoofMayBeHidden()
	{
		place(square(10, 10), 1, 50);
		assertEquals("---------  ---------", line());
		roofs[0][50 + AROUND][50 + AROUND] = 3;
		assertEquals("--------------------", line());
	}

	@Test
	public void hidesWhatIsBehindLand()
	{
		Tile hill = mock(Tile.class);
		SceneTilePaint grass = mock(SceneTilePaint.class);
		when(hill.getSceneTilePaint()).thenReturn(grass);
		when(hill.getGameObjects()).thenReturn(new GameObject[0]);
		tiles[0][45 + AROUND][50 + AROUND] = hill;
		assertEquals("the sea itself", "--------------------", line());
		for (int i = 0; i < 4; i++)
		{
			heights[0][45 + AROUND + (i & 1)][50 + AROUND + (i >> 1)] = SEA - 20;
		}
		assertEquals("----- --------------", line());
		when(grass.getNeColor()).thenReturn(12345678);
		assertEquals("not drawn", "--------------------", line());
	}

	@Test
	public void showsTheLineWhereATileIsNotDrawn()
	{
		// two triangles: the first is east of the diagonal, which crosses the line between the two tiles
		SceneTileModel ground = mock(SceneTileModel.class);
		when(ground.getVertexX()).thenReturn(new int[]{45 * 128, 47 * 128, 47 * 128, 45 * 128});
		when(ground.getVertexZ()).thenReturn(new int[]{49 * 128, 49 * 128, 52 * 128, 52 * 128});
		when(ground.getVertexY()).thenReturn(new int[]{SEA - 20, SEA - 20, SEA - 20, SEA - 20});
		when(ground.getFaceX()).thenReturn(new int[]{0, 0});
		when(ground.getFaceY()).thenReturn(new int[]{1, 2});
		when(ground.getFaceZ()).thenReturn(new int[]{2, 3});
		when(ground.getTriangleColorA()).thenReturn(new int[2]);
		Tile shore = mock(Tile.class);
		when(shore.getSceneTileModel()).thenReturn(ground);
		when(shore.getGameObjects()).thenReturn(new GameObject[0]);
		tiles[0][45 + AROUND][50 + AROUND] = shore;
		assertEquals("-----  -------------", line());
		when(ground.getTriangleColorA()).thenReturn(new int[]{0, 12345678});
		assertEquals("------ -------------", line());
		when(ground.getTriangleColorA()).thenReturn(new int[]{12345678, 12345678});
		assertEquals("--------------------", line());
	}

	@Test
	public void hidesWhatIsBehindACreature()
	{
		Model model = square(10, 10);
		NPC kraken = mock(NPC.class);
		when(kraken.getModel()).thenReturn(model);
		when(kraken.getModelHeight()).thenReturn(10);
		LocalPoint at = new LocalPoint(55 * 128, 50 * 128 + 64, camera.top);
		when(kraken.getLocalLocation()).thenReturn(at);
		when(kraken.getWorldView()).thenReturn(camera.top);
		// 3 by 3 tiles
		when(kraken.getFootprintSize()).thenReturn(3 * 128);
		TestCamera.contains(camera.top, List.of(kraken), List.of());
		assertEquals("--------------  ----", line());
		RenderCallback hider = new RenderCallback()
		{
			@Override
			public boolean addEntity(Renderable renderable, boolean ui)
			{
				return false;
			}
		};
		callbacks.register(hider);
		assertEquals("another plugin hides it", "--------------------", line());
	}

	@Test
	public void hidesWhatIsBehindABoat()
	{
		// its deck has its own coordinates
		WorldView deck = mock(WorldView.class);
		when(deck.getSizeX()).thenReturn(8);
		when(deck.getSizeY()).thenReturn(8);
		Tile[][][] planks = new Tile[4][8][8];
		planks[0][4][4] = tile(square(10, 10), 4 * 128, 4 * 128, 0);
		Scene scene = TestCamera.scene(planks, new int[4][9][9]);
		when(deck.getScene()).thenReturn(scene);
		TestCamera.contains(deck, List.of(), List.of());
		Projection sailing = mock(Projection.class);
		when(sailing.project(anyFloat(), anyFloat(), anyFloat(), any())).thenAnswer(i ->
		{
			float[] out = i.getArgument(3);
			out[0] = i.<Float>getArgument(0) + 41 * 128;
			out[1] = i.<Float>getArgument(1) + SEA;
			out[2] = i.<Float>getArgument(2) + 46 * 128 + 64;
			return out;
		});
		when(deck.getMainWorldProjection()).thenReturn(sailing);
		WorldEntity boat = mock(WorldEntity.class);
		when(boat.getWorldView()).thenReturn(deck);
		LocalPoint at = new LocalPoint(45 * 128, 50 * 128 + 64, camera.top);
		when(boat.getLocalLocation()).thenReturn(at);
		TestCamera.contains(camera.top, List.of(), List.of(boat));
		assertEquals("----  --------------", line());
		when(boat.isHiddenForOverlap()).thenReturn(true);
		assertEquals("--------------------", line());
	}

	@Test
	public void onlyMakesMovingModelsNearTheLine()
	{
		DynamicObject flag = mock(DynamicObject.class);
		Model model = square(10, 10);
		when(flag.getModel()).thenReturn(model);
		place(flag, 0, 50);
		assertEquals("---------  ---------", line());
		DynamicObject far = mock(DynamicObject.class);
		tiles[0][50 + AROUND][50 + AROUND] = tile(far, 50 * 128, 90 * 128, SEA);
		assertEquals("--------------------", line());
		verify(far, never()).getModel();

		NPC shark = mock(NPC.class);
		LocalPoint at = new LocalPoint(50 * 128, 80 * 128, camera.top);
		when(shark.getLocalLocation()).thenReturn(at);
		when(shark.getWorldView()).thenReturn(camera.top);
		when(shark.getFootprintSize()).thenReturn(3 * 128);
		TestCamera.contains(camera.top, List.of(shark), List.of());
		assertEquals("--------------------", line());
		verify(shark, never()).getModel();
	}
}
