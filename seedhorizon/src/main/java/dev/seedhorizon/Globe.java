package dev.seedhorizon;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;

/**
 * The ball the distant land lies on. Sea level is its surface, and it touches the flat disc of real chunks around the
 * camera all the way round. A distance on the map becomes a way along the surface, and what stands upright on the map
 * points away from the middle of the ball. radius 0: no ball, everything stays flat. Less than 0: the land lies on the inside
 * of a hollow ball and rises all around; the same formulas hold, with angles below 0.
 */
record Globe(double radius, double flat, double sea, Vec3 cam) {
	/** Beyond a quarter of the way round nothing can be seen any more. */
	private static final double MOST = 1.5;
	/** On the inside one sees nearly all of it. The rest stays open for the sky, and circles there would be tiny. */
	static final double MOST_INSIDE = 2.6;

	private double angle(double way) { return radius == 0 ? 0 : radius > 0 ? Math.clamp((way - flat) / radius, 0, MOST) : Math.clamp((way - flat) / radius, -MOST_INSIDE, 0); }

	/** How far one can see along the surface: to the horizon, and on to peaks that rise above it. */
	static double sight(double radius, double flat, double height, double peak) {
		if (radius < 0) return flat - radius * MOST_INSIDE;
		return flat + radius * Math.min(MOST, Math.acos(radius / (radius + Math.max(24, height))) + Math.acos(radius / (radius + peak)));
	}

	/** Horizontal distance from the camera of a place that far along the surface and that high (Y). */
	double across(double way, double y) {
		double a = angle(way);
		return a == 0 ? way : flat + (radius + y - sea) * Math.sin(a);
	}

	/** Its height relative to the camera. */
	double up(double way, double y) {
		double a = angle(way);
		if (a == 0) return y - cam.y;
		double s = Math.sin(a / 2);
		return sea - cam.y + (y - sea) * Math.cos(a) - 2 * radius * s * s;
	}

	/** How far something on the sea is from the camera, at least, if it begins and ends that far along the surface. */
	double away(double near, double far) { return Math.min(Math.hypot(across(near, sea), up(near, sea)), Math.hypot(across(far, sea), up(far, sea))); }

	/** How far along the surface one looks in a direction (across and up): to the sea there, or to the horizon if it goes just past. NaN: into the sky. */
	double aim(double side, double up) {
		double top = sea - cam.y;
		if (up != 0 && top / up > 0 && (radius == 0 || top / up * side <= flat)) return top / up * side;
		if (radius == 0) return Double.NaN;
		// In that direction the land is a circle around a point below the edge of the flat disc.
		double cy = top - radius, along = side * flat + up * cy, off = along * along - flat * flat - cy * cy + radius * radius;
		if (radius < 0) {
			double t = along + Math.sqrt(Math.max(0, off));
			return flat - radius * Math.clamp(Math.atan2(t * side - flat, cy - t * up), 0, MOST_INSIDE);
		}
		if (along <= 0) return Double.NaN;
		double t = along - Math.sqrt(Math.max(0, off)), a = Math.atan2(t * side - flat, t * up - cy);
		return flat + radius * Math.clamp(a, 0, MOST);
	}

	/**
	 * Puts a square of the map, given relative to the camera, onto the ball. It touches the ball in its middle. Being a
	 * plain matrix, this works with any shader pack. Null where the world is flat.
	 */
	Matrix4d place(double x, double z) {
		if (radius == 0) return null;
		double way = Math.sqrt(x * x + z * z), a = angle(way);
		if (a == 0) return null;
		double ux = x / way, uz = z / way, sin = Math.sin(a), cos = Math.cos(a), out = flat + radius * sin;
		// Circles around the camera are shorter on the ball than on the map.
		double narrow = out / way, half = Math.sin(a / 2), top = sea - cam.y;
		// Columns: where a step along x, y and z on the map leads.
		var m = new Matrix4d(
			ux * ux * cos + uz * uz * narrow, -ux * sin, ux * uz * (cos - narrow), 0,
			ux * sin, cos, uz * sin, 0,
			ux * uz * (cos - narrow), -uz * sin, uz * uz * cos + ux * ux * narrow, 0,
			0, 0, 0, 1);
		var from = m.transformPosition(new Vector3d(x, top, z));
		m.m30(ux * out - from.x).m31(top - 2 * radius * half * half - from.y).m32(uz * out - from.z);
		return m;
	}

	/** World coordinates of a box around a part of the map after it was placed; m may be null. */
	AABB box(Matrix4d m, double x0, double y0, double z0, double x1, double y1, double z1) {
		if (m == null) return new AABB(x0, y0, z0, x1, y1, z1);
		var b = new double[6];
		box(m, x0, y0, z0, x1, y1, z1, b);
		return new AABB(b[0] + cam.x, b[1] + cam.y, b[2] + cam.z, b[3] + cam.x, b[4] + cam.y, b[5] + cam.z);
	}

	/** The same relative to the camera, and without leaving an object behind. */
	void box(Matrix4d m, double x0, double y0, double z0, double x1, double y1, double z1, double[] out) {
		if (m == null) {
			out[0] = x0 - cam.x;
			out[1] = y0 - cam.y;
			out[2] = z0 - cam.z;
			out[3] = x1 - cam.x;
			out[4] = y1 - cam.y;
			out[5] = z1 - cam.z;
			return;
		}
		double ax = Double.MAX_VALUE, ay = ax, az = ax, bx = -ax, by = -ax, bz = -ax;
		var v = new Vector3d();
		for (int i = 0; i < 8; i++) {
			m.transformPosition(v.set(((i & 1) == 0 ? x0 : x1) - cam.x, ((i & 2) == 0 ? y0 : y1) - cam.y, ((i & 4) == 0 ? z0 : z1) - cam.z));
			ax = Math.min(ax, v.x);
			ay = Math.min(ay, v.y);
			az = Math.min(az, v.z);
			bx = Math.max(bx, v.x);
			by = Math.max(by, v.y);
			bz = Math.max(bz, v.z);
		}
		out[0] = ax;
		out[1] = ay;
		out[2] = az;
		out[3] = bx;
		out[4] = by;
		out[5] = bz;
	}
}
