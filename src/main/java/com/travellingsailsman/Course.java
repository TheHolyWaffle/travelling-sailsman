package com.travellingsailsman;

import com.google.common.primitives.Doubles;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.runelite.api.coords.WorldPoint;

/**
 * A line for a boat to follow, in tiles on the world map where whole numbers are the corners of tiles. It only has the
 * bends a boat can make. Immutable.
 */
class Course
{
	/** How much of the line to look at to see where a boat is along it, in tiles. Further on it may come back to the same place. */
	private static final double WINDOW = 60;

	/** How far apart two lines can be to be drawn as one, in tiles. */
	private static final double JOIN = 1.5;

	private final double[] x;
	private final double[] y;
	/** How far each point is along the line. */
	private final double[] at;
	/** Which way the boat sails at the end. */
	private final int heading;

	Course(double[] x, double[] y, int heading)
	{
		this.x = x;
		this.y = y;
		this.heading = heading;
		at = new double[x.length];
		for (int i = 1; i < x.length; i++)
		{
			at[i] = at[i - 1] + Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
		}
	}

	/** Straight through these points, for where no better line can be found. */
	static Course straight(List<WorldPoint> path)
	{
		return new Course(path.stream().mapToDouble(p -> p.getX() + 0.5).toArray(), path.stream().mapToDouble(p -> p.getY() + 0.5).toArray(), 0);
	}

	/** This one and then the other, which starts where this ends. */
	Course then(Course next)
	{
		double[] xs = new double[x.length + next.x.length - 1];
		double[] ys = new double[xs.length];
		System.arraycopy(x, 0, xs, 0, x.length);
		System.arraycopy(y, 0, ys, 0, y.length);
		System.arraycopy(next.x, 0, xs, x.length - 1, next.x.length);
		System.arraycopy(next.y, 0, ys, y.length - 1, next.y.length);
		return new Course(xs, ys, next.heading);
	}

	/** Whether a boat here can go on along this line: about where it starts, and facing about the same way as before. */
	boolean goesOnFrom(Pilot.Pose boat, Course before)
	{
		int turn = Math.floorMod(boat.getHeading() - before.heading, Hull.HEADINGS);
		return Math.hypot(x[0] - boat.getX(), y[0] - boat.getY()) < JOIN && (turn <= 1 || turn == Hull.HEADINGS - 1);
	}

	double length()
	{
		return at[at.length - 1];
	}

	/** How the boat ends up. */
	Pilot.Pose end()
	{
		return new Pilot.Pose(x[x.length - 1], y[y.length - 1], heading);
	}

	/** How far along the line a boat is that should be near the start of it. */
	double along(double px, double py)
	{
		double closest = Double.MAX_VALUE;
		double along = 0;
		for (int i = 1; i < x.length && at[i - 1] <= WINDOW; i++)
		{
			double length = at[i] - at[i - 1];
			if (length == 0)
			{
				continue;
			}
			double t = Doubles.constrainToRange(((px - x[i - 1]) * (x[i] - x[i - 1]) + (py - y[i - 1]) * (y[i] - y[i - 1])) / (length * length), 0, 1);
			double d = at[i - 1] + length * t;
			double distance = Math.hypot(x[i - 1] + (x[i] - x[i - 1]) * t - px, y[i - 1] + (y[i] - y[i - 1]) * t - py);
			// where it crosses itself the boat is at the first time it gets there
			if (distance < closest - 0.5 || distance < closest && d - along < 5)
			{
				closest = distance;
				along = d;
			}
		}
		return along;
	}

	/** How far along the line the front of a boat is. */
	double bow(Pilot.Pose boat, Hull hull)
	{
		return along(boat.getX(), boat.getY()) + hull.front();
	}

	/** How far a boat is from where it should be. */
	double off(double px, double py)
	{
		double[] p = point(along(px, py));
		return Math.hypot(p[0] - px, p[1] - py);
	}

	/** The x and y this far along the line. */
	double[] point(double d)
	{
		return x.length == 1 ? new double[]{x[0], y[0]} : between(d, next(d));
	}

	/** The index of the first point past this far along, or of the last one. */
	private int next(double d)
	{
		int i = 1;
		while (i < x.length - 1 && at[i] <= d)
		{
			i++;
		}
		return i;
	}

	private double[] between(double d, int i)
	{
		double length = at[i] - at[i - 1];
		double t = length == 0 ? 0 : Doubles.constrainToRange((d - at[i - 1]) / length, 0, 1);
		return new double[]{x[i - 1] + (x[i] - x[i - 1]) * t, y[i - 1] + (y[i] - y[i - 1]) * t};
	}

	/** What is left from this far along. */
	Course after(double d)
	{
		if (d <= 0 || x.length < 2)
		{
			return this;
		}
		int i = next(d);
		double[] from = between(d, i);
		double[] xs = new double[x.length - i + 1];
		double[] ys = new double[xs.length];
		xs[0] = from[0];
		ys[0] = from[1];
		System.arraycopy(x, i, xs, 1, x.length - i);
		System.arraycopy(y, i, ys, 1, y.length - i);
		return new Course(xs, ys, heading);
	}

	/** To draw, in tiles on the world map. */
	Path2D shape()
	{
		Path2D.Double path = new Path2D.Double();
		path.moveTo(x[0], y[0]);
		for (int i = 1; i < x.length; i++)
		{
			path.lineTo(x[i], y[i]);
		}
		return path;
	}

	/** To draw on a map. */
	List<WorldPoint> points()
	{
		List<WorldPoint> points = new ArrayList<>(x.length);
		for (int i = 0; i < x.length; i++)
		{
			points.add(new WorldPoint((int) Math.floor(x[i]), (int) Math.floor(y[i]), 0));
		}
		return Collections.unmodifiableList(points);
	}
}
