package com.travellingsailsman;

import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import javax.inject.Inject;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.DecorativeObject;
import net.runelite.api.DynamicObject;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.Projection;
import net.runelite.api.Renderable;
import net.runelite.api.Scene;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.callback.RenderCallbackManager;

/**
 * A picture of lines that lie on the sea, without the parts that something in the game is in front of. The sea is level
 * and the camera is above it, so that is whatever covers the same pixel and is above the sea, however far away it is.
 */
class SeaLayer
{
	private static final int TILE = Perspective.LOCAL_TILE_SIZE;
	/** How much of the map the client keeps on each side of the normal area, in tiles. */
	private static final int AROUND = (Constants.EXTENDED_SCENE_SIZE - Constants.SCENE_SIZE) / 2;
	/** The picture is divided in squares of this many pixels, and only the ones with a line in them matter. */
	private static final int CELL = 16;
	/** How far a line reaches to each side, in pixels, with some to spare. */
	private static final int WIDTH = 8;
	/** How often the sides of a triangle can go behind the camera. */
	private static final int CUTS = 2;
	/** How far moving parts can reach outside the tiles that something is on, such as the ropes of a sail. */
	private static final int REACH = 5 * TILE;
	/** Nothing on a boat is higher than this. */
	private static final int MAST = 20 * TILE;
	/** The colours of ground and of parts of models that aren't drawn. */
	private static final int NO_GROUND = 12345678;
	private static final int NO_FACE = -2;

	private final Client client;
	private final RenderCallbackManager callbacks;

	private BufferedImage image;
	private int[] pixels;
	private int width;
	private int height;
	private int columns;
	private boolean[] cells = {};
	/** How many squares above and to the left of each corner have a line in them. */
	private int[] counts = {};
	/** The first and last square with a line in it, for each row of them. */
	private int[] first = {};
	private int[] last = {};

	/** The tiles between the lines and the camera. */
	private final boolean[] between = new boolean[Constants.EXTENDED_SCENE_SIZE * Constants.EXTENDED_SCENE_SIZE];
	private final Set<TileObject> done = Collections.newSetFromMap(new IdentityHashMap<>());

	private GameView.Camera camera;
	/** How high the sea is. Only at the shore can a line be higher. */
	private int sea;
	/** From the boat that is looked at to the world it sails in; null in that world itself. */
	private Projection afloat;
	private final float[] moved = new float[4];
	/**
	 * The corners of a model in the world, and where they are in the picture; not a number when behind the camera. The last
	 * places are for where the edge of the view cuts through a triangle.
	 */
	private double[] x = {};
	private double[] y = {};
	private double[] z = {};
	private double[] px = {};
	private double[] py = {};
	private final double[] flat = new double[2];

	@Inject
	SeaLayer(Client client, RenderCallbackManager callbacks)
	{
		this.client = client;
		this.callbacks = callbacks;
	}

	/** Frees the memory for the picture. */
	void release()
	{
		image = null;
		pixels = null;
	}

	/** What to draw on. Courses have to be announced with {@link #add} and what is drawn of them with {@link #mark}, and {@link #show} has to follow. */
	Graphics2D start()
	{
		if (image == null || width != client.getViewportWidth() || height != client.getViewportHeight())
		{
			width = Math.max(1, client.getViewportWidth());
			height = Math.max(1, client.getViewportHeight());
			image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
			pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
			columns = (width + CELL - 1) / CELL;
			first = new int[(height + CELL - 1) / CELL];
			last = new int[first.length];
			cells = new boolean[columns * first.length];
			counts = new int[(columns + 1) * (first.length + 1)];
		}
		Arrays.fill(cells, false);
		Arrays.fill(first, columns);
		Arrays.fill(last, -1);
		Arrays.fill(between, false);
		camera = new GameView.Camera(client);
		sea = Integer.MIN_VALUE;
		Graphics2D g = image.createGraphics();
		g.translate(-client.getViewportXOffset(), -client.getViewportYOffset());
		return g;
	}

	/** A line on the screen that is drawn. */
	void mark(Path2D line)
	{
		double[] p = new double[6];
		double lastX = 0;
		double lastY = 0;
		for (PathIterator i = line.getPathIterator(null); !i.isDone(); i.next())
		{
			boolean on = i.currentSegment(p) == PathIterator.SEG_LINETO;
			double nextX = p[0] - client.getViewportXOffset();
			double nextY = p[1] - client.getViewportYOffset();
			if (on)
			{
				mark(lastX, lastY, nextX, nextY);
			}
			lastX = nextX;
			lastY = nextY;
		}
	}

	/** The rest of a course from somewhere along it, which is drawn. */
	void add(Course course, double from)
	{
		double[] p = new double[2];
		WorldView top = client.getTopLevelWorldView();
		double cameraX = camera.getX() / TILE + AROUND;
		double cameraY = camera.getY() / TILE + AROUND;
		for (double at = from; at <= course.length(); at++)
		{
			double[] place = course.point(at);
			LocalPoint local = GameView.local(client, place[0], place[1]);
			if (local == null)
			{
				continue;
			}
			int level = GameView.height(client, top, local);
			sea = Math.max(sea, level);
			if (!camera.project(local.getX(), local.getY(), level, p)
				|| Math.abs(p[0] - width / 2.0) > width || Math.abs(p[1] - height / 2.0) > height)
			{
				continue;
			}
			double tileX = place[0] - top.getBaseX() + AROUND;
			double tileY = place[1] - top.getBaseY() + AROUND;
			int steps = (int) Math.ceil(Math.max(Math.abs(cameraX - tileX), Math.abs(cameraY - tileY)));
			for (int i = 0; i <= steps; i++)
			{
				double part = steps == 0 ? 0 : (double) i / steps;
				pass((int) (tileX + (cameraX - tileX) * part), (int) (tileY + (cameraY - tileY) * part));
			}
		}
	}

	/** What is on the tiles next to this one can reach over it. */
	private void pass(int tileX, int tileY)
	{
		int size = Constants.EXTENDED_SCENE_SIZE;
		for (int i = Math.max(0, tileX - 1); i <= Math.min(size - 1, tileX + 1); i++)
		{
			for (int j = Math.max(0, tileY - 1); j <= Math.min(size - 1, tileY + 1); j++)
			{
				between[i * size + j] = true;
			}
		}
	}

	private void mark(double x1, double y1, double x2, double y2)
	{
		// only the part in view: pieces close to the camera can be very long
		double from = 0;
		double to = 1;
		double[][] sides = {{x1, x2 - x1, width}, {y1, y2 - y1, height}};
		for (double[] side : sides)
		{
			if (side[1] == 0)
			{
				if (side[0] < -WIDTH || side[0] > side[2] + WIDTH)
				{
					return;
				}
				continue;
			}
			double a = (-WIDTH - side[0]) / side[1];
			double b = (side[2] + WIDTH - side[0]) / side[1];
			from = Math.max(from, Math.min(a, b));
			to = Math.min(to, Math.max(a, b));
		}
		if (from > to)
		{
			return;
		}
		int steps = (int) Math.ceil(Math.hypot(x2 - x1, y2 - y1) * (to - from) / WIDTH);
		for (int i = 0; i <= steps; i++)
		{
			double at = from + (to - from) * i / Math.max(1, steps);
			int midX = (int) Math.floor(x1 + (x2 - x1) * at);
			int midY = (int) Math.floor(y1 + (y2 - y1) * at);
			for (int row = Math.max(0, midY - WIDTH) / CELL; row <= Math.min(height - 1, midY + WIDTH) / CELL; row++)
			{
				for (int column = Math.max(0, midX - WIDTH) / CELL; column <= Math.min(width - 1, midX + WIDTH) / CELL; column++)
				{
					cells[row * columns + column] = true;
					first[row] = Math.min(first[row], column);
					last[row] = Math.max(last[row], column);
				}
			}
		}
	}

	/** Takes out what is hidden, draws the rest and starts over with an empty picture. */
	void show(Graphics2D g)
	{
		count();
		if (counts[counts.length - 1] == 0)
		{
			// all lines are out of view
			return;
		}
		hideWorld(client.getTopLevelWorldView());
		for (int row = 0; row < first.length; row++)
		{
			int y1 = row * CELL;
			int y2 = Math.min(height, y1 + CELL);
			for (int column = first[row]; column <= last[row]; column++)
			{
				int start = column;
				while (column <= last[row] && cells[row * columns + column])
				{
					column++;
				}
				if (column > start)
				{
					int x1 = start * CELL;
					int x2 = Math.min(width, column * CELL);
					int left = client.getViewportXOffset();
					int above = client.getViewportYOffset();
					g.drawImage(image, left + x1, above + y1, left + x2, above + y2, x1, y1, x2, y2, null);
					for (int line = y1; line < y2; line++)
					{
						Arrays.fill(pixels, line * width + x1, line * width + x2, 0);
					}
				}
			}
		}
	}

	private void hideWorld(WorldView top)
	{
		afloat = null;
		int size = Constants.EXTENDED_SCENE_SIZE;
		for (int i = 0; i < between.length; i++)
		{
			if (between[i])
			{
				hideColumn(top.getScene(), i / size, i % size, AROUND);
			}
		}
		hideActors(top);
		for (WorldEntity boat : top.worldEntities())
		{
			WorldView deck = boat.getWorldView();
			LocalPoint at = boat.getLocalLocation();
			if (deck == null || at == null || boat.isHiddenForOverlap())
			{
				continue;
			}
			afloat = null;
			if (!isOverLine(at.getX(), at.getY(), sea - MAST, sea, Math.hypot(deck.getSizeX(), deck.getSizeY()) * TILE / 2 + REACH))
			{
				continue;
			}
			afloat = deck.getMainWorldProjection();
			for (int i = 0; i < deck.getSizeX(); i++)
			{
				for (int j = 0; j < deck.getSizeY(); j++)
				{
					hideColumn(deck.getScene(), i, j, 0);
				}
			}
			hideActors(deck);
		}
		done.clear();
	}

	private void hideColumn(Scene scene, int tileX, int tileY, int offset)
	{
		Tile[][][] tiles = scene.getExtendedTiles();
		int[][][] roofs = scene.getRoofs();
		for (int level = 0; level < tiles.length; level++)
		{
			// no telling whether a roof is shown, and a line that is visible for no reason is better than one that is missing
			if (tiles[level][tileX][tileY] != null && (level == 0 || roofs == null || roofs[level - 1][tileX][tileY] == 0))
			{
				hideTile(scene, tiles[level][tileX][tileY], tileX, tileY, offset);
			}
		}
	}

	private void hideTile(Scene scene, Tile tile, int tileX, int tileY, int offset)
	{
		SceneTilePaint paint = tile.getSceneTilePaint();
		if (paint != null && paint.getNeColor() != NO_GROUND)
		{
			int[][] heights = scene.getTileHeights()[tile.getRenderLevel()];
			ensure(4);
			for (int i = 0; i < 4; i++)
			{
				int right = i & 1;
				int up = i >> 1;
				place(i, (tileX - offset + right) * TILE, (tileY - offset + up) * TILE, heights[tileX + right][tileY + up]);
			}
			hideTriangle(0, 1, 2);
			hideTriangle(3, 2, 1);
		}
		if (tile.getSceneTileModel() != null)
		{
			hideGround(tile.getSceneTileModel());
		}
		WallObject wall = tile.getWallObject();
		if (wall != null && callbacks.drawObject(scene, wall))
		{
			hidePart(wall, wall.getRenderable1(), 0, 0);
			hidePart(wall, wall.getRenderable2(), 0, 0);
		}
		DecorativeObject decoration = tile.getDecorativeObject();
		if (decoration != null && callbacks.drawObject(scene, decoration))
		{
			hidePart(decoration, decoration.getRenderable(), decoration.getXOffset(), decoration.getYOffset());
			hidePart(decoration, decoration.getRenderable2(), decoration.getXOffset2(), decoration.getYOffset2());
		}
		GroundObject ground = tile.getGroundObject();
		if (ground != null && callbacks.drawObject(scene, ground))
		{
			hidePart(ground, ground.getRenderable(), 0, 0);
		}
		for (GameObject object : tile.getGameObjects())
		{
			// it is on each of its tiles
			if (object != null && done.add(object) && callbacks.drawObject(scene, object))
			{
				hideThing(object.getRenderable(), object.getX(), object.getY(), object.getZ(), object.getModelOrientation(), Math.max(object.sizeX(), object.sizeY()) * TILE);
			}
		}
		if (tile.getBridge() != null)
		{
			hideTile(scene, tile.getBridge(), tileX, tileY, offset);
		}
	}

	/** A tile that is only partly drawn, or has more than one kind of ground. */
	private void hideGround(SceneTileModel ground)
	{
		int[] cornerX = ground.getVertexX();
		int[] cornerY = ground.getVertexZ();
		int[] heights = ground.getVertexY();
		ensure(cornerX.length);
		for (int i = 0; i < cornerX.length; i++)
		{
			place(i, cornerX[i], cornerY[i], heights[i]);
		}
		int[] a = ground.getFaceX();
		int[] b = ground.getFaceY();
		int[] c = ground.getFaceZ();
		for (int i = 0; i < a.length; i++)
		{
			if (ground.getTriangleColorA()[i] != NO_GROUND)
			{
				hideTriangle(a[i], b[i], c[i]);
			}
		}
	}

	private void hidePart(TileObject object, Renderable part, int right, int up)
	{
		hideThing(part, object.getX() + right, object.getY() + up, object.getZ(), 0, TILE);
	}

	private void hideActors(WorldView view)
	{
		view.players().forEach(this::hideActor);
		view.npcs().forEach(this::hideActor);
	}

	private void hideActor(Actor actor)
	{
		LocalPoint at = actor == null ? null : actor.getLocalLocation();
		if (at != null)
		{
			int size = actor.getFootprintSize();
			int ground = Perspective.getFootprintTileHeight(client, at, actor.getWorldView().getPlane(), size);
			if (isNear(actor, at.getX(), at.getY(), ground, size) && callbacks.addEntity(actor, false))
			{
				hideModel(actor.getModel(), at.getX(), at.getY(), ground - actor.getAnimationHeightOffset(), actor.getCurrentOrientation());
			}
		}
	}

	/** @param size of the area that it is on */
	private void hideThing(Renderable part, int atX, int atY, int ground, int turn, int size)
	{
		if (part instanceof Model)
		{
			hideModel((Model) part, atX, atY, ground, turn);
		}
		// making a model that moves takes time
		else if (part instanceof DynamicObject && isNear(part, atX, atY, ground, size))
		{
			hideModel(part.getModel(), atX, atY, ground - part.getAnimationHeightOffset(), turn);
		}
	}

	private boolean isNear(Renderable part, int atX, int atY, int ground, int size)
	{
		int top = ground - part.getAnimationHeightOffset() - part.getModelHeight() - REACH;
		return isOverLine(atX, atY, top, ground + REACH, size / 2.0 + REACH);
	}

	private void hideModel(Model model, int atX, int atY, int ground, int turn)
	{
		if (model == null)
		{
			return;
		}
		model.calculateBoundsCylinder();
		if (!isOverLine(atX, atY, ground - model.getModelHeight(), ground + model.getBottomY(), model.getXYZMag()))
		{
			return;
		}
		int corners = model.getVerticesCount();
		ensure(corners);
		float[] modelX = model.getVerticesX();
		float[] modelY = model.getVerticesZ();
		float[] modelZ = model.getVerticesY();
		float sin = Perspective.SINEF[turn];
		float cos = Perspective.COSINEF[turn];
		for (int i = 0; i < corners; i++)
		{
			place(i, atX + modelX[i] * cos + modelY[i] * sin, atY + modelY[i] * cos - modelX[i] * sin, ground + modelZ[i]);
		}
		int[] a = model.getFaceIndices1();
		int[] b = model.getFaceIndices2();
		int[] c = model.getFaceIndices3();
		int[] colors = model.getFaceColors3();
		byte[] transparencies = model.getFaceTransparencies();
		for (int i = 0; i < model.getFaceCount(); i++)
		{
			// what is more than half transparent doesn't hide anything
			if ((colors == null || colors[i] != NO_FACE) && (transparencies == null || transparencies[i] >= 0))
			{
				hideTriangle(a[i], b[i], c[i]);
			}
		}
	}

	private void ensure(int corners)
	{
		if (x.length < corners + CUTS)
		{
			x = new double[corners * 2 + CUTS];
			y = new double[x.length];
			z = new double[x.length];
			px = new double[x.length];
			py = new double[x.length];
		}
	}

	/** Puts a corner somewhere in the world, or on the boat that is looked at. */
	private void place(int corner, double atX, double atY, double atZ)
	{
		if (afloat != null)
		{
			float[] at = afloat.project((float) atX, (float) atZ, (float) atY, moved);
			atX = at[0];
			atY = at[2];
			atZ = at[1];
		}
		x[corner] = atX;
		y[corner] = atY;
		z[corner] = atZ;
		boolean visible = camera.project(atX, atY, atZ, flat);
		px[corner] = visible ? flat[0] : Double.NaN;
		py[corner] = flat[1];
	}

	/** Whether anything in an upright cylinder can be in front of a line. */
	private boolean isOverLine(double atX, double atY, double top, double bottom, double radius)
	{
		ensure(8);
		double left = Double.MAX_VALUE;
		double right = -Double.MAX_VALUE;
		double up = Double.MAX_VALUE;
		double down = -Double.MAX_VALUE;
		boolean above = false;
		boolean behind = false;
		for (int i = 0; i < 8; i++)
		{
			place(i, atX + ((i & 1) == 0 ? radius : -radius), atY + ((i & 2) == 0 ? radius : -radius), (i & 4) == 0 ? top : bottom);
			above |= z[i] < sea;
			behind |= Double.isNaN(px[i]);
			left = Math.min(left, px[i]);
			right = Math.max(right, px[i]);
			up = Math.min(up, py[i]);
			down = Math.max(down, py[i]);
		}
		return above && (behind || hasLine(left, up, right, down));
	}

	private boolean hasLine(double left, double up, double right, double down)
	{
		if (right < 0 || down < 0 || left >= width || up >= height)
		{
			return false;
		}
		int from = Math.max(0, (int) left / CELL);
		int to = Math.min(width - 1, (int) right) / CELL + 1;
		int above = Math.max(0, (int) up / CELL) * (columns + 1);
		int below = (Math.min(height - 1, (int) down) / CELL + 1) * (columns + 1);
		return counts[below + to] - counts[below + from] - counts[above + to] + counts[above + from] > 0;
	}

	/** Makes {@link #hasLine} fast, because it is asked for every triangle. */
	private void count()
	{
		for (int row = 0; row < first.length; row++)
		{
			int inRow = 0;
			for (int column = 0; column < columns; column++)
			{
				inRow += cells[row * columns + column] ? 1 : 0;
				counts[(row + 1) * (columns + 1) + column + 1] = counts[row * (columns + 1) + column + 1] + inRow;
			}
		}
	}

	private void hideTriangle(int a, int b, int c)
	{
		if (z[a] >= sea && z[b] >= sea && z[c] >= sea)
		{
			return;
		}
		if (!Double.isNaN(px[a] + px[b] + px[c]))
		{
			hideInFront(a, b, c);
		}
		else
		{
			hideCut(a, b, c);
		}
	}

	/** Like {@link #hideTriangle}, for one that is partly behind the camera: only uses the rest. */
	private void hideCut(int a, int b, int c)
	{
		// next to the camera that is most of them
		if (Double.isNaN(px[a]) && Double.isNaN(px[b]) && Double.isNaN(px[c]))
		{
			return;
		}
		int[] corners = {a, b, c};
		int[] shape = new int[4];
		int count = 0;
		int cut = x.length - CUTS;
		for (int i = 0; i < 3; i++)
		{
			int from = corners[i];
			int to = corners[(i + 1) % 3];
			if (!Double.isNaN(px[from]))
			{
				shape[count++] = from;
			}
			if (Double.isNaN(px[from]) != Double.isNaN(px[to]))
			{
				double depth = camera.depth(x[from], y[from], z[from]);
				double part = (GameView.NEAR - depth) / (camera.depth(x[to], y[to], z[to]) - depth);
				x[cut] = x[from] + (x[to] - x[from]) * part;
				y[cut] = y[from] + (y[to] - y[from]) * part;
				z[cut] = z[from] + (z[to] - z[from]) * part;
				camera.project(x[cut], y[cut], z[cut], flat);
				px[cut] = flat[0];
				py[cut] = flat[1];
				shape[count++] = cut++;
			}
		}
		for (int i = 2; i < count; i++)
		{
			hideInFront(shape[0], shape[i - 1], shape[i]);
		}
	}

	/** Takes out what is behind the part of a triangle that is above the sea. All of it has to be in front of the camera. */
	private void hideInFront(int a, int b, int c)
	{
		if (z[a] >= sea && z[b] >= sea && z[c] >= sea
			// seen from behind
			|| (px[b] - px[a]) * (py[c] - py[a]) - (py[b] - py[a]) * (px[c] - px[a]) >= 0
			|| !hasLine(min(px[a], px[b], px[c]), min(py[a], py[b], py[c]), max(px[a], px[b], px[c]), max(py[a], py[b], py[c])))
		{
			return;
		}
		if (z[a] <= sea && z[b] <= sea && z[c] <= sea)
		{
			erase(px[a], py[a], px[b], py[b], px[c], py[c]);
		}
		else
		{
			hideTop(a, b, c);
		}
	}

	/** Like {@link #hideInFront}, for one that is partly below the sea. */
	private void hideTop(int a, int b, int c)
	{
		int[] corners = {a, b, c};
		double[] shapeX = new double[4];
		double[] shapeY = new double[4];
		int count = 0;
		for (int i = 0; i < 3; i++)
		{
			int from = corners[i];
			int to = corners[(i + 1) % 3];
			if (z[from] <= sea)
			{
				shapeX[count] = px[from];
				shapeY[count++] = py[from];
			}
			if (z[from] <= sea != z[to] <= sea)
			{
				double part = (sea - z[from]) / (z[to] - z[from]);
				if (!camera.project(x[from] + (x[to] - x[from]) * part, y[from] + (y[to] - y[from]) * part, sea, flat))
				{
					return;
				}
				shapeX[count] = flat[0];
				shapeY[count++] = flat[1];
			}
		}
		for (int i = 2; i < count; i++)
		{
			erase(shapeX[0], shapeY[0], shapeX[i - 1], shapeY[i - 1], shapeX[i], shapeY[i]);
		}
	}

	/** Like those of Guava, but they don't make an array, which adds up to megabytes per frame. */
	private static double min(double a, double b, double c)
	{
		return Math.min(a, Math.min(b, c));
	}

	private static double max(double a, double b, double c)
	{
		return Math.max(a, Math.max(b, c));
	}

	private void erase(double ax, double ay, double bx, double by, double cx, double cy)
	{
		int from = Math.max(0, (int) Math.ceil(min(ay, by, cy) - 0.5));
		int to = Math.min(height - 1, (int) Math.ceil(max(ay, by, cy) - 0.5) - 1);
		for (int row = from; row <= to; row++)
		{
			if (last[row / CELL] < 0)
			{
				// on to the next row of squares
				row |= CELL - 1;
				continue;
			}
			double at = row + 0.5;
			double left = Double.MAX_VALUE;
			double right = -Double.MAX_VALUE;
			// two of the sides cross this row
			if (ay <= at != by <= at)
			{
				double side = ax + (bx - ax) * (at - ay) / (by - ay);
				left = Math.min(left, side);
				right = Math.max(right, side);
			}
			if (by <= at != cy <= at)
			{
				double side = bx + (cx - bx) * (at - by) / (cy - by);
				left = Math.min(left, side);
				right = Math.max(right, side);
			}
			if (cy <= at != ay <= at)
			{
				double side = cx + (ax - cx) * (at - cy) / (ay - cy);
				left = Math.min(left, side);
				right = Math.max(right, side);
			}
			int start = Math.max(first[row / CELL] * CELL, (int) Math.ceil(left - 0.5));
			int end = Math.min(Math.min(width, (last[row / CELL] + 1) * CELL), (int) Math.ceil(right - 0.5));
			if (start < end)
			{
				Arrays.fill(pixels, row * width + start, row * width + end, 0);
			}
		}
	}
}
