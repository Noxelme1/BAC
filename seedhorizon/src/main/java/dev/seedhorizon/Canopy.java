package dev.seedhorizon;

import java.util.Arrays;

/**
 * The trees of 64x64 blocks as seen from afar: for each cell of 8 and of 16 blocks one crown, that of the tree whose trunk
 * stands there, or of all that do. It is as wide and as high as the real one and reaches into the cells around, so no tree
 * is cut. Two boxes, a wide one and what rises above it, on a trunk.
 */
final class Canopy {
	static final int AREA = 64;
	/** Crowns are at most 16 blocks wide and reach over their trunk, so they begin less than this far outside of its cell. */
	private static final int OUT = 16;
	/** Leaves this far from a trunk do not belong to it. */
	private static final int REACH = 8;
	static final Canopy NONE = new Canopy((Woods) null);
	private static final int NOWHERE = Short.MIN_VALUE;

	/**
	 * The boxes of the 8x8 small cells, then of the 4x4 big ones, without heights; 0 for none. A box in 32 bits: height | width - 1 << 8 |
	 * depth - 1 << 12 | x << 16 | z << 21 | bottom << 26. All in blocks, heights above the ground or water; at 32 blocks per cell
	 * everything sideways counts double.
	 */
	private final int[] box = new int[80], tint = new int[80];
	/** The rest, never 0 for real trees: x and z of the trunk, 31 for none | upper box: width - 1 << 10 | depth - 1 << 14 | x and z in the lower one << 18, << 22 | how much higher << 26. */
	private final int[] more = new int[80];
	private final short[] top = new short[80], foot = new short[80], root = new short[80], look = new short[80];

	static int box(int high, int w, int d, int x, int z) { return high | w - 1 << 8 | d - 1 << 12 | x + OUT << 16 | z + OUT << 21; }
	static int high(int c) { return c & 255; }
	static int width(int c) { return (c >> 8 & 15) + 1; }
	static int depth(int c) { return (c >> 12 & 15) + 1; }
	static int x(int c) { return (c >> 16 & 31) - OUT; }
	static int z(int c) { return (c >> 21 & 31) - OUT; }
	static int foot(int c) { return c >>> 26; }
	static int trunkX(int m) { return m & 31; }
	static int trunkZ(int m) { return m >> 5 & 31; }
	static boolean trunk(int m) { return m != 0 && (m & 31) != 31; }
	static int peakWidth(int m) { return (m >> 10 & 15) + 1; }
	static int peakDepth(int m) { return (m >> 14 & 15) + 1; }
	static int peakX(int m) { return m >> 18 & 15; }
	static int peakZ(int m) { return m >> 22 & 15; }
	static int peak(int m) { return m >>> 26; }

	/** trees: relative to the corner of the area. */
	Canopy(Voxels trees) { this(trees == null || trees.size() == 0 ? null : new Woods(trees, AREA)); }

	Canopy(Woods w) {
		if (w == null) return;
		for (int z = 0; z < 8; z++) for (int x = 0; x < 8; x++) keep(w.cell(x * 8, z * 8, 8), x * 8, z * 8, z * 8 + x);
		for (int z = 0; z < 4; z++) for (int x = 0; x < 4; x++) keep(w.cell(x * 16, z * 16, 16), x * 16, z * 16, 64 + z * 4 + x);
	}

	private void keep(Shape s, int cx, int cz, int to) {
		if (s == null) return;
		box[to] = box(0, s.x1 - s.x0 + 1, s.z1 - s.z0 + 1, s.x0 - cx, s.z0 - cz);
		more[to] = (s.tx < 0 ? 31 | 31 << 5 : s.tx - cx | s.tz - cz << 5) | s.px1 - s.px0 << 10 | s.pz1 - s.pz0 << 14 | s.px0 - s.x0 << 18 | s.pz0 - s.z0 << 22 | s.peak << 26;
		top[to] = (short) s.top;
		foot[to] = (short) s.foot;
		root[to] = (short) s.root;
		look[to] = s.look;
		tint[to] = s.tint;
	}

	/** x and z are blocks within the area. */
	static int index(int cell, int x, int z) { return cell == 8 ? z / 8 * 8 + x / 8 : 64 + z / 16 * 4 + x / 16; }

	int more(int k) { return more[k]; }
	int tint(int k) { return tint[k]; }
	short look(int k) { return look[k]; }

	/** A box with its heights above the foot of its trunk, or above g if it has none. 0 for none. */
	int above(int k, int g) {
		if (box[k] == 0) return 0;
		if (root[k] != NOWHERE) g = root[k];
		int h = Math.clamp(top[k] - g, 1, 255);
		return box[k] | h | Math.clamp(foot[k] - g, 0, Math.min(63, h - 1)) << 26;
	}

	/** Puts the box of a cell into a tile. x and z are blocks within the area. */
	void put(TileData t, int i, int cell, int x, int z) {
		int k = index(cell, x, z);
		t.crown[i] = t.crownMore[i] = 0;
		if (box[k] == 0) return;
		int g = t.floor(i);
		if (g == TileData.NONE) return;
		// One height for the whole cell: on a slope the tree would hang in the air or be buried.
		if (root[k] != NOWHERE) g = Math.min(Math.max(g, root[k]), (root[k] + top[k]) / 2);
		int h = Math.clamp(top[k] - g, 1, 255);
		t.crown[i] = box[k] | h | Math.clamp(foot[k] - g, 0, Math.min(63, h - 1)) << 26;
		t.crownMore[i] = more[k];
		t.crownTint[i] = tint[k];
		t.crownLook[i] = look[k];
	}

	/** One tree: where its trunk stands, and the columns with its leaves. Its bounds may lie outside of the area, where the other half is. */
	private static final class Tree {
		int tx, tz, low = Integer.MAX_VALUE, x0 = 999, x1 = -999, z0 = 999, z1 = -999, leaves;
	}

	/** What a tree looks like from afar, in blocks: a box from foot to top, and one on it that is as much higher as peak says. Ends are included. */
	record Shape(int x0, int z0, int x1, int z1, int foot, int top, int peak, int px0, int pz0, int px1, int pz1, int tx, int tz, int root, short look, int tint) {}

	/** The trees of a square area. */
	static final class Woods {
		final int size;
		final Voxels trees;
		/** By column: the highest and lowest leaves, their kind or -1, the lowest wood, and which tree they belong to, or -1. */
		final int[] high, low, wood, owner;
		final short[] kind;
		final java.util.List<Tree> all = new java.util.ArrayList<>();
		/** Heights of the columns looked at. */
		private final int[] tops;

		Woods(Voxels trees, int size) {
			this.trees = trees;
			this.size = size;
			high = new int[size * size];
			low = new int[size * size];
			wood = new int[size * size];
			owner = new int[size * size];
			tops = new int[size * size];
			kind = new short[size * size];
			var trunk = new boolean[trees.looks.size()];
			for (int k = 0; k < trunk.length; k++) trunk[k] = block(k) instanceof net.minecraft.world.level.block.RotatedPillarBlock;
			Arrays.fill(kind, (short) -1);
			Arrays.fill(owner, -1);
			Arrays.fill(wood, Integer.MAX_VALUE);
			for (int i = 0; i < trees.size(); i++) {
				int p = trees.pos.getInt(i), c = Voxels.z(p) * size + Voxels.x(p), y = Voxels.y(p);
				short k = trees.kind.getShort(i);
				if (trunk[k]) {
					wood[c] = Math.min(wood[c], y);
					continue;
				}
				if (kind[c] < 0) high[c] = low[c] = y;
				if (y >= high[c]) {
					high[c] = y;
					kind[c] = k;
				}
				low[c] = Math.min(low[c], y);
			}
			grow();
		}

		private net.minecraft.world.level.block.Block block(int k) { return Looks.get(trees.looks.getShort(k)).state().getBlock(); }

		/** Leaves whose trunk stands outside. */
		boolean strange(int c) {
			int x = c % size, z = c / size;
			return kind[c] >= 0 && owner[c] < 0 && (x < REACH || z < REACH || x >= size - REACH || z >= size - REACH) && block(kind[c]) instanceof net.minecraft.world.level.block.LeavesBlock;
		}

		/** One tree by itself, or null if it is bare. */
		Shape shape(int tree) {
			var t = all.get(tree);
			return t.leaves < 3 ? null : finish(t.x0, t.z0, t.x1, t.z1, c -> owner[c] == tree, null, t);
		}

		/** Finds the trunks and gives all leaves to the nearest one they hang together with. */
		private void grow() {
			int[] line = new int[size * size], far = new int[size * size];
			int n = 0;
			for (int c = 0; c < wood.length; c++) {
				if (wood[c] == Integer.MAX_VALUE || owner[c] >= 0) continue;
				var t = new Tree();
				int from = n;
				owner[c] = all.size();
				line[n++] = c;
				// Thick trunks and branches are one tree.
				for (int i = from; i < n; i++) {
					int o = line[i], x = o % size, z = o / size;
					if (wood[o] < t.low) {
						t.low = wood[o];
						t.tx = x;
						t.tz = z;
					}
					for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
						int e = (z + dz) * size + x + dx;
						if (x + dx < 0 || z + dz < 0 || x + dx >= size || z + dz >= size || wood[e] == Integer.MAX_VALUE || owner[e] >= 0) continue;
						owner[e] = all.size();
						line[n++] = e;
					}
				}
				all.add(t);
			}
			for (int i = 0; i < n; i++) {
				int c = line[i], x = c % size, z = c / size;
				if (kind[c] >= 0) {
					var t = all.get(owner[c]);
					t.x0 = Math.min(t.x0, x);
					t.x1 = Math.max(t.x1, x);
					t.z0 = Math.min(t.z0, z);
					t.z1 = Math.max(t.z1, z);
					t.leaves++;
				}
				if (far[c] >= REACH) continue;
				for (int d = 0; d < 4; d++) {
					int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0), e = nz * size + nx;
					if (nx < 0 || nz < 0 || nx >= size || nz >= size || kind[e] < 0 || owner[e] >= 0) continue;
					owner[e] = owner[c];
					far[e] = far[c] + 1;
					line[n++] = e;
				}
			}
			for (var t : all) {
				if (t.leaves == 0) continue;
				// The other half stands in the next area and looks the same.
				if (t.x0 == 0) t.x0 = Math.max(-OUT, Math.min(0, 2 * t.tx - t.x1));
				if (t.z0 == 0) t.z0 = Math.max(-OUT, Math.min(0, 2 * t.tz - t.z1));
				if (t.x1 == size - 1) t.x1 = Math.min(size + OUT, Math.max(size - 1, 2 * t.tx - t.x0));
				if (t.z1 == size - 1) t.z1 = Math.min(size + OUT, Math.max(size - 1, 2 * t.tz - t.z0));
			}
		}

		Shape cell(int cx, int cz, int cell) {
			var here = new java.util.ArrayList<Tree>();
			for (var t : all) if (t.leaves > 2 && t.tx >= cx && t.tz >= cz && t.tx < cx + cell && t.tz < cz + cell) here.add(t);
			if (here.isEmpty()) {
				return other(cx, cz, cell);
			}
			Tree first = here.getFirst(), tall = first;
			int sum = 0, x0 = 999, z0 = 999, x1 = -999, z1 = -999;
			for (var t : here) {
				int size = (t.x1 - t.x0 + 1) * (t.z1 - t.z0 + 1);
				sum += size;
				if (size > (first.x1 - first.x0 + 1) * (first.z1 - first.z0 + 1)) first = t;
				if (highest(t) > highest(tall)) tall = t;
				x0 = Math.min(x0, t.x0);
				z0 = Math.min(z0, t.z0);
				x1 = Math.max(x1, t.x1);
				z1 = Math.max(z1, t.z1);
			}
			if (sum < (x1 - x0 + 1) * (z1 - z0 + 1) * .6f) {
				// They stand far apart. The biggest one stands for all of them and gets wider, so that as much is covered.
				int ax = first.x0, az = first.z0, bx = first.x1, bz = first.z1;
				while ((bx - ax + 1) * (bz - az + 1) < sum * .8f && (ax > x0 || az > z0 || bx < x1 || bz < z1)) {
					ax = Math.max(x0, ax - 1);
					az = Math.max(z0, az - 1);
					bx = Math.min(x1, bx + 1);
					bz = Math.min(z1, bz + 1);
				}
				x0 = ax;
				z0 = az;
				x1 = bx;
				z1 = bz;
			}
			while (x1 - x0 > 15) if (cx - x0 > x1 - (cx + cell - 1)) x0++; else x1--;
			while (z1 - z0 > 15) if (cz - z0 > z1 - (cz + cell - 1)) z0++; else z1--;
			var among = new java.util.BitSet();
			for (var t : here) among.set(all.indexOf(t));
			return finish(x0, z0, x1, z1, c -> owner[c] >= 0 && among.get(owner[c]), here.size() == 1 ? null : tall, first);
		}

		private int highest(Tree t) { return high[t.tz * size + t.tx] * (kind[t.tz * size + t.tx] >= 0 ? 1 : 0); }

		/** What has no trunk: icebergs, huge mushrooms. Leaves without one belong to a tree in the next area, if they lie at the edge. */
		private Shape other(int cx, int cz, int cell) {
			int x0 = 999, z0 = 999, x1 = -999, z1 = -999, n = 0;
			for (int z = cz; z < cz + cell; z++) for (int x = cx; x < cx + cell; x++) {
				int c = z * size + x;
				if (kind[c] < 0 || owner[c] >= 0 || strange(c)) continue;
				n++;
				x0 = Math.min(x0, x);
				z0 = Math.min(z0, z);
				x1 = Math.max(x1, x);
				z1 = Math.max(z1, z);
			}
			if (n * 64 < cell * cell) return null;
			// Bits here and there: only as much as there really is.
			while ((x1 - x0 + 1) * (z1 - z0 + 1) > n * 1.3f && (x1 > x0 || z1 > z0)) if (x1 - x0 > z1 - z0) { if ((x1 - x0 & 1) == 0) x0++; else x1--; } else if ((z1 - z0 & 1) == 0) z0++; else z1--;
			return finish(x0, z0, x1, z1, c -> owner[c] < 0, null, null);
		}

		/** counts: whose leaves count. tall: which one rises above the others. stem: null for what has no trunk. */
		private Shape finish(int x0, int z0, int x1, int z1, java.util.function.IntPredicate counts, Tree tall, Tree stem) {
			int n = 0, sum = 0;
			int[] votes = new int[trees.looks.size()];
			for (int z = Math.max(0, z0); z <= Math.min(size - 1, z1); z++) for (int x = Math.max(0, x0); x <= Math.min(size - 1, x1); x++) {
				int c = z * size + x;
				if (kind[c] < 0 || !counts.test(c)) continue;
				votes[kind[c]]++;
				tops[n++] = high[c] + 1;
				sum += low[c];
			}
			if (n == 0) return null;
			Arrays.sort(tops, 0, n);
			int k = 0, w = x1 - x0 + 1, d = z1 - z0 + 1, ph = 0, px = x0, pz = z0, pu = x0, pv = z0;
			for (int i = 1; i < votes.length; i++) if (votes[i] > votes[k]) k = i;
			int main = tops[(n - 1) / 2];
			if (stem != null && tops[n - 1] > main && w >= 3 && d >= 3) {
				int ax = 999, az = 999, bx = -999, bz = -999, most = main;
				for (int z = Math.max(0, z0); z <= Math.min(size - 1, z1); z++) for (int x = Math.max(0, x0); x <= Math.min(size - 1, x1); x++) {
					int c = z * size + x;
					if (kind[c] < 0 || !counts.test(c) || tall != null && all.get(owner[c]) != tall || high[c] + 1 <= main) continue;
					most = Math.max(most, high[c] + 1);
					ax = Math.min(ax, x);
					az = Math.min(az, z);
					bx = Math.max(bx, x);
					bz = Math.max(bz, z);
				}
				if (bx >= ax && (bx - ax + 1) * (bz - az + 1) <= w * d * .75f) {
					ph = Math.min(63, most - main);
					px = ax;
					pz = az;
					pu = bx;
					pv = bz;
				} else main = tops[(n - 1) * 3 / 4];
			}
			return new Shape(x0, z0, x1, z1, Math.min(main - 1, Math.floorDiv(sum, n)), main, ph, px, pz, pu, pv, stem == null ? -1 : stem.tx, stem == null ? -1 : stem.tz, stem == null ? NOWHERE : stem.low, trees.looks.getShort(k), trees.tints.getInt(k));
		}
	}
}
