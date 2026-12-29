package dev.seedhorizon;

import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.carver.CaveWorldCarver;

/**
 * Digs the tunnels of one starting chunk into a square of chunks. Block for block the same as the game, which follows each
 * tunnel anew for every chunk it may touch; here all chunks are served on a single way through it.
 */
final class Digger {
	/** Rows of n bits along x, by height above minY and then z. n is 16 or 64. */
	final long[] bits;
	private final int x0, z0, n, w, minY, low, high;
	boolean any;

	Digger(int x0, int z0, int n, int minY, int low, int high) {
		this.x0 = x0;
		this.z0 = z0;
		this.n = n;
		w = n >> 4;
		this.minY = minY;
		this.low = low;
		this.high = high;
		bits = new long[((high - minY + 1) * n * n >> 6) + 1];
	}

	void set(int x, int y, int z) {
		int i = ((y - minY) * n + z) * n + x;
		bits[i >> 6] |= 1L << i;
		any = true;
	}

	/** Like the random numbers of the game, without its layers around them. */
	private static final class Dice {
		private long state;
		Dice(long seed) { state = (seed ^ 0x5DEECE66DL) & (1L << 48) - 1; }
		private int next(int bits) {
			state = state * 0x5DEECE66DL + 0xBL & (1L << 48) - 1;
			return (int) (state >> 48 - bits);
		}
		int nextInt(int bound) {
			if ((bound & -bound) == bound) return (int) ((long) bound * next(31) >> 31);
			int b, v;
			do {
				b = next(31);
				v = b % bound;
			} while (b - v + (bound - 1) < 0);
			return v;
		}
		float nextFloat() { return next(24) * 5.9604645E-8F; }
		long nextLong() {
			int high = next(32), low = next(32);
			return ((long) high << 32) + low;
		}
	}

	/** context: whatever the height of a cave is chosen with. */
	void caves(CaveWorldCarver c, java.util.function.ToIntFunction<RandomSource> height, RandomSource dice, ChunkPos from) {
		int longest = 16 * (c.getRange() * 2 - 1), all = 0;
		// Chunks further away than the range never see this one.
		for (int i = 0; i < w * w; i++) if (Math.abs((x0 >> 4) + i % w - from.x()) <= 8 && Math.abs((z0 >> 4) + i / w - from.z()) <= 8) all |= 1 << i;
		int count = c.count().sample(dice);
		for (int i = 0; i < count; i++) {
			double x = from.getBlockX(dice.nextInt(16)), y = height.applyAsInt(dice), z = from.getBlockZ(dice.nextInt(16));
			double wide = c.horizontalRadiusMultiplier().sample(dice), high = c.verticalRadiusMultiplier().sample(dice), first = c.startVerticalRadiusMultiplier().sample(dice), floor = c.floorLevel().sample(dice);
			int tunnels = 1;
			if (dice.nextInt(4) == 0) {
				double flat = c.roomVerticalRadiusMultiplier().sample(dice);
				float size = 1 + dice.nextFloat() * 6;
				double r = 1.5 + Mth.sin(1.5707963705062866) * size;
				hollow(all, x + 1, y, z, r, r * flat, floor);
				tunnels += dice.nextInt(4);
			}
			for (int k = 0; k < tunnels; k++) {
				float yaw = dice.nextFloat() * 6.2831855F, pitch = (dice.nextFloat() - .5F) / 4, thick = c.thickness().sample(dice);
				if (c.weirdThicknessBias() && dice.nextInt(10) == 0) thick *= dice.nextFloat() * dice.nextFloat() * 3 + 1;
				int length = longest - dice.nextInt(longest / 4);
				tunnel(all, dice.nextLong(), x, y, z, wide, high, thick, yaw, pitch, 0, length, first, floor);
			}
		}
	}

	/** alive: the chunks that are still in reach. */
	private void tunnel(int alive, long seed, double x, double y, double z, double wide, double high, float thick, float yaw, float pitch, int start, int end, double flat, double floor) {
		var dice = new Dice(seed);
		int fork = dice.nextInt(end / 2) + end / 4;
		boolean steep = dice.nextInt(6) == 0;
		float turn = 0, tilt = 0;
		for (int i = start; i < end; i++) {
			double r = 1.5 + Mth.sin(3.1415927F * i / end) * thick, h = r * flat;
			float level = Mth.cos(pitch);
			x += Mth.cos(yaw) * level;
			y += Mth.sin(pitch);
			z += Mth.sin(yaw) * level;
			pitch *= steep ? .92F : .7F;
			pitch += tilt * .1F;
			yaw += turn * .1F;
			tilt *= .9F;
			turn *= .75F;
			tilt += (dice.nextFloat() - dice.nextFloat()) * dice.nextFloat() * 2;
			turn += (dice.nextFloat() - dice.nextFloat()) * dice.nextFloat() * 4;
			if (i == fork && thick > 1) {
				tunnel(alive, dice.nextLong(), x, y, z, wide, high, dice.nextFloat() * .5F + .5F, yaw - 1.5707964F, pitch / 3, i, end, 1, floor);
				tunnel(alive, dice.nextLong(), x, y, z, wide, high, dice.nextFloat() * .5F + .5F, yaw + 1.5707964F, pitch / 3, i, end, 1, floor);
				return;
			}
			if (dice.nextInt(4) == 0) continue;
			double left = end - i, reach = thick + 2.0F + 16.0F;
			for (int k = 0; k < w * w; k++) {
				if ((alive >> k & 1) == 0) continue;
				double dx = x - (x0 + k % w * 16 + 8), dz = z - (z0 + k / w * 16 + 8);
				if (!(dx * dx + dz * dz - left * left <= reach * reach)) alive &= ~(1 << k);
			}
			if (alive == 0) return;
			hollow(alive, x, y, z, r * wide, h * high, floor);
		}
	}

	private void hollow(int alive, double x, double y, double z, double r, double h, double floor) {
		int y0 = Math.max(Mth.floor(y - h) - 1, low), y1 = Math.min(Mth.floor(y + h) + 1, high);
		if (y1 <= y0) return;
		int xa = Math.max(Mth.floor(x - r) - x0 - 1, 0), xb = Math.min(Mth.floor(x + r) - x0, n - 1), za = Math.max(Mth.floor(z - r) - z0 - 1, 0), zb = Math.min(Mth.floor(z + r) - z0, n - 1);
		for (int bz = za; bz <= zb; bz++) {
			double dz = (z0 + bz + .5 - z) / r;
			for (int bx = xa; bx <= xb; bx++) {
				if ((alive >> (bz >> 4) * w + (bx >> 4) & 1) == 0) continue;
				double dx = (x0 + bx + .5 - x) / r;
				if (dx * dx + dz * dz >= 1) continue;
				for (int by = y1; by > y0; by--) {
					double dy = (by - .5 - y) / h;
					if (dy <= floor || dx * dx + dy * dy + dz * dz >= 1) continue;
					set(bx, by, bz);
				}
			}
		}
	}
}
