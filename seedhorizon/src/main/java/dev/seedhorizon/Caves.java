package dev.seedhorizon;

import static dev.seedhorizon.TileData.NONE;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;

/**
 * The part of the caves daylight falls into, seen from the openings: everything else is dark and cannot be seen from
 * outside. Light spreads as in the game, one level less per block, through air worked out by the game's own functions.
 */
final class Caves {
	/** Light of the first block behind an opening. It ends before a neighbouring area does, so areas fit together without a seam. */
	private static final int FIRST = 14, MARGIN = 16, WIDE = Flora.AREA + 2 * MARGIN, BRICKS = WIDE / 16;
	static final int ROCK = 1, AIR = 2, WATER = 3, LAVA = 4;
	private static final Caves NOTHING = new Caves(null, null);

	/** Open blocks per column, lowest first: y + 2048 in bits 20 up, light in 16 to 19, what lies below (ROCK, WATER, LAVA; 0 for more air) in 0 to 2. Null for none. */
	final int[][] open;
	/** Top of the water in columns whose hole goes below the sea: a height, or DRY; plus MOLTEN if it is lava. Null if there are none. */
	final short[] pools;
	static final short DRY = Short.MIN_VALUE + 1, UNKNOWN = Short.MIN_VALUE;
	static final int MOLTEN = 8192;
	/** Added instead if the game closes the hole with rock at this height, as between water and air. */
	static final int RAISED = 16384;

	private Caves(int[][] open, short[] pools) {
		this.open = open;
		this.pools = pools;
	}

	static int y(int entry) { return (entry >>> 20) - 2048; }
	static int light(int entry) { return entry >> 16 & 15; }

	/** What the terrain knows about single blocks. Coordinates are those of the world. */
	interface Rock {
		/** The game's density in a cube of 16 blocks, by y, z, x: rock above 0. */
		float[] brick(int cx, int cy, int cz);
		/** What fills an open block. Slow, so only asked for where light arrives. */
		int fill(int x, int y, int z, float density);
		Flora.Area area(int ax, int az);
	}

	/** Whether there may be air between two heights below the ground of a column. */
	private static boolean mayOpen(Flora.Area a, int i, int from) {
		return a.gap() != null && (a.gap()[i] > from || a.seen()[(i / Flora.AREA / 16) * 4 + i % Flora.AREA / 16] > from);
	}

	/** deep: with every tunnel, however dark, for somebody who is down there. */
	static Caves of(int ax, int az, Rock rock, int minY, int height, int sea, boolean hasWater, boolean deep) {
		int layers = height + 15 >> 4;
		int n = Flora.AREA, x0 = ax * n - MARGIN, z0 = az * n - MARGIN;
		var near = new Flora.Area[9];
		for (int i = 0; i < 9; i++) near[i] = rock.area(ax + i % 3 - 1, az + i / 3 - 1);
		short[] ground = new short[WIDE * WIDE];
		for (int z = 0; z < WIDE; z++) for (int x = 0; x < WIDE; x++) {
			var a = area(near, x, z);
			ground[z * WIDE + x] = (a.rock() == null ? a.ground() : a.rock())[index(x, z)];
		}
		var bricks = new Bricks(rock, x0, z0, minY, layers);
		var light = new byte[BRICKS * BRICKS * layers][];
		var queue = new IntArrayList();
		// Holes in dry land, and from the shore on whatever is not filled by the sea either.
		short[] level = new short[WIDE * WIDE];
		Arrays.fill(level, UNKNOWN);
		if (hasWater) {
			var low = new IntArrayList();
			boolean[] asked = new boolean[WIDE * WIDE];
			for (int i = 0; i < level.length; i++) {
				if (ground[i] == NONE || ground[i] >= sea) continue;
				int x = i % WIDE, z = i / WIDE;
				if (area(near, x, z).dry(index(x, z)) || x > 0 && ground[i - 1] >= sea || x < WIDE - 1 && ground[i + 1] >= sea || z > 0 && ground[i - WIDE] >= sea || z < WIDE - 1 && ground[i + WIDE] >= sea) {
					low.add(i);
					asked[i] = true;
				}
			}
			for (int q = 0; q < low.size(); q++) {
				int i = low.getInt(q), x = i % WIDE, z = i / WIDE;
				boolean dry = area(near, x, z).dry(index(x, z));
				if (!dry && bricks.at(x, sea - 1 - minY, z) == WATER) continue;
				// Down from daylight to the first thing that is not air.
				int y = sea + (dry ? 8 : 0), kind = AIR;
				while (y > ground[i] && (kind = bricks.at(x, y - 1 - minY, z)) == AIR) y--;
				level[i] = kind == WATER ? (short) y : kind == LAVA ? (short) (y + MOLTEN) : y > ground[i] ? (short) (y + RAISED) : DRY;
				if (kind == ROCK) ground[i] = (short) y;
				for (int d = 0; d < 4; d++) {
					int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0), nz = z + (d == 2 ? -1 : d == 3 ? 1 : 0), k = nz * WIDE + nx;
					if (nx < 0 || nz < 0 || nx >= WIDE || nz >= WIDE || asked[k] || ground[k] == NONE || ground[k] >= sea) continue;
					asked[k] = true;
					low.add(k);
				}
			}
		}
		for (int z = 0; z < WIDE; z++) for (int x = 0; x < WIDE; x++) {
			int i = z * WIDE + x, top = ground[i];
			if (top == NONE) continue;
			var a = area(near, x, z);
			for (int d = 0; d < 4; d++) {
				int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0), nz = z + (d == 2 ? -1 : d == 3 ? 1 : 0);
				if (nx < 0 || nz < 0 || nx >= WIDE || nz >= WIDE) continue;
				int from = ground[nz * WIDE + nx];
				if (from == NONE) from = minY;
				if (top - from < 2 || !mayOpen(a, index(x, z), from)) continue;
				// Water keeps the light out, whether it is the sea or a pond in a hole.
				if (hasWater && from < sea) {
					int l = level[nz * WIDE + nx];
					if (l == UNKNOWN) from = sea;
					else if (l != DRY) from = l >= RAISED - 2048 ? from : l >= MOLTEN - 2048 ? l - MOLTEN : l;
				}
				for (int y = top - 2; y >= from; y--) enter(bricks, light, queue, x, y - minY, z, FIRST);
			}
		}
		for (int k = 0; k < queue.size(); k++) {
			int p = queue.getInt(k), x = p & 127, z = p >> 7 & 127, y = (p >> 14) + minY;
			int l = light[brick(x, y - minY, z)][cell(x, y - minY, z)] - 1;
			if (l < 1) continue;
			for (int d = 0; d < 6; d++) {
				int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0), ny = y + (d == 4 ? -1 : d == 5 ? 1 : 0), nz = z + (d == 2 ? -1 : d == 3 ? 1 : 0);
				if (nx < 0 || nz < 0 || nx >= WIDE || nz >= WIDE || ny < minY || ny >= ground[nz * WIDE + nx]) continue;
				enter(bricks, light, queue, nx, ny - minY, nz, l);
			}
		}
		int[][] open = null;
		if (deep || !queue.isEmpty()) {
			var column = new IntArrayList();
			for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
				int wx = x + MARGIN, wz = z + MARGIN, top = ground[wz * WIDE + wx];
				column.clear();
				for (int by = 0; by < layers && minY + by * 16 < top; by++) {
					var lit = light[by * BRICKS * BRICKS + (wz >> 4) * BRICKS + (wx >> 4)];
					if (lit == null && !deep) continue;
					for (int h = by * 16; h < by * 16 + 16 && minY + h < top; h++) {
						int l = lit == null ? 0 : lit[cell(wx, h, wz)];
						if (l == 0 && (!deep || bricks.at(wx, h, wz) != AIR)) continue;
						int below = 0;
						boolean on = !column.isEmpty() && y(column.getInt(column.size() - 1)) == minY + h - 1;
						if (!on) below = h == 0 ? ROCK : Math.max(ROCK, bricks.at(wx, h - 1, wz));
						// Air that is too dark ends in rock.
						if (below == AIR) below = ROCK;
						column.add(minY + h + 2048 << 20 | l << 16 | below);
					}
				}
				if (column.isEmpty()) continue;
				if (open == null) open = new int[n * n][];
				open[z * n + x] = column.toIntArray();
			}
		}
		short[] pools = null;
		for (int i = 0; i < n * n; i++) {
			int l = level[(i / n + MARGIN) * WIDE + i % n + MARGIN];
			if (l == UNKNOWN) continue;
			if (pools == null) Arrays.fill(pools = new short[n * n], UNKNOWN);
			pools[i] = (short) l;
		}
		return open == null && pools == null ? NOTHING : new Caves(open, pools);
	}

	/** A column that is also open where a structure is. a may be null; top: the ground. */
	static int[] join(int[] a, int[] b, int top) {
		var out = new IntArrayList();
		int i = 0, k = 0, n = a == null ? 0 : a.length;
		while (i < n || k < b.length) {
			int from = i < n ? a[i] >>> 20 : 4096, other = k < b.length ? b[k] >>> 20 : 4096, y = Math.min(from, other);
			boolean on = !out.isEmpty() && out.getInt(out.size() - 1) >>> 20 == y - 1;
			int below = on ? 0 : from == y && (a[i] & 0xFFFF) != 0 ? a[i] & 0xFFFF : ROCK, light = from == y ? a[i] & 0xF0000 : 0;
			if (from == y) i++;
			if (other == y) k++;
			if (y - 2048 < top) out.add(y << 20 | light | below);
		}
		return out.isEmpty() ? null : out.toIntArray();
	}

	private static Flora.Area area(Flora.Area[] near, int x, int z) { return near[(z + Flora.AREA - MARGIN) / Flora.AREA * 3 + (x + Flora.AREA - MARGIN) / Flora.AREA]; }
	private static int index(int x, int z) { return (z - MARGIN & 63) * Flora.AREA + (x - MARGIN & 63); }
	private static int brick(int x, int h, int z) { return (h >> 4) * BRICKS * BRICKS + (z >> 4) * BRICKS + (x >> 4); }
	private static int cell(int x, int h, int z) { return (h & 15) << 8 | (z & 15) << 4 | x & 15; }

	private record Bricks(Rock rock, int x0, int z0, int minY, float[][] density, byte[][] kinds) {
		Bricks(Rock rock, int x0, int z0, int minY, int layers) { this(rock, x0, z0, minY, new float[BRICKS * BRICKS * layers][], new byte[BRICKS * BRICKS * layers][]); }

		int at(int x, int h, int z) {
			int b = brick(x, h, z), c = cell(x, h, z);
			if (density[b] == null) {
				density[b] = rock.brick(x0 + x >> 4, h >> 4, z0 + z >> 4);
				kinds[b] = new byte[4096];
			}
			float d = density[b][c];
			if (d > 0) return ROCK;
			if (kinds[b][c] == 0) kinds[b][c] = (byte) rock.fill(x0 + x, minY + h, z0 + z, d);
			return kinds[b][c];
		}
	}

	private static void enter(Bricks bricks, byte[][] light, IntArrayList queue, int x, int h, int z, int l) {
		int b = brick(x, h, z), c = cell(x, h, z);
		if (light[b] != null && light[b][c] != 0 || bricks.at(x, h, z) != AIR) return;
		if (light[b] == null) light[b] = new byte[4096];
		light[b][c] = (byte) l;
		queue.add(h << 14 | z << 7 | x);
	}
}
