package dev.seedhorizon;

import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NoiseStack;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

/**
 * The game's noise over a grid of points, down to the last bit the same but with everything that repeats along a row
 * worked out only once. Half of the time for making land goes into this, for the game's own chunks as well.
 */
public final class Noises {
	private Noises() {}

	/** For tests: the game's own way. */
	public static volatile boolean off;

	/** x and z of the 16 directions the game uses. */
	private static final float[] GX = {1, -1, 1, -1, 1, -1, 1, -1, 0, 0, 0, 0, 1, 0, -1, 0}, GY = {1, 1, -1, -1, 0, 0, 0, 0, 1, -1, 1, -1, 1, -1, 1, -1}, GZ = {0, 0, 0, 0, 1, 1, -1, -1, 1, 1, -1, -1, 0, 1, 0, -1};

	private static final double HALF = Math.nextDown(1.6777216E7);

	private static double wrap(double v) { return v >= -HALF && v < HALF ? v : v - Math.floor(v / 3.3554432E7 + .5) * 3.3554432E7; }

	private static float smooth(float v) { return v * v * v * (v * (v * 6 - 15) + 10); }

	private static float lerp(float t, float a, float b) { return a + t * (b - a); }

	/** Whether this is a stack of ordinary layers. */
	public static boolean plain(Noise n) {
		if (!(n instanceof NoiseStack s)) return false;
		for (var l : s.layers) if (l.noise().getClass() != PerlinNoise.class) return false;
		return true;
	}

	private record Wide(double[] px, double[] py, double[] pz, float[] sum) {
		Wide(int n, int ny) { this(new double[n], new double[ny], new double[n], new float[n]); }
	}

	private static final ThreadLocal<Wide> WIDE = ThreadLocal.withInitial(() -> new Wide(4096, 64));

	/** x holds how far each point is moved along x, and takes the result. */
	public static void shifted(Noise noise, DensityBuffer x, DensityBuffer z, DensityVolume v, double xz, double yScale) {
		int nx = v.sizeX(), ny = v.sizeY(), nz = v.sizeZ(), n = nx * ny * nz;
		var w = WIDE.get();
		if (w.sum.length < n || w.py.length < ny) WIDE.set(w = new Wide(Math.max(n, w.sum.length), Math.max(ny, w.py.length)));
		double[] px = w.px, py = w.py, pz = w.pz;
		for (int j = 0; j < ny; j++) py[j] = v.blockY(j) * yScale;
		for (int i = 0; i < nx; i++) {
			double bx = v.blockX(i) * xz;
			for (int k = 0; k < nz; k++) {
				double bz = v.blockZ(k) * xz;
				int at = v.indexUnchecked(i, 0, k);
				for (int j = 0; j < ny; j++, at++) {
					px[at] = bx + x.get(at);
					pz[at] = bz + z.get(at);
				}
			}
		}
		float[] sum = w.sum;
		java.util.Arrays.fill(sum, 0, n, 0);
		for (var layer : ((NoiseStack) noise).layers) {
			var p = (PerlinNoise) layer.noise();
			byte[] perms = p.perms;
			double f = layer.frequency(), ox = p.offsetX, oy = p.offsetY, oz = p.offsetZ;
			float amplitude = layer.amplitude();
			for (int j = 0; j < ny; j++) {
				double y = wrap(py[j] * f) + oy;
				int yc = Mth.floor(y);
				float fy = (float) (y - yc), fy1 = fy - 1, sy = smooth(fy);
				for (int at = j; at < n; at += ny) {
					double wx = wrap(px[at] * f) + ox, wz = wrap(pz[at] * f) + oz;
					int xc = Mth.floor(wx), zc = Mth.floor(wz);
					float fx = (float) (wx - xc), fx1 = fx - 1, fz = (float) (wz - zc), fz1 = fz - 1, sx = smooth(fx), sz = smooth(fz);
					int p0 = perms[xc & 255] & 255, p1 = perms[xc + 1 & 255] & 255;
					int h00 = (perms[p0 + yc & 255] & 255) + zc, h01 = (perms[p0 + yc + 1 & 255] & 255) + zc, h10 = (perms[p1 + yc & 255] & 255) + zc, h11 = (perms[p1 + yc + 1 & 255] & 255) + zc;
					float north = lerp(sy, lerp(sx, dot(perms[h00 & 255], fx, fy, fz), dot(perms[h10 & 255], fx1, fy, fz)), lerp(sx, dot(perms[h01 & 255], fx, fy1, fz), dot(perms[h11 & 255], fx1, fy1, fz)));
					float south = lerp(sy, lerp(sx, dot(perms[h00 + 1 & 255], fx, fy, fz1), dot(perms[h10 + 1 & 255], fx1, fy, fz1)), lerp(sx, dot(perms[h01 + 1 & 255], fx, fy1, fz1), dot(perms[h11 + 1 & 255], fx1, fy1, fz1)));
					sum[at] += amplitude * lerp(sz, north, south);
				}
			}
		}
		for (int i = 0; i < n; i++) x.set(i, sum[i]);
	}

	private static float dot(int g, float x, float y, float z) {
		g &= 15;
		return GX[g] * x + GY[g] * y + GZ[g] * z;
	}

	private record Scratch(int[] yCell, float[] yf, float[] ys, int[] zCell, float[] zf, float[] zs) {
		Scratch(int ny, int nz) { this(new int[ny], new float[ny], new float[ny], new int[nz], new float[nz], new float[nz]); }
	}

	private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(() -> new Scratch(64, 64));

	/** fudge: height of the steps of a smeared noise, or 0 for a plain one. */
	public static void add(byte[] perms, double ox, double oy, double oz, double fudge, DensityBuffer to, DensityVolume v, double xz, double yScale, float amplitude) {
		int nx = v.sizeX(), ny = v.sizeY(), nz = v.sizeZ();
		float[] out = to.asArrayUnsafe();
		// This runs millions of times for a few points each, and clearing fresh memory would be a good part of it.
		var s = SCRATCH.get();
		if (s.yf.length < ny || s.zf.length < nz) SCRATCH.set(s = new Scratch(Math.max(ny, s.yf.length), Math.max(nz, s.zf.length)));
		int[] yCell = s.yCell, zCell = s.zCell;
		float[] yf = s.yf, ys = s.ys, zf = s.zf, zs = s.zs;
		for (int j = 0; j < ny; j++) {
			double raw = v.blockY(j) * yScale, y = wrap(raw) + oy;
			int c = Mth.floor(y);
			double f = y - c;
			yCell[j] = c;
			ys[j] = smooth((float) f);
			if (fudge != 0) f -= Mth.floor((raw >= 0 && raw < f ? raw : f) / fudge + 1.0000000116860974E-7) * fudge;
			yf[j] = (float) f;
		}
		for (int k = 0; k < nz; k++) {
			double z = wrap(v.blockZ(k) * xz) + oz;
			int c = Mth.floor(z);
			zCell[k] = c;
			zf[k] = (float) (z - c);
			zs[k] = smooth(zf[k]);
		}
		if (ny == 1) {
			flat(perms, ox, xz, amplitude, out, v, nx, nz, yCell[0], yf[0], ys[0], zCell, zf, zs);
			return;
		}
		for (int i = 0; i < nx; i++) {
			double x = wrap(v.blockX(i) * xz) + ox;
			int c = Mth.floor(x);
			float fx = (float) (x - c), fx1 = fx - 1, sx = smooth(fx);
			int p0 = perms[c & 255] & 255, p1 = perms[c + 1 & 255] & 255;
			for (int k = 0; k < nz; k++) {
				float fz = zf[k], fz1 = fz - 1, sz = zs[k];
				// Heights lie side by side. Whether x or z comes next differs between versions of the game.
				int zc = zCell[k], last = Integer.MIN_VALUE, at = v.indexUnchecked(i, 0, k);
				float a0 = 0, a1 = 0, a2 = 0, a3 = 0, a4 = 0, a5 = 0, a6 = 0, a7 = 0, b0 = 0, b1 = 0, b2 = 0, b3 = 0, b4 = 0, b5 = 0, b6 = 0, b7 = 0;
				for (int j = 0; j < ny; j++) {
					int yc = yCell[j];
					if (yc != last) {
						int g;
						if (yc == last + 1 && j > 0) {
							// The top of the cell below is the bottom of this one.
							a0 = a2;
							b0 = b2;
							a1 = a3;
							b1 = b3;
							a4 = a6;
							b4 = b6;
							a5 = a7;
							b5 = b7;
						} else {
							int h00 = (perms[p0 + yc & 255] & 255) + zc, h10 = (perms[p1 + yc & 255] & 255) + zc;
							g = perms[h00 & 255] & 15;
							a0 = GX[g] * fx + GZ[g] * fz;
							b0 = GY[g];
							g = perms[h10 & 255] & 15;
							a1 = GX[g] * fx1 + GZ[g] * fz;
							b1 = GY[g];
							g = perms[h00 + 1 & 255] & 15;
							a4 = GX[g] * fx + GZ[g] * fz1;
							b4 = GY[g];
							g = perms[h10 + 1 & 255] & 15;
							a5 = GX[g] * fx1 + GZ[g] * fz1;
							b5 = GY[g];
						}
						last = yc;
						int h01 = (perms[p0 + yc + 1 & 255] & 255) + zc, h11 = (perms[p1 + yc + 1 & 255] & 255) + zc;
						g = perms[h01 & 255] & 15;
						a2 = GX[g] * fx + GZ[g] * fz;
						b2 = GY[g];
						g = perms[h11 & 255] & 15;
						a3 = GX[g] * fx1 + GZ[g] * fz;
						b3 = GY[g];
						g = perms[h01 + 1 & 255] & 15;
						a6 = GX[g] * fx + GZ[g] * fz1;
						b6 = GY[g];
						g = perms[h11 + 1 & 255] & 15;
						a7 = GX[g] * fx1 + GZ[g] * fz1;
						b7 = GY[g];
					}
					float fy = yf[j], fy1 = fy - 1, sy = ys[j];
					float north = lerp(sy, lerp(sx, a0 + b0 * fy, a1 + b1 * fy), lerp(sx, a2 + b2 * fy1, a3 + b3 * fy1));
					float south = lerp(sy, lerp(sx, a4 + b4 * fy, a5 + b5 * fy), lerp(sx, a6 + b6 * fy1, a7 + b7 * fy1));
					out[at++] += amplitude * lerp(sz, north, south);
				}
			}
		}
	}

	/** One layer of points. Many of them in a row lie in the same cell. */
	private static void flat(byte[] perms, double ox, double xz, float amplitude, float[] out, DensityVolume v, int nx, int nz, int yc, float fy, float sy, int[] zCell, float[] zf, float[] zs) {
		float fy1 = fy - 1;
		for (int i = 0; i < nx; i++) {
			double x = wrap(v.blockX(i) * xz) + ox;
			int c = Mth.floor(x);
			float fx = (float) (x - c), fx1 = fx - 1, sx = smooth(fx);
			int p0 = perms[c & 255] & 255, p1 = perms[c + 1 & 255] & 255;
			int q00 = perms[p0 + yc & 255] & 255, q01 = perms[p0 + yc + 1 & 255] & 255, q10 = perms[p1 + yc & 255] & 255, q11 = perms[p1 + yc + 1 & 255] & 255;
			int last = 0;
			float a0 = 0, a1 = 0, a2 = 0, a3 = 0, a4 = 0, a5 = 0, a6 = 0, a7 = 0, b0 = 0, b1 = 0, b2 = 0, b3 = 0, b4 = 0, b5 = 0, b6 = 0, b7 = 0, c0 = 0, c1 = 0, c2 = 0, c3 = 0, c4 = 0, c5 = 0, c6 = 0, c7 = 0;
			for (int k = 0; k < nz; k++) {
				int zc = zCell[k];
				if (k == 0 || zc != last) {
					last = zc;
					int g = perms[q00 + zc & 255] & 15;
					a0 = GX[g] * fx;
					b0 = GY[g] * fy;
					c0 = GZ[g];
					g = perms[q10 + zc & 255] & 15;
					a1 = GX[g] * fx1;
					b1 = GY[g] * fy;
					c1 = GZ[g];
					g = perms[q01 + zc & 255] & 15;
					a2 = GX[g] * fx;
					b2 = GY[g] * fy1;
					c2 = GZ[g];
					g = perms[q11 + zc & 255] & 15;
					a3 = GX[g] * fx1;
					b3 = GY[g] * fy1;
					c3 = GZ[g];
					g = perms[q00 + zc + 1 & 255] & 15;
					a4 = GX[g] * fx;
					b4 = GY[g] * fy;
					c4 = GZ[g];
					g = perms[q10 + zc + 1 & 255] & 15;
					a5 = GX[g] * fx1;
					b5 = GY[g] * fy;
					c5 = GZ[g];
					g = perms[q01 + zc + 1 & 255] & 15;
					a6 = GX[g] * fx;
					b6 = GY[g] * fy1;
					c6 = GZ[g];
					g = perms[q11 + zc + 1 & 255] & 15;
					a7 = GX[g] * fx1;
					b7 = GY[g] * fy1;
					c7 = GZ[g];
				}
				float fz = zf[k], fz1 = fz - 1;
				float north = lerp(sy, lerp(sx, a0 + c0 * fz + b0, a1 + c1 * fz + b1), lerp(sx, a2 + c2 * fz + b2, a3 + c3 * fz + b3));
				float south = lerp(sy, lerp(sx, a4 + c4 * fz1 + b4, a5 + c5 * fz1 + b5), lerp(sx, a6 + c6 * fz1 + b6, a7 + c7 * fz1 + b7));
				out[v.indexUnchecked(i, 0, k)] += amplitude * lerp(zs[k], north, south);
			}
		}
	}
}
