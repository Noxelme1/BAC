package dev.seedhorizon;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.Arrays;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

/**
 * How the trees of a biome look, learned from those that really grow in a few places of it. Where nobody has worked out the
 * trees themselves, cells take over what stands in one of these places. So there are as many as in the real forest, of the same
 * kinds and sizes, and with the same gaps between them.
 */
final class Grove {
	/** Areas of 64x64 blocks that are looked at. */
	static final int PLACES = 6;
	/** Trees stand in water up to this deep. */
	static final int SHALLOW = 6;

	/** Cells as Canopy has them, with heights above the ground. Those without a tree are 0. */
	private static final class Cells {
		int[] box = new int[64], more = new int[64], tint = new int[64];
		short[] look = new short[64];
		int n, full;

		void add(int b, int m, int t, short l) {
			if (n == box.length) {
				box = Arrays.copyOf(box, n * 2);
				more = Arrays.copyOf(more, n * 2);
				tint = Arrays.copyOf(tint, n * 2);
				look = Arrays.copyOf(look, n * 2);
			}
			box[n] = b;
			more[n] = m;
			tint[n] = t;
			look[n++] = l;
			if (b != 0) full++;
		}

		void add(Cells o) { for (int i = 0; i < o.n; i++) add(o.box[i], o.more[i], o.tint[i], o.look[i]); }
	}

	/** Of 8 blocks on land and in water, then of 16. */
	private final Cells[] cells = {new Cells(), new Cells(), new Cells(), new Cells()};
	private final LongArrayList places = new LongArrayList();
	private long columns, leaves, red, green, blue;
	private final it.unimi.dsi.fastutil.shorts.Short2IntOpenHashMap looks = new it.unimi.dsi.fastutil.shorts.Short2IntOpenHashMap();

	/** What another one knows already, or nothing. */
	Grove(Grove from) {
		if (from == null) return;
		for (int i = 0; i < cells.length; i++) cells[i].add(from.cells[i]);
		places.addAll(from.places);
		columns = from.columns;
		leaves = from.leaves;
		red = from.red;
		green = from.green;
		blue = from.blue;
		looks.putAll(from.looks);
	}

	boolean done() { return places.size() >= PLACES; }
	boolean knows(long place) { return places.contains(place); }

	void learn(long place, Voxels trees, Flora.Area a, Holder<Biome> biome, int sea, boolean hasWater) {
		places.add(place);
		int n = Canopy.AREA;
		var woods = trees.size() == 0 ? null : new Canopy.Woods(trees, n);
		var canopy = woods == null ? Canopy.NONE : new Canopy(woods);
		for (int cell = 8; cell <= 16; cell *= 2) for (int z = 0; z < n; z += cell) for (int x = 0; x < n; x += cell) {
			int mx = x + cell / 2, mz = z + cell / 2, g = a.ground()[mz * n + mx];
			if (g == TileData.NONE || a.biomes()[mz / 4 * 16 + mx / 4] != biome) continue;
			boolean wet = hasWater && g < sea;
			if (wet && g < sea - SHALLOW) continue;
			int k = Canopy.index(cell, x, z), b = canopy.above(k, wet ? sea : g);
			cells[(cell == 8 ? 0 : 2) + (wet ? 1 : 0)].add(b, canopy.more(k), canopy.tint(k), canopy.look(k));
			if (cell > 8 || wet) continue;
			columns += 64;
			if (woods != null) for (int c = 0; c < 64; c++) {
				int o = (z + c / 8) * n + x + c % 8, kind = woods.kind[o];
				if (kind < 0) continue;
				short l = trees.looks.getShort(kind);
				int leaf = Looks.mul(Looks.get(l).topColor(), trees.tints.getInt(kind) & 0xFFFFFF);
				leaves++;
				red += leaf >> 16 & 255;
				green += leaf >> 8 & 255;
				blue += leaf & 255;
				looks.addTo(l, 1);
			}
		}
	}

	/** Puts one of the known cells into a tile. Returns whether anything is known about such ground. */
	boolean put(TileData t, int i, int cell, long h, boolean wet) {
		var from = cells[(cell == 8 ? 0 : 2) + (wet ? 1 : 0)];
		if (from.n == 0) return false;
		int k = (int) ((h >>> 1) % from.n);
		t.crown[i] = from.box[k];
		t.crownMore[i] = from.more[k];
		if (cell > 16) {
			// One tree stands for those of four cells and covers as much as they do: gaps are never as wide as this.
			int area = 0;
			for (int c = 0, o = k; c < 4; c++, o = (int) ((h >>> 9 + c * 11) % from.n)) {
				if (from.box[o] == 0) continue;
				area += Canopy.width(from.box[o]) * Canopy.depth(from.box[o]);
				if (from.box[k] == 0) k = o;
			}
			int w = Math.clamp(Math.round(Math.sqrt(area / 4.)), 0, 16);
			t.crown[i] = w == 0 ? 0 : Canopy.box(Canopy.high(from.box[k]) + Canopy.peak(from.more[k]) / 2 & 255, w, w, 0, 0) | Canopy.foot(from.box[k]) << 26;
			t.crownMore[i] = 31 | 31 << 5;
		}
		t.crownTint[i] = from.tint[k] & 0xFFFFFF;
		t.crownLook[i] = from.look[k];
		return true;
	}

	/** The part of the land that lies below leaves. */
	float cover() { return columns == 0 ? 0 : (float) leaves / columns; }

	/** Their colour on average. */
	int leaf() { return leaves == 0 ? 0 : (int) (red / leaves) << 16 | (int) (green / leaves) << 8 | (int) (blue / leaves); }

	/** What most of them are. */
	short look() {
		short most = 0;
		int n = 0;
		for (var e : looks.short2IntEntrySet()) if (e.getIntValue() > n) {
			n = e.getIntValue();
			most = e.getShortKey();
		}
		return most;
	}
}
