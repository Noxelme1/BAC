package dev.seedhorizon;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;

/**
 * How high the End stands out at a place. The game looks at 625 points of a noise around it, each of which may hold an
 * island, and takes the highest. Here the nearest come first, and whatever is too far away to matter is never looked at:
 * the same number from a small part of the points.
 */
public final class Islands {
	private Islands() {}

	/** Points of a square, and how many squares there are room for along x and z. A point stands for 16 blocks. */
	private static final int BITS = 3, SIZE = 1 << BITS, ROOM = 64;

	/** Values of 0 have not been worked out yet. */
	private record Square(SimplexNoise noise, int x, int z, double[] values) {}

	/** Threads need not wait for each other: at worst two of them work out the same. */
	private static final AtomicReferenceArray<Square> SQUARES = new AtomicReferenceArray<>(ROOM * ROOM);

	/** The same as noise.getValue(x, z). */
	public static double at(SimplexNoise noise, int x, int z) {
		int sx = x >> BITS, sz = z >> BITS, slot = (sz & ROOM - 1) * ROOM + (sx & ROOM - 1);
		var s = SQUARES.getAcquire(slot);
		if (s == null || s.x != sx || s.z != sz || s.noise != noise) SQUARES.setRelease(slot, s = new Square(noise, sx, sz, new double[SIZE * SIZE]));
		int i = (z & SIZE - 1) * SIZE + (x & SIZE - 1);
		double v = s.values[i];
		if (v == 0) s.values[i] = v = noise.getValue((double) x, (double) z);
		return v;
	}

	/** Points around a place, the nearest first. An island loses at least 9 of its height with every step. */
	private record Around(int[] x, int[] z, float[] away) {}

	private static final int HIGHEST = 80, LOWEST = -100, LEAST = 9;
	private static final Around[] AROUND = new Around[9];
	static {
		for (int k = 0; k < 9; k++) {
			var all = new ArrayList<float[]>();
			for (int i = -12; i <= 12; i++) for (int j = -12; j <= 12; j++) {
				float dx = k % 3 - 1 - i * 2, dz = k / 3 - 1 - j * 2, d = (float) Math.sqrt(dx * dx + dz * dz);
				if (100 - d * LEAST > LOWEST) all.add(new float[] {i, j, d});
			}
			all.sort(Comparator.comparingDouble(p -> p[2]));
			var a = AROUND[k] = new Around(new int[all.size()], new int[all.size()], new float[all.size()]);
			for (int n = 0; n < all.size(); n++) {
				a.x[n] = (int) all.get(n)[0];
				a.z[n] = (int) all.get(n)[1];
				a.away[n] = all.get(n)[2];
			}
		}
	}

	/** x and z in steps of 8 blocks. best is what there is without any island. */
	static float height(SimplexNoise noise, int x, int z, float best) {
		int cx = x / 2, cz = z / 2;
		var a = AROUND[(z % 2 + 1) * 3 + x % 2 + 1];
		for (int n = 0; n < a.x.length; n++) {
			float d = a.away[n];
			// Neither this one nor any after it can be higher. Older versions have places that are not a number, which stay so.
			if (!(100 - d * LEAST > best) || best >= HIGHEST) break;
			long px = (long) cx + a.x[n], pz = (long) cz + a.z[n];
			if (px * px + pz * pz <= 4096) continue;
			float v = 100 - d * ((Math.abs((float) px) * 3439 + Math.abs((float) pz) * 147) % 13 + 9);
			if (v > best && at(noise, (int) px, (int) pz) < -0.9F) best = Math.min(v, HIGHEST);
		}
		return best;
	}

	/** The island in the middle. */
	private static float main(int x, int z) { return Mth.clamp(100 - Mth.sqrt(x * x + z * z) * 8, LOWEST, HIGHEST); }

	/** Results of one thread. The game asks for the same place again for each biome above it. */
	private static final class Known {
		static final int SIZE = 1024;
		final SimplexNoise[] noise = new SimplexNoise[SIZE];
		final int[] x = new int[SIZE], z = new int[SIZE];
		final float[] value = new float[SIZE];
		int calls;
	}

	private static final ThreadLocal<Known> KNOWN = ThreadLocal.withInitial(Known::new);

	/** Whether the game works differently here, as another mod may have changed it. */
	private static volatile boolean foreign;

	public static float height(SimplexNoise noise, int x, int z, Operation<Float> game) {
		if (foreign) return game.call(noise, x, z);
		var known = KNOWN.get();
		int slot = (x * 0x9E3779B1 + z * 0x85EBCA6B) >>> 22;
		if (known.noise[slot] == noise && known.x[slot] == x && known.z[slot] == z) return known.value[slot];
		float v = height(noise, x, z, main(x, z));
		int calls = known.calls++;
		if (calls < 100 || (calls & 4095) == 0) {
			float real = game.call(noise, x, z);
			if (Float.compare(real, v) != 0) {
				foreign = true;
				return real;
			}
		}
		known.noise[slot] = noise;
		known.x[slot] = x;
		known.z[slot] = z;
		return known.value[slot] = v;
	}
}
