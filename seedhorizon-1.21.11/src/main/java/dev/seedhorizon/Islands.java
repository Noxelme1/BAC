package dev.seedhorizon;

import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;

/**
 * The noise that says where the End has islands. For each chunk the game looks at 625 points of it, nearly all of which the
 * chunk beside it has looked at as well, and it does so for every biome it is asked for. So the points are remembered.
 */
public final class Islands {
	private Islands() {}

	/** Points of a square, and how many squares there are room for along x and z. A point stands for 32 blocks. */
	private static final int SIZE = 32, ROOM = 16;

	private record Square(SimplexNoise noise, int x, int z, double[] values) {}

	/** Squares never change once they are in here, so threads need not wait for each other. */
	private static final AtomicReferenceArray<Square> SQUARES = new AtomicReferenceArray<>(ROOM * ROOM);

	/** The same as noise.getValue(x, z). */
	public static double at(SimplexNoise noise, int x, int z) {
		int sx = x >> 5, sz = z >> 5, slot = (sz & ROOM - 1) * ROOM + (sx & ROOM - 1);
		var s = SQUARES.getAcquire(slot);
		if (s == null || s.x != sx || s.z != sz || s.noise != noise) {
			double[] v = new double[SIZE * SIZE];
			for (int i = 0; i < v.length; i++) v[i] = noise.getValue((double) (sx * SIZE + i % SIZE), (double) (sz * SIZE + i / SIZE));
			SQUARES.setRelease(slot, s = new Square(noise, sx, sz, v));
		}
		return s.values[(z & SIZE - 1) * SIZE + (x & SIZE - 1)];
	}
}
