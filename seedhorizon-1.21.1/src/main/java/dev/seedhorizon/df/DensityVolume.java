package dev.seedhorizon.df;

import java.util.Arrays;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;

/** A box of evenly spaced places that density functions are asked for, and what is known there already. For one thread. */
public final class DensityVolume {
	public final int nx, ny, nz, x, y, z, sx, sy, sz;
	/** By number of the Cached. */
	private double[][] known = {};
	private DensityVolume flat, corners;
	private Point point;
	/** Whether this is for land close by, where every block counts. */
	boolean fine;
	/** What Eroded asked for last. */
	float[] square;
	int squareX, squareZ;

	public DensityVolume(int nx, int ny, int nz, int x, int y, int z, int sx, int sy, int sz) {
		this.nx = nx;
		this.ny = ny;
		this.nz = nz;
		this.x = x;
		this.y = y;
		this.z = z;
		this.sx = sx;
		this.sy = sy;
		this.sz = sz;
		fine = sx <= 4 && sz <= 4 && nx > 4 && nz > 4 && nx * sx >= 16 && nz * sz >= 16;
	}

	public int indexUnchecked(int ix, int iy, int iz) { return (iz * nx + ix) * ny + iy; }

	int size() { return nx * ny * nz; }

	/** Always the same one, moved. Whoever asks about a place only asks about that same place in this box on the way. */
	Point at(int ix, int iy, int iz) {
		var p = point;
		if (p == null) point = p = new Point(this);
		p.ix = ix;
		p.iy = iy;
		p.iz = iz;
		p.bx = x + ix * sx;
		p.by = y + iy * sy;
		p.bz = z + iz * sz;
		return p;
	}

	static final class Point implements DensityFunction.FunctionContext {
		final DensityVolume volume;
		private int ix, iy, iz, bx, by, bz;

		Point(DensityVolume volume) { this.volume = volume; }

		@Override public int blockX() { return bx; }
		@Override public int blockY() { return by; }
		@Override public int blockZ() { return bz; }
	}

	private double[] known(int id, int size) {
		if (id >= known.length) known = Arrays.copyOf(known, Math.max(id + 1, known.length * 2));
		var k = known[id];
		if (k == null) {
			known[id] = k = new double[size];
			Arrays.fill(k, Double.NaN);
		}
		return k;
	}

	/** The corners of the game's squares of 4 blocks around here, at height 0, with one more at the far sides. */
	private DensityVolume flat() {
		if (flat != null) return flat;
		if (ny == 1 && y == 0 && (sx & 3) == 0 && (sz & 3) == 0 && (x & 3) == 0 && (z & 3) == 0) return flat = this;
		int fx = sx < 4 ? 4 : sx, fz = sz < 4 ? 4 : sz;
		flat = new DensityVolume(sx < 4 ? (x + (nx - 1) * sx >> 2) - (x >> 2) + 2 : nx, 1, sz < 4 ? (z + (nz - 1) * sz >> 2) - (z >> 2) + 2 : nz, x & ~3, 0, z & ~3, fx, 1, fz);
		flat.fine = fine;
		return flat;
	}

	double get(Cached c, Point p) {
		switch (c.kind) {
			case FlatCache -> {
				var f = flat();
				int ix = f == this || sx >= 4 ? p.ix : (p.bx >> 2) - (x >> 2), iz = f == this || sz >= 4 ? p.iz : (p.bz >> 2) - (z >> 2), i = iz * f.nx + ix;
				var k = f.known(c.id, f.nx * f.nz);
				double v = k[i];
				if (v != v) k[i] = v = c.f.compute(f.at(ix, 0, iz));
				return v;
			}
			case Cache2D -> {
				var k = known(c.id, nx * nz);
				int i = p.iz * nx + p.ix;
				double v = k[i];
				if (v != v) k[i] = v = c.f.compute(p);
				return v;
			}
			case Interpolated -> {
				int w = c.wide, h = c.high;
				if (sx % w == 0 && sz % w == 0 && sy % h == 0 && Math.floorMod(x, w) == 0 && Math.floorMod(z, w) == 0 && Math.floorMod(y, h) == 0) return once(c, p);
				var g = corners;
				if (g == null) {
					int cx = Math.floorDiv(x, w), cy = Math.floorDiv(y, h), cz = Math.floorDiv(z, w);
					corners = g = sx > w || sz > w || sy > h ? null : new DensityVolume(Math.floorDiv(x + (nx - 1) * sx, w) - cx + 2, Math.floorDiv(y + (ny - 1) * sy, h) - cy + 2, Math.floorDiv(z + (nz - 1) * sz, w) - cz + 2, cx * w, cy * h, cz * w, w, h, w);
					if (g != null) g.fine = fine;
					// The same squares of 4 blocks: share what is known about them.
					if (g != null && w == 4 && sx < 4 && sz < 4) g.flat = flat();
				}
				// Far apart, the samples are chosen to lie on the grid; where they do not, the exact value does.
				if (g == null) return once(c, p);
				int ix = Math.floorDiv(p.bx, w) - g.x / w, iy = Math.floorDiv(p.by, h) - g.y / h, iz = Math.floorDiv(p.bz, w) - g.z / w;
				double fx = Math.floorMod(p.bx, w) / (double) w, fy = Math.floorMod(p.by, h) / (double) h, fz = Math.floorMod(p.bz, w) / (double) w;
				var k = g.known(c.id, g.size());
				double a = g.edge(c, k, ix, iy, iz, fy);
				if (fx != 0) a = Mth.lerp(fx, a, g.edge(c, k, ix + 1, iy, iz, fy));
				if (fz == 0) return a;
				double b = g.edge(c, k, ix, iy, iz + 1, fy);
				if (fx != 0) b = Mth.lerp(fx, b, g.edge(c, k, ix + 1, iy, iz + 1, fy));
				return Mth.lerp(fz, a, b);
			}
			default -> { return once(c, p); }
		}
	}

	/** Several functions ask for the same one at the same place, right after each other. */
	private double once(Cached c, Point p) {
		var k = known(c.id, 2);
		int i = indexUnchecked(p.ix, p.iy, p.iz);
		if (k[0] == i) return k[1];
		double v = c.f.compute(p);
		k[0] = i;
		return k[1] = v;
	}

	private double edge(Cached c, double[] k, int ix, int iy, int iz, double fy) {
		double a = corner(c, k, ix, iy, iz);
		return fy == 0 ? a : Mth.lerp(fy, a, corner(c, k, ix, iy + 1, iz));
	}

	private double corner(Cached c, double[] k, int ix, int iy, int iz) {
		int i = (iz * nx + ix) * ny + iy;
		double v = k[i];
		if (v != v) k[i] = v = c.f.compute(at(ix, iy, iz));
		return v;
	}
}
