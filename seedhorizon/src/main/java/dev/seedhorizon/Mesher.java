package dev.seedhorizon;

import static dev.seedhorizon.TileData.*;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import it.unimi.dsi.fastutil.ints.Int2ShortOpenHashMap;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.ToIntFunction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.lwjgl.system.MemoryUtil;

/**
 * Turns TileData into quads. Without a shader pack they use a 16 byte vertex and textures repeat inside a quad, so large
 * areas are one quad and still show every block. Packs need the game's block format; there each near block is a quad.
 */
public final class Mesher {
	/** Tiles are cut in 4x4 parts so that parts covered by real chunks can be skipped. */
	public static final int PARTS = 4, PART = N / PARTS, PARTS2 = PARTS * PARTS;
	/** Quads are grouped by the side they face. The order keeps sides that are usually visible together next to each other. */
	public static final int WEST = 0, NORTH = 1, UP = 2, EAST = 3, SOUTH = 4, DOWN = 5;
	/** Behind the sides comes a group of its own for grass and flowers, which are seen from everywhere and drawn with open holes. */
	public static final int PLANTS = 6;
	/** The next one: the second layer of leaves, seen through the holes of the first one. Only drawn where these are open. */
	public static final int INSIDE = 7;
	/** Four more: trunks from afar, by side as in SIDES. They are only drawn as far as something of them can be seen. */
	public static final int STEMS = 8;
	/** Then how caves go on beyond each edge, by side as in SIDES. Only drawn where the tile next to it does not show them. */
	public static final int BEYOND = 12;
	/** Last what has open holes, as fences do. Leaving out pixels keeps the card from sorting out early what is hidden, so the rest of the tile is not to be drawn that way. */
	public static final int OPEN = 16;
	/** And vines, which are drawn as far as trunks. */
	public static final int VINES = 17, GROUPS = 18;
	/** Tiles with cells above this size store positions in cells instead of blocks, or they would not fit. */
	public static final int BLOCK_UNITS = 32;

	/**
	 * Stands for our own shader, which reads whole faces from a buffer instead of corners. Every face is QUAD bytes:
	 * x, y; z, face | log2(sprite size) << 3 | flags; how far it reaches to the right and up or down; tint, and in the last
	 * byte 1 if it starts with its second corner, 2 and 4 for the two diagonals of plants; sprite corner; light of the corners.
	 */
	public static final VertexFormat COMPACT = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGBA16_SINT).build();
	static final int QUAD = 24;
	/**
	 * With a shader pack: all that packs may ask for, but smaller than the game and Iris write it, as millions of these fill
	 * the memory of the graphics card. Heights count from Mesh.base, or half precision would not do. Iris fills in at_midBlock.
	 */
	public static final VertexFormat PACKED = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGBA16_FLOAT)
		.addAttribute("Color", GpuFormat.RGBA8_UNORM).addAttribute("UV0", GpuFormat.RG16_UNORM).addAttribute("UV2", GpuFormat.RG16_SINT).addAttribute("Normal", GpuFormat.RGBA8_SNORM)
		.addAttribute("mc_Entity", GpuFormat.RG16_SINT).addAttribute("mc_midTexCoord", GpuFormat.RG16_UNORM).addAttribute("at_tangent", GpuFormat.RGBA8_SNORM).build();
	/**
	 * With a pack whose shaders have learnt it: whole faces again, see pull.glsl. A quarter of PACKED, and all of them in a few calls. Every face is
	 * PULL bytes: x, y; z, how it lies; how far it reaches to the right and up or down; colour; two corners of its picture; light of the corners; material, and what is special.
	 */
	public static final VertexFormat PULLED = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGBA16_UINT).build();
	static final int PULL = 32;
	/** FINE: positions are sixteenths of a block. Bits 10 to 13 are block light. CUT: holes in the texture are really open. */
	private static final int GRASS = 1 << 7, WATER = 1 << 8, FINE = 1 << 9, CUT = 1 << 14, ICE = 1 << 15, TURNS = 1 << 15, LEAVES = GRASS | WATER;
	/** Where to put quads instead of their side, or -1. */
	private int group = -1;
	/** Whether this is the second mesh, for what is translucent. It only knows sides. */
	private boolean wet;

	/** Everything that depends on the current renderer state. shade: light has to be baked into the colours. */
	public record Layout(VertexFormat format, boolean compact, boolean shade, int skyLight, ToIntFunction<BlockState> materialId) {
		boolean pulled() { return format == PULLED; }
		/** Whether faces lie in the shared buffers of Slab, and how many bytes each has there. */
		boolean shared() { return compact || pulled(); }
		int face() { return compact ? QUAD : PULL; }
		/** Whether faces may be joined. Packs that read them themselves do not know how; shade says that there is one. */
		boolean joins() { return compact && !shade; }
	}

	static final int LOWS = 4;

	public static final class Mesh {
		public ByteBuffer opaque, water;
		/** Quad offsets per side and part, 6 * PARTS² + 1 entries. */
		public int[] opaqueParts, waterParts;
		public int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE, minGround = Integer.MAX_VALUE;
		/** Lowest ground in each of 4 by 4 squares: what can hide the land behind it. */
		public final short[] low = new short[LOWS * LOWS];
		{ java.util.Arrays.fill(low, Short.MAX_VALUE); }
		/** Top of the highest thing in each part. */
		public final int[] tops = new int[PARTS2];
		/** Some of its faces have open holes, but are not in OPEN. */
		boolean cut;
		/** Whether caves go on beyond its edges. */
		boolean beyond() { return opaqueParts != null && opaqueParts[(BEYOND + 4) * PARTS2] > opaqueParts[BEYOND * PARTS2]; }
		{ java.util.Arrays.fill(tops, Integer.MIN_VALUE); }
		/** Some columns are empty, as in the End. */
		public boolean holes;
		/** Height that the positions count from. */
		public int base;
		/** How many blocks 1 in a position stands for. Half precision ends at 65504, and big tiles are wider than that. */
		public float unit = 1;
		public void free() {
			if (opaque != null) MemoryUtil.memFree(opaque);
			if (water != null) MemoryUtil.memFree(water);
			opaque = water = null;
		}
	}

	private static final float[] SHADE = {.6f, .8f, 1f, .6f, .8f, .5f};
	private static final int[] DX = {-1, 0, 0, 1, 0, 0}, DY = {0, 0, 1, 0, 0, -1}, DZ = {0, -1, 0, 0, 1, 0};
	static final int[] SIDES = {WEST, NORTH, EAST, SOUTH};
	/** Sky light lost per leaf block above. */
	private static final float LEAF_SHADOW = .8f;

	private final Layout layout;
	private final TileData t;
	private final Mesh mesh = new Mesh();
	private final int step, stride, pos, col, uv, light, nor, ent, mid, tan, midBlock;
	private ByteBuffer buf;
	private final ShortArrayList bucket = new ShortArrayList(8192);
	private int part;
	/** Block light of the face being written, 0 to 15. */
	private int glow;
	/** What is not even this part of half a pixel wide is left out. */
	private static final float THIN = .74f;
	/** As many cells may become one face. On a small planet the middle of a long one lies below the short ones beside it, and the sky shows between them. */
	private int run = PART;
	/** How many steps of sky light its lower corners lose: the soft shadow at the foot of a wall. */
	private int dip;
	/**
	 * Light of the four corners of the face being written, one byte each as in the vertices, if they differ: sky light * 4,
	 * and in the upper two bits how open the corner is. By x and z, z and y or x and y. Only valid while smooth is set.
	 */
	private int corners;
	private boolean smooth;
	/** Blocks near enough to see the soft shadows the game draws where they meet. */
	private final boolean soft;
	private final boolean distant;
	/** So many blocks are half a pixel. */
	private final float small;

	private Mesher(TileData t, int step, Layout layout) {
		this.t = t;
		this.step = step;
		this.layout = layout;
		// The format of shader packs is several times bigger, so save the farthest ones there.
		soft = step == 1 && Config.INSTANCE.shade;
		small = TileData.halfPixel(step);
		distant = t.crown != null && (layout.compact || step <= 16);
		VertexFormat f = layout.format;
		stride = f.getVertexSize();
		pos = off(f, "Position"); col = off(f, "Color"); uv = off(f, "UV0"); light = off(f, "UV2"); nor = off(f, "Normal");
		ent = off(f, "mc_Entity"); mid = off(f, "mc_midTexCoord"); tan = off(f, "at_tangent"); midBlock = off(f, "at_midBlock");
		packed = f == PACKED;
		pulled = layout.pulled();
		blocks = TileData.blocks(step);
		if (packed) mesh.unit = Math.max(1, step / 512);
		mesh.base = packed ? base(t) : layout.shared() ? t.sea : 0;
	}

	/** Cells are shown as big blocks. */
	private final boolean blocks;
	private final boolean packed, pulled;

	/** Water lies a fraction of a block below the edge, so it gets the most exact numbers. Otherwise the middle of the ground. */
	private static int base(TileData t) {
		int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
		for (int z = 1; z <= N; z++) for (int x = 1; x <= N; x++) {
			int i = z * TileData.W + x;
			if (t.water != null && t.water[i] > t.ground[i] && t.ground[i] != TileData.NONE) return t.water[i];
			if (t.ground[i] == TileData.NONE) continue;
			lo = Math.min(lo, t.ground[i]);
			hi = Math.max(hi, t.ground[i]);
		}
		return hi == Integer.MIN_VALUE ? 0 : lo + hi >> 1;
	}

	private void half(int at, float x, float y, float z) {
		x /= mesh.unit;
		y /= mesh.unit;
		z /= mesh.unit;
		buf.putShort(at, Float.floatToFloat16(x)).putShort(at + 2, Float.floatToFloat16(y)).putShort(at + 4, Float.floatToFloat16(z)).putShort(at + 6, (short) 0x3C00);
	}

	private static int unorm(float u, float v) { return Math.round(u * 65535) | Math.round(v * 65535) << 16; }

	/** The smallest step half precision can still tell apart there. */
	private static float hair(float at) { return at <= 16 ? 1 / 128f : at <= 32 ? 1 / 64f : at <= 64 ? 1 / 32f : 1 / 16f; }

	static int off(VertexFormat f, String name) { return f.contains(name) ? f.getElement(name).offset() : -1; }

	public static Mesh mesh(TileData t, int step, double curveRadius, Layout layout) { return mesh(t, step, curveRadius, layout, 0, 0); }

	/** x0, z0: where the tile lies. */
	public static Mesh mesh(TileData t, int step, double curveRadius, Layout layout, int x0, int z0) {
		var m = new Mesher(t, step, layout);
		m.originX = x0;
		m.originZ = z0;
		try {
			return m.mesh(Math.abs(curveRadius));
		} catch (Throwable e) {
			// Nobody else knows of this memory.
			MemoryUtil.memFree(m.buf);
			m.mesh.free();
			throw e;
		}
	}


	private Mesh mesh(double curveRadius) {
		var m = this;
		if (curveRadius > 0) run = Math.clamp((int) Math.sqrt(curveRadius / (16 * step)), 1, PART);
		// Skirts hide cracks to neighbours of another detail level, including the ones curvature opens.
		double half = N * step * .75;
		// No land is higher than a few thousand blocks. With more, heights would not fit into their 16 bits, and the skirts of the biggest tiles would stand up into the sky.
		int skirt = Math.min(step * 4, 4096) + 8 + (curveRadius > 0 ? (int) Math.min(4096, half * half / (2 * curveRadius)) : 0);
		skirt = Math.min(8192, skirt + t.deepest);
		m.fillGrid();
		m.buf = MemoryUtil.memAlloc(1 << 17);
		for (m.part = 0; m.part < PARTS2; m.part++) {
			int px = m.part % PARTS * PART, pz = m.part / PARTS * PART;
			m.tops(px, pz);
			for (int d : SIDES) m.walls(px, pz, d, skirt);
			if (t.under != null) m.islands(px, pz);
			if (t.hollow != null) m.caves(px, pz);
			if (step <= SeedTerrain.CANOPY_STEP) m.bottom(px, pz);
			if (m.layers > 0) {
				m.crowns(px, pz);
				if (step <= Plants.STEP) m.inside(px, pz);
			}
			if (m.distant) m.distantCrowns(px, pz);
			if (m.whole != null) m.whole(px, pz);
			m.built(px, pz, false);
		}
		if (t.beyond != null) m.beyond();
		if (m.trunks != null) m.trunks();
		if (m.canes != null) m.canes();
		if (m.chorus != null) m.chorus();
		m.plants();
		m.mesh.opaqueParts = new int[GROUPS * PARTS2 + 1];
		m.mesh.opaque = m.finish(m.mesh.opaqueParts);
		m.buf = MemoryUtil.memAlloc(1 << 12);
		m.wet = true;
		for (m.part = 0; m.part < PARTS2; m.part++) {
			m.water(m.part % PARTS * PART, m.part / PARTS * PART);
			m.built(m.part % PARTS * PART, m.part / PARTS * PART, true);
		}
		m.mesh.waterParts = new int[6 * PARTS2 + 1];
		m.mesh.water = m.finish(m.mesh.waterParts);
		return m.mesh;
	}

	/**
	 * Whether nobody could see a cell of a face, as something solid lies in front of it. From behind a face is never seen. Through leaves one can look from near,
	 * so there it takes leaves behind it, too: the game has a face between the two as well. In the units of the positions, see compact.
	 */
	private boolean buried(int face, int plane, int s, int t, boolean leaves) {
		int unit = step > BLOCK_UNITS ? 1 : step, x, z, y;
		if (face == UP || face == DOWN) {
			x = s / unit;
			z = t / unit;
			y = plane + mesh.base - (face == DOWN ? 1 : 0);
		} else {
			boolean alongZ = face == WEST || face == EAST;
			int at = plane / unit - (face == WEST || face == NORTH ? 1 : 0);
			x = alongZ ? at : s / unit;
			z = alongZ ? s / unit : at;
			y = t + mesh.base + TileData.terrace(step) - 1;
		}
		int i = idx(x, z);
		if (massive(i, y)) return true;
		if (!leaves || layers == 0 || step > 2 || !leaf(i, y)) return false;
		int back = i - DX[face] - DZ[face] * W, below = y - DY[face];
		return massive(back, below) || leaf(back, below);
	}

	/** Whether a column is solid at this height. One with caves in it does not count. */
	private boolean massive(int i, int y) { return t.ground[i] != NONE && t.ground[i] > y && (t.hollow == null || t.hollow[i] == null) && t.filled(i, y); }

	private boolean leaf(int i, int y) {
		int l = Math.floorDiv(y, step) - bottom;
		return l >= 0 && l < high[i] && (columns[i * words + (l >> 6)] >>> l & 1) != 0;
	}

	/** Sorts quads by side and part. */
	private ByteBuffer finish(int[] parts) {
		boolean joined = layout.joins() && parts.length > 6 * PARTS2 + 1 && !bucket.isEmpty();
		if (joined) buf = Joiner.get().join(buf, bucket, step > BLOCK_UNITS ? 1 : step, TileData.terrace(step), run, this::buried);
		int size = layout.shared() ? layout.face() : 4 * stride, n = bucket.size();
		if (n == 0) {
			MemoryUtil.memFree(buf);
			buf = null;
			return null;
		}
		for (int i = 0; i < n; i++) parts[(bucket.getShort(i)) + 1]++;
		for (int i = 1; i < parts.length; i++) parts[i] += parts[i - 1];
		int[] next = parts.clone();
		var out = MemoryUtil.memAlloc(n * size + (joined ? Joiner.get().more() : 0));
		long from = MemoryUtil.memAddress(buf, 0), to = MemoryUtil.memAddress(out);
		for (int i = 0; i < n; i++) MemoryUtil.memCopy(from + (long) i * size, to + (long) next[bucket.getShort(i)]++ * size, size);
		if (joined) Joiner.get().finish(to, n);
		MemoryUtil.memFree(buf);
		buf = null;
		bucket.clear();
		return out;
	}

	// ---- trees

	private static final ThreadLocal<short[][]> SCRATCH = ThreadLocal.withInitial(() -> new short[3][0]);
	/** Kind + 1 of the tree block in each cell, W * W per layer, and which of its sides are already drawn. */
	private short[] grid, drawn;
	private int layers, bottom;
	/** One above the highest tree block of each column, as a layer of the grid. Most columns have none, which saves looking for shade. */
	private int[] high;
	/** The same grid as bits, one column after the other: the shade is asked for all the time, and in the grid the layers of a column lie far apart. */
	private long[] columns;
	private int words;
	/** At coarse steps trunks keep their real width: packed block position to kind. */
	private Int2ShortOpenHashMap trunks;
	/** Bamboo, by packed block position. From near it is as thin as it really is. */
	private it.unimi.dsi.fastutil.ints.IntOpenHashSet canes;

	private void fillGrid() {
		fillCells();
		if (layers == 0) return;
		high = new int[W * W];
		words = layers + 63 >> 6;
		columns = new long[W * W * words];
		for (int l = 0, c = 0; l < layers; l++) for (int i = 0; i < W * W; i++, c++) if (grid[c] != 0) {
			high[i] = l + 1;
			columns[i * words + (l >> 6)] |= 1L << l;
		}
		if (step >= 4) whole();
	}

	/** From here on trees are two boxes as wide and high as they are. In coarse cells they would be nothing but lumps. */
	private java.util.List<Canopy.Shape> whole;
	/** Wood inside of those boxes. */
	private final it.unimi.dsi.fastutil.ints.IntOpenHashSet capped = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
	/** For each column of blocks the highest box there, plus one, or 0. */
	private short[] covers;

	private void whole() {
		var v = t.trees;
		var woods = new Canopy.Woods(v, W * step);
		var shapes = new Canopy.Shape[woods.all.size()];
		whole = new java.util.ArrayList<>();
		for (int i = 0; i < shapes.length; i++) if ((shapes[i] = woods.shape(i)) != null) whole.add(shapes[i]);
		int across = W * step;
		covers = new short[across * across];
		for (int i = 0; i < whole.size(); i++) {
			var s = whole.get(i);
			for (int z = Math.max(0, s.z0()); z <= Math.min(across - 1, s.z1()); z++) for (int x = Math.max(0, s.x0()); x <= Math.min(across - 1, s.x1()); x++) {
				int c = z * across + x;
				if (covers[c] == 0 || whole.get(covers[c] - 1).top() < s.top()) covers[c] = (short) (i + 1);
			}
		}
		// What is left has no trunk: icebergs, huge mushrooms.
		Arrays.fill(grid, 0, layers * W * W, (short) 0);
		var left = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
		for (int i = 0; i < v.size(); i++) {
			int p = v.pos.getInt(i), column = Voxels.z(p) * W * step + Voxels.x(p), tree = woods.owner[column];
			short k = v.kind.getShort(i);
			if (trunk(k)) {
				// Inside of the crown nobody sees it.
				if (tree >= 0 && shapes[tree] != null && Voxels.y(p) >= shapes[tree].foot() && woods.kind[column] >= 0) {
					trunks.remove(p);
					capped.add(p);
				}
				continue;
			}
			if (tree >= 0 && shapes[tree] != null || woods.strange(column) || chorus != null && chorus.containsKey(p)) continue;
			int c = (Math.floorDiv(Voxels.y(p), step) - bottom) * W * W + Voxels.z(p) / step * W + Voxels.x(p) / step;
			if (left.addTo(c, 1) + 1 == Math.max(1, step * step * step * 3 / 10)) grid[c] = (short) (k + 1);
		}
	}

	private void whole(int px, int pz) {
		int flags = leafy(), a = (px + 1) * step, b = (pz + 1) * step, size = PART * step;
		for (var s : whole) {
			if (s.tx() < a || s.tz() < b || s.tx() >= a + size || s.tz() >= b + size) continue;
			var look = Looks.get(s.look());
			int tint = Looks.mul(s.tint() & 0xFFFFFF, CROWN) & 0xFFFFFF;
			boolean snow = (s.tint() & Voxels.SNOWY) != 0;
			var cap = snow ? Looks.of(Blocks.SNOW) : look;
			int x0 = s.x0() - step, z0 = s.z0() - step, x1 = s.x1() + 1 - step, z1 = s.z1() + 1 - step;
			quad(UP, x0, s.top(), z0, x1, s.top(), z1, snow ? 0xFFFFFF : tint, cap.top(), 15, flags, cap);
			for (int d : SIDES) if (!within(s, d)) quad(d, x0, s.foot(), z0, x1, s.top(), z1, tint, look.side(), 13, flags, look);
			if (s.peak() > 0) box(s.px0() - step, s.top(), s.pz0() - step, s.px1() - s.px0() + 1, s.pz1() - s.pz0() + 1, s.top() + s.peak(), tint, look, cap, snow, flags);
		}
	}

	/** Whether one side of a tree lies inside of its neighbours, where nobody can see it. */
	private boolean within(Canopy.Shape s, int d) {
		int across = W * step, x0 = d == EAST ? s.x1() + 1 : d == WEST ? s.x0() - 1 : s.x0(), x1 = d == WEST || d == EAST ? x0 : s.x1(), z0 = d == SOUTH ? s.z1() + 1 : d == NORTH ? s.z0() - 1 : s.z0(), z1 = d == NORTH || d == SOUTH ? z0 : s.z1();
		// Beyond the edge the next tile may show something else.
		if (x0 < step || z0 < step || x1 >= across - step || z1 >= across - step) return false;
		for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
			int c = covers[z * across + x];
			if (c == 0) return false;
			var o = whole.get(c - 1);
			if (o.top() < s.top() || o.foot() > s.foot()) return false;
		}
		return true;
	}

	private void fillCells() {
		var v = t.trees;
		int n = v.size();
		if (n == 0) return;
		int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
		for (int i = 0; i < n; i++) {
			int y = Math.floorDiv(Voxels.y(v.pos.getInt(i)), step);
			lo = Math.min(lo, y);
			hi = Math.max(hi, y);
		}
		bottom = lo;
		layers = hi - lo + 1;
		int size = layers * W * W;
		var s = SCRATCH.get();
		for (int i = 0; i < (step > 1 ? 3 : 2); i++) {
			if (s[i].length < size) s[i] = new short[size + size / 4];
			else Arrays.fill(s[i], 0, size, (short) 0);
		}
		grid = s[0];
		drawn = s[1];
		if (step > 1) {
			trunks = new Int2ShortOpenHashMap();
			trunks.defaultReturnValue((short) -1);
		}
		int cane = -1;
		if (step == 1 && Plants.bamboo() != null) for (int k = 0; k < v.looks.size(); k++) if (Looks.get(v.looks.getShort(k)).state().is(Blocks.BAMBOO)) cane = k;
		if (cane >= 0) canes = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
		var thin = new boolean[v.looks.size()];
		for (int k = 0; k < thin.length; k++) if ((thin[k] = chorus(Looks.get(v.looks.getShort(k)))) && chorus == null) {
			chorus = new Int2ShortOpenHashMap();
			chorus.defaultReturnValue((short) -1);
		}
		for (int i = 0; i < n; i++) {
			int p = v.pos.getInt(i);
			short k = v.kind.getShort(i);
			if (k == cane) {
				canes.add(p);
				continue;
			}
			if (thin[k]) {
				chorus.put(p, k);
				continue;
			}
			int c = (Math.floorDiv(Voxels.y(p), step) - lo) * W * W + Voxels.z(p) / step * W + Voxels.x(p) / step;
			if (step == 1) {
				// Where trees overlap, wood wins like in the game.
				if (grid[c] == 0 || trunk(k)) grid[c] = (short) (k + 1);
			} else if (trunk(k)) {
				trunks.put(p, k);
			} else {
				drawn[c]++;
				// The highest block decides, as it is the one with snow on it.
				int y = Math.floorMod(Voxels.y(p), step) + 1;
				if (y > s[2][c]) {
					s[2][c] = (short) y;
					grid[c] = (short) (k + 1);
				}
			}
		}
		if (step == 1) return;
		int least = Math.max(1, step * step * step * 3 / 10);
		// A small crown may be spread over several cells and fill none. No tree may lose it completely.
		for (int p : trunks.keySet()) {
			if (trunks.containsKey(p + (1 << 20))) continue;
			int x = Voxels.x(p) / step, z = Voxels.z(p) / step, c = (Math.floorDiv(Voxels.y(p), step) - lo) * W * W + z * W + x, best = -1;
			for (int l = 0; l < 2; l++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
				if (x + dx < 0 || z + dz < 0 || x + dx >= W || z + dz >= W) continue;
				int o = c + l * W * W + dz * W + dx;
				if (o < size && drawn[o] > 0 && (best < 0 || drawn[o] > drawn[best])) best = o;
			}
			if (best >= 0 && drawn[best] < least) drawn[best] = (short) least;
		}
		for (int c = 0; c < size; c++) {
			if (drawn[c] < least) {
				// The few leaves that are left out carry the snow of those below.
				if (grid[c] != 0 && c >= W * W && grid[c - W * W] != 0) grid[c - W * W] = grid[c];
				grid[c] = 0;
			}
			drawn[c] = 0;
		}
	}

	private boolean trunk(int kind) { return Looks.get(t.trees.looks.getShort(kind)).state().getBlock() instanceof RotatedPillarBlock; }

	/** Sky light (0 to 15) at a height in blocks: every leaf block above takes some away. */
	private float lightAt(int cell, int y) {
		if (t.water[cell] != NONE && y < t.water[cell]) return Math.max(0, 15 - dark(t.water[cell] - y));
		if (layers == 0) return 15;
		int from = Math.max(0, Math.floorDiv(y, step) - bottom), end = Math.min(high[cell], from + 24 / step + 1);
		if (from >= end) return 15;
		// At most 25 layers, so they lie in one or two words.
		int w = cell * words + (from >> 6), shift = from & 63, n = end - from;
		long bits = columns[w] >>> shift;
		if (shift + n > 64) bits |= columns[w + 1] << 64 - shift;
		return 15 - Math.min(Long.bitCount(bits & (1L << n) - 1) * step, 5) * LEAF_SHADOW;
	}

	private boolean exposed(int c, int cell, int layer, int f) {
		int n = cell + DX[f] + DZ[f] * W, l = layer + DY[f];
		if (l >= 0 && l < layers && grid[l * W * W + n] != 0) return false;
		int y = (layer + bottom) * step;
		return f == UP || (t.under == null ? t.ground[n] < (f == DOWN ? y : y + step) : !t.filled(n, f == DOWN ? y - step : y, f == DOWN ? y : y + step));
	}

	private void crowns(int px, int pz) {
		for (int l = 0; l < layers; l++) for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) {
			int cell = idx(px + x, pz + z), c = l * W * W + cell, k = grid[c];
			if (k == 0) continue;
			for (int f = 0; f < 6; f++) {
				if ((drawn[c] >> f & 1) != 0 || !exposed(c, cell, l, f)) continue;
				int yy = (l + bottom + DY[f]) * step;
				float li = lightAt(cell + DX[f] + DZ[f] * W, yy);
				// a runs along the ground, b upwards or, for top and bottom, along z.
				boolean flat = f == UP || f == DOWN, alongZ = f == WEST || f == EAST;
				int da = alongZ ? W : 1, db = flat ? W : W * W, maxA = Math.min(run, PART - (alongZ ? z : x)), maxB = flat ? Math.min(run, PART - z) : layers - l, a = 1, b = 1;
				int front = cell + DX[f] + DZ[f] * W, key = soft ? key(f, front, yy) : 0;
				while (a < maxA && evenA(key) && joins(c + a * da, cell + a * da, l, f, k, li, yy) && (!soft || key(f, front + a * da, yy) == key)) a++;
				grow:
				while (b < maxB && evenB(key)) {
					for (int i = 0; i < a; i++)
						if (soft && key(f, front + i * da + (flat ? b * W : 0), flat ? yy : yy + b) != key || !joins(c + b * db + i * da, cell + i * da + (flat ? b * W : 0), flat ? l : l + b, f, k, li, flat ? yy : yy + b * step)) break grow;
					b++;
				}
				for (int j = 0; j < b; j++) for (int i = 0; i < a; i++) drawn[c + j * db + i * da] |= (short) (1 << f);
				int x0 = (px + x) * step, z0 = (pz + z) * step, y0 = (l + bottom) * step;
				int x1 = x0 + (alongZ ? 1 : a) * step, z1 = z0 + (alongZ ? a : flat ? b : 1) * step, y1 = y0 + (flat ? 1 : b) * step;
				var look = Looks.get(t.trees.looks.getShort(k - 1));
				int tint = t.trees.tints.getInt(k - 1);
				if (step > 1) tint = tint & 0xFF000000 | Looks.mul(tint & 0xFFFFFF, TileData.leaf(step)) & 0xFFFFFF;
				if (f == UP && (tint & Voxels.SNOWY) != 0) {
					look = Looks.of(Blocks.SNOW);
					tint = 0xFFFFFF;
				}
				corners = key;
				smooth = soft;
				quad(f, x0, y0, z0, x1, y1, z1, tint & 0xFFFFFF, flat ? look.top() : look.side(), li, layout.compact && step <= Plants.STEP && look.state().getBlock() instanceof LeavesBlock ? LEAVES : 0, look);
				smooth = false;
			}
		}
	}

	/** The sides behind outer leaves. The game draws all leaves of a crown; one more layer looks the same, as that one hides nearly everything else. */
	private void inside(int px, int pz) {
		group = INSIDE;
		for (int l = 0; l < layers; l++) for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) {
			int cell = idx(px + x, pz + z), c = l * W * W + cell, k = grid[c];
			if (k == 0) continue;
			for (int f = 0; f < 6; f++) {
				if (!lining(c, cell, l, f, k)) continue;
				int front = cell + DX[f] + DZ[f] * W, yy = (l + bottom + DY[f]) * step;
				float li = lightAt(front, yy);
				boolean flat = f == UP || f == DOWN, alongZ = f == WEST || f == EAST;
				int da = alongZ ? W : 1, maxA = Math.min(run, PART - (alongZ ? z : x)), maxB = layers - l, a = 1, b = 1;
				while (a < maxA && lining(c + a * da, cell + a * da, l, f, k) && lightAt(front + a * da, yy) == li) a++;
				// Upwards only for single columns: crowns are flat, and their light changes with each layer anyway.
				if (!flat && a == 1) while (b < maxB && lining(c + b * W * W, cell, l + b, f, k) && lightAt(front, yy + b * step) == li) b++;
				for (int i = 0; i < a * b; i++) drawn[a > 1 ? c + i * da : c + i * W * W] |= (short) (64 << f);
				int x0 = (px + x) * step, z0 = (pz + z) * step, y0 = (l + bottom) * step;
				var look = Looks.get(t.trees.looks.getShort(k - 1));
				int tint = Looks.mul(t.trees.tints.getInt(k - 1) & 0xFFFFFF, SECOND) & 0xFFFFFF;
				quad(f, x0, y0, z0, x0 + (alongZ ? 1 : a) * step, y0 + b * step, z0 + (alongZ ? a : 1) * step, tint, flat ? look.top() : look.side(), li, 0, look);
			}
		}
		group = -1;
	}

	/** How dark the second layer is: all around it are leaves. */
	private static final int SECOND = 0x909090;

	private boolean lining(int c, int cell, int layer, int f, int kind) {
		if (grid[c] != kind || (drawn[c] >> f + 6 & 1) != 0) return false;
		int l = layer + DY[f], n = cell + DX[f] + DZ[f] * W, nx = n % W + DX[f], nz = n / W + DZ[f];
		if (l < 0 || l >= layers || nx < 0 || nz < 0 || nx >= W || nz >= W) return false;
		int o = grid[l * W * W + n];
		return o != 0 && Looks.get(t.trees.looks.getShort(o - 1)).state().getBlock() instanceof LeavesBlock && exposed(l * W * W + n, n, l, f);
	}

	private boolean joins(int c, int cell, int layer, int f, int kind, float light, int y) {
		return grid[c] == kind && (drawn[c] >> f & 1) == 0 && exposed(c, cell, layer, f) && lightAt(cell + DX[f] + DZ[f] * W, y) == light;
	}

	/** Upright runs of wood, one block wide. */
	private void trunks() {
		for (var e : trunks.int2ShortEntrySet()) {
			int p = e.getIntKey(), kind = e.getShortValue(), up = 1 << 20;
			if (inCrown(p) || trunks.get(p - up) == kind && !inCrown(p - up)) continue;
			int n = 1;
			while (trunks.get(p + n * up) == kind && !inCrown(p + n * up)) n++;
			int x = Voxels.x(p) - step, z = Voxels.z(p) - step, y = Voxels.y(p);
			if (x < 0 || z < 0 || x >= N * step || z >= N * step) continue;
			boolean alone = true;
			for (int d : SIDES) alone &= !trunks.containsKey(p + DX[d] + (DZ[d] << 10));
			if (alone && 1 <= small * THIN) continue;
			part = z / (PART * step) * PARTS + x / (PART * step);
			var look = Looks.get(t.trees.looks.getShort(kind));
			for (int i = 0; i < 4; i++) {
				int d = SIDES[i];
				if (step >= 4) group = STEMS + i;
				if (trunks.get(p + DX[d] + (DZ[d] << 10)) != kind) quad(d, x, y, z, x + 1, y + n, z + 1, 0xFFFFFF, look.side(), 13, 0, look);
			}
			group = -1;
			if (!inCrown(p + n * up) && !capped.contains(p + n * up)) quad(UP, x, y, z, x + 1, y + n, z + 1, 0xFFFFFF, look.top(), 13, 0, look);
		}
	}

	/** Bamboo as the game shows it: a stalk of three pixels a little off the middle, and leaves on its upper end. */
	private void canes() {
		var pictures = Plants.bamboo();
		var state = Blocks.BAMBOO.defaultBlockState();
		var look = Looks.of(Blocks.BAMBOO);
		var at = new net.minecraft.core.BlockPos.MutableBlockPos();
		int up = 1 << 20;
		for (int p : canes) {
			if (canes.contains(p - up)) continue;
			int n = 1;
			while (canes.contains(p + n * up)) n++;
			int x = Voxels.x(p) - step, z = Voxels.z(p) - step, y = Voxels.y(p);
			if (x < 0 || z < 0 || x >= N || z >= N) continue;
			part = z / PART * PARTS + x / PART;
			var off = state.getOffset(at.set(x + originX, y, z + originZ));
			int px = Math.clamp(Math.round(6.5f + (float) off.x * 16), 0, 13), pz = Math.clamp(Math.round(6.5f + (float) off.z * 16), 0, 13), strip = lies(x + originX, y, z + originZ) * 3;
			float light = lightAt(idx(x, z), y + n);
			for (int d : SIDES) {
				// Where on the picture this side begins, if it covered all of the block.
				int from = d == WEST ? pz : d == EAST ? 13 - pz : d == NORTH ? 13 - px : px;
				stalk(d, x * 16 + px, y, z * 16 + pz, n, pictures[0], strip, 0, from, light, look);
			}
			stalk(UP, x * 16 + px, y, z * 16 + pz, n, pictures[0], 13, pz, px, light, look);
			for (int i = 1; i <= 3 && i <= n; i++) for (int turn = 0; turn < 2; turn++) plant(turn, 0, x + (float) off.x, y + n - i, z + (float) off.z, 0xFFFFFF, pictures[i < 3 ? 2 : 1], light, state);
		}
	}

	/** One side of a stalk; x and z in sixteenths. u: column of the picture to show, from, down: what would be seen there otherwise. */
	private void stalk(int d, int x, int y, int z, int high, Looks.Sprite s, int u, int down, int from, float light, Looks.Look look) {
		float pixel = (s.u1() - s.u0()) / 16, low = (s.v1() - s.v0()) / 16;
		mesh.maxY = Math.max(mesh.maxY, y + high);
		mesh.minY = Math.min(mesh.minY, y);
		mesh.tops[part] = Math.max(mesh.tops[part], y + high);
		if (layout.compact) {
			float u0 = Math.max(0, s.u0() + (u - from) * pixel), v0 = Math.max(0, s.v0() - down * low);
			compact(d, x, y * 16, z, x + 3, (y + high) * 16, z + 3, 0xFFFFFF, new Looks.Sprite(u0, v0, s.u1(), s.v1(), s.average(), s.log2(), Looks.STILL), light, FINE | CUT);
			return;
		}
		// Here a picture cannot repeat.
		for (int i = d == UP ? high - 1 : 0; i < high; i++) full(d, x / 16f, y + i, z / 16f, (x + 3) / 16f, y + i + 1, (z + 3) / 16f, 0xFFFFFFFF, s.u0() + u * pixel, s.v0(), s.u0() + (u + 3) * pixel, d == UP ? s.v0() + 3 * low : s.v1(), light, look);
	}

	/** Plants and flowers of chorus: packed block position to kind. They are thinner than a block and grow into each other. */
	private Int2ShortOpenHashMap chorus;

	private static boolean chorus(Looks.Look look) { return look.state().is(Blocks.CHORUS_PLANT) || look.state().is(Blocks.CHORUS_FLOWER); }

	private boolean flower(int kind) { return Looks.get(t.trees.looks.getShort(kind)).state().is(Blocks.CHORUS_FLOWER); }

	/** Chorus as the game shows it: stems half a block wide with arms to those next to them, knobs on their sides, and flowers. */
	private void chorus() {
		int up = 1 << 20, size = N * step;
		var bark = Looks.of(Blocks.CHORUS_PLANT).side();
		for (var e : chorus.int2ShortEntrySet()) {
			int p = e.getIntKey(), x = Voxels.x(p) - step, z = Voxels.z(p) - step, y = Voxels.y(p), kind = e.getShortValue();
			if (x < 0 || z < 0 || x >= size || z >= size) continue;
			part = z / (PART * step) * PARTS + x / (PART * step);
			int cell = idx(x / step, z / step), bx = x * 16, by = y * 16, bz = z * 16;
			float light = lightAt(cell, y);
			if (flower(kind)) {
				if (step >= 4 && chorus.containsKey(p - up)) blossom(bx, by, bz, (t.trees.tints.getInt(kind) & Voxels.LIVE) != 0, light);
				else flower(bx, by, bz, (t.trees.tints.getInt(kind) & Voxels.LIVE) != 0, chorus.containsKey(p - up), light);
				continue;
			}
			int below = chorus.get(p - up), g = t.ground[cell];
			// In coarse cells the ground may lie a little lower than where the plant grows.
			boolean stands = below < 0 && g != NONE && y - g < step && y - g > -step;
			// An arm is half a block thick and at most one long. Once that is a quarter of a pixel, only the graphics card notices it.
			if (small < 1) for (int d : SIDES) {
				int o = p + DX[d] + (DZ[d] << 10), k = chorus.get(o);
				if (k < 0) continue;
				boolean further = d == EAST || d == SOUTH, inside = d == EAST ? x + 1 < size : d == SOUTH ? z + 1 < size : d == WEST ? x > 0 : z > 0, joined = inside && !flower(k);
				// The arms of two plants are one piece.
				if (joined && !further) continue;
				int a = further ? 12 : 0, b = joined ? 20 : further ? 16 : 4;
				boolean alongX = d == EAST || d == WEST;
				int x0 = bx + (alongX ? a : 4), x1 = bx + (alongX ? b : 12), z0 = bz + (alongX ? 4 : a), z1 = bz + (alongX ? 12 : b);
				for (int f = 0; f < 6; f++) if (f == UP || f == DOWN && step < 4 || f != DOWN && alongX == (f == NORTH || f == SOUTH)) {
					if (step >= 4) {
						if (f == UP) continue;
						group = STEMS + side(f);
					}
					rod(f, x0, by + 4, z0, x1, by + 12, z1, bark, light);
				}
				group = -1;
			}
			if (step == 1) knobs(p, bx, by, bz, stands || below >= 0, bark, light);
			if (below >= 0 && !flower(below)) continue;
			int n = 1, over;
			while ((over = chorus.get(p + n * up)) >= 0 && !flower(over)) n++;
			int low = stands ? Math.min(y, g) * 16 : below >= 0 ? by : by + 4, high = by + n * 16 - (over < 0 ? 4 : step >= 4 ? -14 : 0);
			// In one piece: where an arm begins, it hides what lies behind it.
			for (int d : SIDES) rod(d, bx + 4, low, bz + 4, bx + 12, high, bz + 12, bark, light);
			if (over < 0) rod(UP, bx + 4, low, bz + 4, bx + 12, high, bz + 12, bark, light);
			if (!stands && below < 0) rod(DOWN, bx + 4, low, bz + 4, bx + 12, high, bz + 12, bark, light);
		}
	}

	/** What the game lets chance choose for each side of a plant that nothing grows from: 0 is flat, 1 a wide knob, 2 a small one that stands out more. */
	private static int knob(int side, int chance) {
		return switch (side) {
			case NORTH -> 0x00121;
			case EAST -> 0x12100;
			case SOUTH -> 0x21001;
			case WEST -> 0x10012;
			case UP -> 0x00112;
			default -> 0x12100;
		} >> (4 - chance) * 4 & 15;
	}

	/** Like the leaves behind other leaves they are only drawn from near: beyond it, a knob is less than half a pixel. */
	private void knobs(int p, int bx, int by, int bz, boolean stands, Looks.Sprite bark, float light) {
		int chance = -1;
		group = INSIDE;
		for (int d = 0; d < 6; d++) {
			if (d == DOWN ? stands : chorus.containsKey(p + DX[d] + (DZ[d] << 10) + DY[d] * (1 << 20))) continue;
			if (chance < 0) chance = chance(net.minecraft.util.Mth.getSeed(Voxels.x(p) - step + originX, Voxels.y(p), Voxels.z(p) - step + originZ));
			int k = knob(d, chance);
			if (k == 0) continue;
			int in = 3 + k, out = 16 - in, deep = 4 - k;
			int x0 = bx + (DX[d] < 0 ? deep : DX[d] > 0 ? 12 : in), x1 = bx + (DX[d] < 0 ? 4 : DX[d] > 0 ? 12 + k : out);
			int y0 = by + (DY[d] < 0 ? deep : DY[d] > 0 ? 12 : in), y1 = by + (DY[d] < 0 ? 4 : DY[d] > 0 ? 12 + k : out);
			int z0 = bz + (DZ[d] < 0 ? deep : DZ[d] > 0 ? 12 : in), z1 = bz + (DZ[d] < 0 ? 4 : DZ[d] > 0 ? 12 + k : out);
			for (int f = 0; f < 6; f++) if (DX[f] + DX[d] != 0 || DY[f] + DY[d] != 0 || DZ[f] + DZ[d] != 0) rod(f, x0, y0, z0, x1, y1, z1, bark, light);
		}
		group = -1;
	}

	/** The choice the game makes for a block with this seed: every side asks a random source of the same new seed. */
	private static int chance(long seed) {
		var random = net.minecraft.util.RandomSource.create(seed);
		random.setSeed(random.nextLong());
		return random.nextInt(5);
	}

	private static int side(int face) { return face == SIDES[0] ? 0 : face == SIDES[1] ? 1 : face == SIDES[2] ? 2 : 3; }

	/** From afar the stem goes on to the top of its flower. How much wider that is can only be seen as far as trunks. */
	private void blossom(int bx, int by, int bz, boolean live, float light) {
		var best = outer(live, UP);
		var s = best == null ? Looks.of(Blocks.CHORUS_PLANT).side() : Looks.sprite(best.sprite());
		for (int i = 0; i < 4; i++) {
			group = STEMS + i;
			rod(SIDES[i], bx + 1, by + 1, bz + 1, bx + 15, by + 15, bz + 15, s, light);
		}
		group = -1;
		rod(UP, bx + 1, by + 1, bz + 1, bx + 15, by + 15, bz + 15, s, light);
	}

	private static Form.Face[] blooms(boolean live) { return Form.of(Blocks.CHORUS_FLOWER.defaultBlockState().setValue(net.minecraft.world.level.block.ChorusFlowerBlock.AGE, live ? 0 : 5)).faces(); }

	/** The largest face of a flower on one side. */
	private static Form.Face outer(boolean live, int side) {
		Form.Face best = null;
		int most = 0;
		for (var f : blooms(live)) {
			int area = f.side() != side ? 0 : Math.max(1, f.x1() - f.x0()) * Math.max(1, f.y1() - f.y0()) * Math.max(1, f.z1() - f.z0());
			if (area <= most) continue;
			most = area;
			best = f;
		}
		return best;
	}

	private void flower(int bx, int by, int bz, boolean live, boolean stands, float light) {
		if (step == 1) {
			for (var f : blooms(live)) if (!stands || f.side() != DOWN || f.y0() > 0) rod(f.side(), bx + f.x0(), by + f.y0(), bz + f.z0(), bx + f.x1(), by + f.y1(), bz + f.z1(), Looks.sprite(f.sprite()), light);
			return;
		}
		for (int d = 0; d < 6; d++) {
			var best = outer(live, d);
			if (best != null && (d != DOWN || !stands && step < 4)) rod(d, bx + 1, by + 1, bz + 1, bx + 15, by + 15, bz + 15, Looks.sprite(best.sprite()), light);
		}
	}

	/** One side of a box in sixteenths of a block. It shows the part of the picture that lies there in its block. */
	private void rod(int face, int x0, int y0, int z0, int x1, int y1, int z1, Looks.Sprite s, float light) {
		boolean flat = face == UP || face == DOWN, alongZ = face == WEST || face == EAST;
		if (!flat && y1 <= y0) return;
		mesh.minY = Math.min(mesh.minY, Math.floorDiv(y0, 16));
		mesh.maxY = Math.max(mesh.maxY, -Math.floorDiv(-y1, 16));
		mesh.tops[part] = Math.max(mesh.tops[part], -Math.floorDiv(-y1, 16));
		if (layout.compact) {
			compact(face, x0, y0, z0, x1, y1, z1, 0xFFFFFF, new Looks.Sprite(s.u0(), s.v0(), s.u1(), s.v1(), s.average(), s.log2(), Looks.STILL), light, FINE);
			return;
		}
		var look = Looks.of(Blocks.CHORUS_PLANT);
		if (step > 1) {
			full(face, x0 / 16f, y0 / 16f, z0 / 16f, x1 / 16f, y1 / 16f, z1 / 16f, Looks.overWhite(s.average()) | 0xFF000000, Looks.whiteU, Looks.whiteV, Looks.whiteU, Looks.whiteV, light, look);
			return;
		}
		// Here a picture cannot repeat, so each block gets its own face.
		float w = (s.u1() - s.u0()) / 16, h = (s.v1() - s.v0()) / 16;
		int a0 = alongZ ? z0 : x0, a1 = alongZ ? z1 : x1, b0 = flat ? z0 : y0, b1 = flat ? z1 : y1;
		for (int b = b0, nb; b < b1; b = nb) {
			nb = Math.min(b1, Math.floorDiv(b, 16) * 16 + 16);
			for (int a = a0, na; a < a1; a = na) {
				na = Math.min(a1, Math.floorDiv(a, 16) * 16 + 16);
				int l = Math.floorMod(a, 16), r = l + na - a, u = Math.floorMod(b, 16), o = u + nb - b;
				boolean back = face == EAST || face == NORTH;
				float u0 = s.u0() + (back ? 16 - r : l) * w, u1 = s.u0() + (back ? 16 - l : r) * w, v0 = s.v0() + (face == UP ? u : 16 - o) * h, v1 = s.v0() + (face == UP ? o : 16 - u) * h;
				full(face, (alongZ ? x0 : a) / 16f, (flat ? y0 : b) / 16f, (alongZ ? a : flat ? b : z0) / 16f, (alongZ ? x1 : na) / 16f, (flat ? y1 : nb) / 16f, (alongZ ? na : flat ? nb : z1) / 16f, 0xFFFFFFFF, u0, v0, u1, v1, light, look);
			}
		}
	}

	private boolean inCrown(int p) {
		int l = Math.floorDiv(Voxels.y(p), step) - bottom;
		return l >= 0 && l < layers && grid[l * W * W + Voxels.z(p) / step * W + Voxels.x(p) / step] != 0;
	}

	/** What is left of the colour of a stand-in: between real leaves one sees shadow and wood. */
	private static final int CROWN = 0xF8EEF8;

	private int unit() { return step > 16 ? 2 : 1; }

	/** Whether a box covers the ground of its cell completely. */
	private boolean blanket(int cell) {
		int c = distant && step >= 8 ? t.crown[cell] : 0, u = unit();
		return c != 0 && Canopy.x(c) <= 0 && Canopy.z(c) <= 0 && (Canopy.x(c) + Canopy.width(c)) * u >= step && (Canopy.z(c) + Canopy.depth(c)) * u >= step;
	}

	/** How high the box of the next cell reaches where it hides this whole side of ours, or NONE. The box in blocks within the tile. */
	private int behind(int nx, int nz, int d, int x0, int z0, int x1, int z1) {
		// Next to another tile the side has to stay: that one may have other detail.
		if (nx < 0 || nz < 0 || nx >= N || nz >= N || step < 8) return NONE;
		int n = idx(nx, nz), c = t.crown[n], u = unit();
		if (c == 0 || t.ground[n] == NONE) return NONE;
		int ax = nx * step + Canopy.x(c) * u, bx = ax + Canopy.width(c) * u, az = nz * step + Canopy.z(c) * u, bz = az + Canopy.depth(c) * u;
		boolean over = d == EAST ? ax <= x1 && bx > x1 : d == WEST ? bx >= x0 && ax < x0 : d == SOUTH ? az <= z1 && bz > z1 : bz >= z0 && az < z0;
		return over && (d == EAST || d == WEST ? az <= z0 && bz >= z1 : ax <= x0 && bx >= x1) ? t.floor(n) + Canopy.high(c) : NONE;
	}

	/** Trees keep the pictures of single blocks, whatever the size of the cells around them. */
	private int leafy() { return layout.compact && step <= 16 ? FINE : 0; }

	private void distantCrowns(int px, int pz) {
		int flags = leafy();
		for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) {
			int i = idx(px + x, pz + z), c = t.crown[i], more = t.crownMore[i], g = t.floor(i), u = unit();
			if (c == 0 || t.ground[i] == NONE) continue;
			int cx = (px + x) * step, cz = (pz + z) * step, x0 = cx + Canopy.x(c) * u, z0 = cz + Canopy.z(c) * u, x1 = x0 + Canopy.width(c) * u, z1 = z0 + Canopy.depth(c) * u, high = Canopy.high(c), top = g + high;
			var look = Looks.get(t.crownLook[i]);
			int tint = t.crownTint[i] & 0xFF000000 | Looks.mul(t.crownTint[i] & 0xFFFFFF, CROWN) & 0xFFFFFF;
			boolean snow = (tint & Voxels.SNOWY) != 0, ice = look.state().is(Blocks.PACKED_ICE), full = blanket(i);
			var cap = snow ? Looks.of(Blocks.SNOW) : look;
			tint &= 0xFFFFFF;
			int foot = ice ? g : g + Canopy.foot(c);
			// Nobody drew the ground below it.
			if (full) foot = g;
			boolean stem = Canopy.trunk(more), guess = more == 0 && !ice && step <= 8;
			int wide = step >= 16 ? 2 : 1;
			if (foot > g && (stem || guess) && wide > small * THIN) {
				int mx = stem ? cx + Canopy.trunkX(more) : (x0 + x1) / 2, mz = stem ? cz + Canopy.trunkZ(more) : (z0 + z1) / 2;
				var bark = Looks.trunk(look);
				for (int s = 0; s < 4; s++) {
					group = STEMS + s;
					quad(SIDES[s], mx, g, mz, mx + wide, foot, mz + wide, 0xFFFFFF, bark.side(), 12, flags, bark);
				}
				group = -1;
			}
			int[] from = new int[6];
			boolean touches = false;
			for (int s : SIDES) {
				int other = behind(px + x + DX[s], pz + z + DZ[s], s, x0, z0, x1, z1);
				touches |= other != NONE;
				from[s] = Math.max(foot, other);
			}
			int peak = Canopy.peak(more), tip = top;
			// Without knowing better, a crown gets narrower at its top.
			if (more == 0 && !full && !touches && Math.min(x1 - x0, z1 - z0) >= 5 && high >= 5 && small <= 1) tip = top - Math.max(1, (top - foot) * 2 / 5);
			quad(UP, x0, tip, z0, x1, tip, z1, snow ? 0xFFFFFF : tint, cap.top(), 15, flags, cap);
			for (int s : SIDES) if (from[s] < tip) quad(s, x0, from[s], z0, x1, tip, z1, tint, look.side(), 13, flags, look);
			if (tip < top) box(x0 + 1, tip, z0 + 1, x1 - x0 - 2, z1 - z0 - 2, top, tint, look, cap, snow, flags);
			else if (peak >= small) box(x0 + Canopy.peakX(more) * u, top, z0 + Canopy.peakZ(more) * u, Canopy.peakWidth(more) * u, Canopy.peakDepth(more) * u, top + peak, tint, look, cap, snow, flags);
		}
	}

	private void box(int x0, int y0, int z0, int w, int d, int y1, int tint, Looks.Look look, Looks.Look cap, boolean snow, int flags) {
		if (y1 <= y0) return;
		quad(UP, x0, y1, z0, x0 + w, y1, z0 + d, snow ? 0xFFFFFF : tint, cap.top(), 15, flags, cap);
		for (int s : SIDES) quad(s, x0, y0, z0, x0 + w, y1, z0 + d, tint, look.side(), 13, flags, look);
	}

	// ---- buildings

	/** Capture has already joined the faces of each chunk; here they only move to their place. */
	private void built(int px, int pz, boolean clear) {
		int size = PART * step;
		for (var b : t.builds) {
			if (b.x() / size != px / PART || b.z() / size != pz / PART) continue;
			int[] f = b.faces();
			for (int i = 0; i < f.length; i += 5) {
				int a = f[i], face = a >> 18 & 7, flags = a >> 21 & 7, day = a >>> 28;
				if ((flags & 3) != 0 != clear) continue;
				// Buffers end at 2 GB, and long before that the graphics card would be full.
				if (buf.position() > 1 << 27) break;
				int x0 = a & 511, z0 = a >> 9 & 511, x1 = f[i + 1] & 511, z1 = f[i + 1] >> 9 & 511, y0 = (f[i + 2] & 0xFFFF) - 32768, y1 = (f[i + 2] >>> 16) - 32768;
				// From afar the small parts are less than a pixel.
				if (step >= 4 && Math.max(x1 - x0, Math.max(y1 - y0, z1 - z0)) < step * 4) continue;
				var s = Looks.sprite(f[i + 3]);
				int tint = f[i + 4];
				if ((flags & Form.PLAIN) != 0) {
					tint = Looks.overWhite(tint);
					s = Looks.of(Blocks.SNOW).top();
				}
				glow = a >>> 24 & 15;
				fine(face, x0 + b.x() * 16, y0, z0 + b.z() * 16, x1 + b.x() * 16, y1, z1 + b.z() * 16, tint, s, day, flags & 3);
			}
			glow = 0;
		}
	}

	private void fine(int face, int x0, int y0, int z0, int x1, int y1, int z1, int tint, Looks.Sprite s, float light, int flags) {
		mesh.minY = Math.min(mesh.minY, Math.floorDiv(y0, 16));
		mesh.maxY = Math.max(mesh.maxY, -Math.floorDiv(-y1, 16));
		mesh.tops[part] = Math.max(mesh.tops[part], -Math.floorDiv(-y1, 16));
		if (layout.compact) {
			// At 32 blocks per cell sixteenths no longer fit.
			if (step <= 16) compact(face, x0, y0, z0, x1, y1, z1, tint, s, light, FINE | (flags != 0 ? CUT : 0));
			else compact(face, x0 + 8 >> 4, y0 + 8 >> 4, z0 + 8 >> 4, x1 + 8 >> 4, y1 + 8 >> 4, z1 + 8 >> 4, tint, s, light, flags != 0 ? CUT : 0);
			return;
		}
		var look = Looks.of(Blocks.STONE);
		boolean small = x1 - x0 <= 16 && y1 - y0 <= 16 && z1 - z0 <= 16;
		if (!small && step <= 2) {
			// Textures cannot repeat here, so each block gets its own face.
			boolean flat = face == UP || face == DOWN, alongZ = face == WEST || face == EAST;
			for (int b = flat ? z0 : y0, endB = flat ? z1 : y1; b < endB; b += 16) for (int c = alongZ ? z0 : x0, endC = alongZ ? z1 : x1; c < endC; c += 16) {
				if (flat) fine(face, c, y0, b, c + 16, y1, b + 16, tint, s, light, flags);
				else if (alongZ) fine(face, x0, b, c, x1, b + 16, c + 16, tint, s, light, flags);
				else fine(face, c, b, z0, c + 16, b + 16, z1, tint, s, light, flags);
			}
			return;
		}
		if (small && step <= 2) full(face, x0 / 16f, y0 / 16f, z0 / 16f, x1 / 16f, y1 / 16f, z1 / 16f, tint | 0xFF000000, s.u0(), s.v0(), s.u1(), s.v1(), light, look);
		else full(face, x0 / 16f, y0 / 16f, z0 / 16f, x1 / 16f, y1 / 16f, z1 / 16f, Looks.overWhite(Looks.mul(s.average(), tint)) | (flags != 0 ? 0x80000000 : 0xFF000000), Looks.whiteU, Looks.whiteV, Looks.whiteU, Looks.whiteV, light, look);
	}

	// ---- plants

	private void plants() {
		var v = t.trees.plants;
		if (v == null || step > Plants.STEP) return;
		int n = v.looks.size(), size = PART * step;
		var states = new BlockState[n];
		var pictures = new Looks.Sprite[n];
		for (int i = 0; i < n; i++) {
			states[i] = Plants.state(v.looks.getShort(i));
			pictures[i] = Looks.sprite(v.looks.getShort(i) & 0xFFFF);
		}
		it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap hanging = null;
		short grass = Looks.of(Blocks.GRASS_BLOCK).index();
		int full = Looks.get(grass).topColor();
		var at = new net.minecraft.core.BlockPos.MutableBlockPos();
		for (int i = 0; i < v.size(); i++) {
			// The list begins in the border.
			int p = v.pos.getInt(i), x = Voxels.x(p) - step, y = Voxels.y(p), z = Voxels.z(p) - step, k = v.kind.getShort(i);
			if (x < 0 || z < 0 || x >= N * step || z >= N * step) continue;
			int cell = idx(x / step, z / step), tint = v.tints.getInt(k);
			int quarters = tint >>> Plants.QUARTERS;
			if ((tint & Plants.HANGING) != 0) {
				if (hanging == null) (hanging = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap()).defaultReturnValue(-1);
				hanging.put(p, k);
				continue;
			}
			if (t.ground[cell] == NONE || y < t.ground[cell] - (step - 1) || t.water[cell] != NONE && y < t.water[cell]) continue;
			if ((tint & Plants.GRASSY) != 0 && t.topLook[cell] == grass) tint = ratio(t.topColor[cell], full);
			part = z / size * PARTS + x / size;
			glow = lamp(cell);
			// A chunk may have been left before its light was done.
			float li = Math.max(groundLight(cell), lightAt(cell, t.ground[cell]));
			var o = states[k].getOffset(at.set(x + originX, y, z + originZ));
			float ox = x + (float) o.x, oy = y + (float) o.y, oz = z + (float) o.z;
			mesh.maxY = Math.max(mesh.maxY, y + 1);
			tint = tint & 0xFFFFFF;
			if (quarters == 0) for (int turn = 0; turn < 2; turn++) plant(turn, 0, ox, oy, oz, tint, pictures[k], li, states[k]);
			else {
				var kind = Plants.of(states[k]);
				float high = y + (kind == null ? 1 : kind.high()) / 16f;
				if (quarters == 15) plant(-1, 1, x, high, z, tint, pictures[k], li, states[k]);
				else for (int q = 0; q < 4; q++) if ((quarters >> q & 1) != 0) plant(-1, .5f, x + (q & 1) * .5f, high, z + (q >> 1) * .5f, tint, pictures[k], li, states[k]);
			}
		}
		glow = 0;
		if (hanging != null) vines(hanging, v, pictures);
	}

	/** Vines: one long face for all that hang below each other on the same side. Without a block behind them they are seen from there as well. */
	private void vines(it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap hanging, Voxels v, Looks.Sprite[] pictures) {
		int up = 1 << 20;
		var look = Looks.of(Blocks.VINE);
		for (var e : hanging.int2IntEntrySet()) {
			int p = e.getIntKey(), k = e.getIntValue(), tint = v.tints.getInt(k), x = Voxels.x(p) - step, y = Voxels.y(p), z = Voxels.z(p) - step;
			part = z / (PART * step) * PARTS + x / (PART * step);
			for (int i = 0; i < 4; i++) {
				int side = 1 << Plants.QUARTERS + i, d = SIDES[i];
				if ((tint & side) == 0) continue;
				int behind = DX[d] + (DZ[d] << 10);
				boolean bare = bare(p + behind);
				if (hangs(hanging, v, p + up, side, tint) && bare(p + up + behind) == bare) continue;
				int n = 1;
				while (hangs(hanging, v, p - n * up, side, tint) && bare(p - n * up + behind) == bare) n++;
				float light = lightAt(idx(x / step, z / step), y);
				for (int back = 0; back < (bare ? 2 : 1); back++) {
					group = VINES;
					vine(SIDES[back == 0 ? i ^ 2 : i], d, x, y - n + 1, z, n, tint & 0xFFFFFF, pictures[k], light, look);
				}
			}
		}
		group = -1;
	}

	private static boolean hangs(it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap hanging, Voxels v, int p, int side, int tint) {
		int k = hanging.get(p);
		if (k < 0) return false;
		int other = v.tints.getInt(k);
		return (other & side) != 0 && (other & 0xFFFFFF) == (tint & 0xFFFFFF);
	}

	private boolean bare(int p) { return !inCrown(p) && (trunks == null || !trunks.containsKey(p)); }

	/** d: the way it faces; at: the side of its block it hangs on. */
	private void vine(int d, int at, int x, int y, int z, int high, int tint, Looks.Sprite s, float light, Looks.Look look) {
		mesh.maxY = Math.max(mesh.maxY, y + high);
		mesh.minY = Math.min(mesh.minY, y);
		mesh.tops[part] = Math.max(mesh.tops[part], y + high);
		int x0 = x * 16 + (at == EAST ? 15 : at == WEST ? 1 : 0), z0 = z * 16 + (at == SOUTH ? 15 : at == NORTH ? 1 : 0), x1 = at == EAST || at == WEST ? x0 : x0 + 16, z1 = at == NORTH || at == SOUTH ? z0 : z0 + 16;
		if (layout.compact) {
			compact(d, x0, y * 16, z0, x1, (y + high) * 16, z1, tint, new Looks.Sprite(s.u0(), s.v0(), s.u1(), s.v1(), s.average(), s.log2(), Looks.STILL), light, FINE | CUT);
			return;
		}
		boolean own = group < 0 && !wet;
		if (own) group = OPEN;
		else mesh.cut |= !wet && group < OPEN;
		// Here a picture cannot repeat.
		for (int i = 0; i < high; i++) full(d, x0 / 16f, y + i, z0 / 16f, x1 / 16f, y + i + 1, z1 / 16f, 0xFF000000 | tint, s.u0(), s.v0(), s.u1(), s.v1(), light, look);
		if (own) group = -1;
	}

	/** One picture from edge to edge of a block; turn -1: part of one on the ground, so wide. Corners as in corner(). */
	private void plant(int turn, float wide, float x, float y, float z, int tint, Looks.Sprite s, float light, BlockState state) {
		begin(PLANTS);
		boolean flat = turn < 0;
		float inX = x - (float) Math.floor(x), inZ = z - (float) Math.floor(z);
		int abgr = 0xFF000000 | (tint & 255) << 16 | tint & 0xFF00 | tint >> 16 & 255;
		if (layout.compact) {
			// Face 6 tells the shader that the picture goes from corner to corner.
			int info = (flat ? UP : 6) | s.log2() << 3 | FINE | CUT | glow << 10, lights = corner(3, light) * 0x1010101, high = Math.round((y - mesh.base) * 16);
			float l = flat ? 0 : .05f, r = flat ? wide : .95f;
			int px = Math.round((x + l) * 16), pz = Math.round((z + (turn == 1 ? r : l)) * 16), endZ = Math.round((z + (turn == 1 ? l : r)) * 16);
			record(px, high, pz, info, Math.round((x + r) * 16) - px, Math.abs(endZ - pz), abgr & 0xFFFFFF | (flat ? 0 : turn == 1 ? 4 : 2) << 24, s, lights);
			return;
		}
		if (pulled) {
			// Laid like the top of a block, or crosswise. A flat one says where in its picture it begins and how wide it is.
			int lights = corner(3, light) * 0x1010101, px = Math.round(x * 16), pz = Math.round(z * 16), size = Math.round(wide * 16), ix = Math.round(inX * 16), iz = Math.round(inZ * 16);
			float w = s.u1() - s.u0(), h = s.v1() - s.v0();
			int kind = flat ? 3 : turn == 1 ? 2 : 1, mat = layout.materialId.applyAsInt(state), high = Math.round((y - mesh.base) * 16);
			if (flat) whole(px, high, pz, UP | 1 << 7 | kind << 9, size, size, abgr, unorm(s.u0() + w * inX, s.v0() + h * inZ), unorm(s.u0() + w * (inX + wide), s.v0() + h * (inZ + wide)), lights, mat, ix | iz << 5 | size << 10);
			else whole(px + 1, high, turn == 1 ? pz + 15 : pz + 1, UP | 1 << 7 | kind << 9, 14, 14, abgr, unorm(s.u0(), s.v0()), unorm(s.u1(), s.v1()), lights, mat, 0);
			return;
		}
		for (int c = 0; c < 4; c++) {
			boolean right = c >= 2, up = c == 0 || c == 3;
			float a = right ? .95f : .05f, px = x + (flat ? right ? wide : 0 : a), py = y + (!flat && up ? 1 : 0), pz = z + (flat ? up ? 0 : wide : turn == 0 ? a : 1 - a);
			int p = buf.position();
			float u = right ? s.u1() : s.u0(), v = up ? s.v0() : s.v1();
			if (flat) {
				u = s.u0() + (s.u1() - s.u0()) * (inX + (right ? wide : 0));
				v = s.v0() + (s.v1() - s.v0()) * (inZ + (up ? 0 : wide));
			}
			if (packed) {
				half(p, px, py - mesh.base, pz);
				buf.putInt(p + uv, unorm(u, v)).putInt(p + mid, unorm((s.u0() + s.u1()) / 2, (s.v0() + s.v1()) / 2));
			} else {
				buf.putFloat(p + pos, px).putFloat(p + pos + 4, py).putFloat(p + pos + 8, pz).putFloat(p + uv, u).putFloat(p + uv + 4, v);
				if (mid >= 0) buf.putFloat(p + mid, (s.u0() + s.u1()) / 2).putFloat(p + mid + 4, (s.v0() + s.v1()) / 2);
			}
			buf.putInt(p + col, abgr);
			if (this.light >= 0) buf.putShort(p + this.light, (short) (glow * 16)).putShort(p + this.light + 2, (short) ((corner(3, light) & 63) * 4));
			if (nor >= 0) buf.putInt(p + nor, 0x7F00);
			if (ent >= 0) buf.putShort(p + ent, (short) layout.materialId.applyAsInt(state)).putShort(p + ent + 2, (short) -1);
			if (tan >= 0) buf.putInt(p + tan, 0x7F00007F);
			if (midBlock >= 0) buf.putInt(p + midBlock, 0);
			buf.position(p + stride);
		}
	}

	// ---- ground

	private int lamp(int cell) { return t.light == null ? 0 : t.light[cell] & 15; }

	/** Sky light on the ground: as in the real chunk if that is known. */
	private float groundLight(int cell) {
		if (step > 4 || t.light == null || t.light[cell] == (byte) 0xF0 || t.water[cell] != NONE) return lightAt(cell, t.ground[cell]);
		int l = t.light[cell] >> 4 & 15;
		return l >= 14 ? 15 : l | 1;
	}

	private void tops(int px, int pz) {
		boolean[] done = new boolean[PART * PART];
		for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) {
			int i = idx(px + x, pz + z), y = t.ground[i];
			if (y == NONE) mesh.holes = true;
			int square = (pz + z) * LOWS / N * LOWS + (px + x) * LOWS / N;
			mesh.low[square] = (short) Math.min(mesh.low[square], y);
			if (y == NONE || done[z * PART + x]) continue;
			mesh.minGround = Math.min(mesh.minGround, y);
			if (blanket(i)) continue;
			float li = groundLight(i);
			int w = 1, h = 1;
			int key = soft ? key(UP, i, y) : 0;
			while (w < run && x + w < PART && evenA(key) && !done[z * PART + x + w] && sameTop(i, i + w, li) && (!soft || key(UP, i + w, y) == key)) w++;
			grow:
			while (h < run && z + h < PART && evenB(key)) {
				for (int k = 0; k < w; k++) if (done[(z + h) * PART + x + k] || !sameTop(i, i + h * W + k, li) || soft && key(UP, i + h * W + k, y) != key) break grow;
				h++;
			}
			for (int a = 0; a < h; a++) for (int b = 0; b < w; b++) done[(z + a) * PART + x + b] = true;
			var look = Looks.get(t.topLook[i]);
			glow = lamp(i);
			corners = key;
			smooth = soft;
			quad(UP, (px + x) * step, y, (pz + z) * step, (px + x + w) * step, y, (pz + z + h) * step, ratio(t.topColor[i], look.topColor()), look.top(), li, 0, look);
			smooth = false;
			glow = 0;
		}
	}

	private boolean sameTop(int a, int b, float light) {
		return !blanket(b) && t.ground[a] == t.ground[b] && t.topColor[a] == t.topColor[b] && t.topLook[a] == t.topLook[b] && groundLight(b) == light && lamp(a) == lamp(b);
	}

	/** Whether light gets into a block, from above or as part of a cave. */
	private boolean open(int cell, int y) {
		int g = t.ground[cell];
		if (g == NONE || y >= g) return true;
		return inCave(cell, y);
	}

	private boolean inCave(int cell, int y) { return inCave(t.hollow[cell], y); }

	private static boolean inCave(int[] c, int y) {
		if (c == null) return false;
		int lo = 0, hi = c.length - 1;
		// Mostly asked for blocks of the surface, far above.
		if (hi < 0 || y > Caves.y(c[hi]) || y < Caves.y(c[0])) return false;
		while (lo <= hi) {
			int m = lo + hi >>> 1, at = Caves.y(c[m]);
			if (at == y) return true;
			if (at < y) lo = m + 1;
			else hi = m - 1;
		}
		return false;
	}

	/** Which block a cave has cut into, as in the walls of the ground. */
	private Looks.Look rock(int cell, int y) { return rock(cell, t.ground[cell], y); }

	private Looks.Look rock(int cell, int ground, int y) {
		int depth = ground - y;
		var look = Looks.get(t.sideLook[cell]);
		if (t.ground[cell] != NONE && depth <= 4) return depth <= 1 && look.state().getBlock() != Blocks.GRASS_BLOCK ? look : Looks.of(look.below());
		var deep = Looks.of(look.deep());
		return y < 4 && deep.state().getBlock() == Blocks.STONE ? Looks.of(Blocks.DEEPSLATE) : deep;
	}

	/** Floors, ceilings and walls of caves, as far as daylight reaches. */
	private void caves(int px, int pz) {
		for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) {
			int i = idx(px + x, pz + z), x0 = (px + x) * step, z0 = (pz + z) * step;
			int[] c = t.hollow[i];
			if (c == null || t.ground[i] == NONE) continue;
			for (int k = 0; k < c.length; k++) {
				int y = Caves.y(c[k]), floor = (c[k] & 0xFFFF) - 1;
				if (floor >= 0) {
					var look = Looks.get((short) floor);
					var block = look.state().getBlock();
					glow = block == Blocks.LAVA ? 15 : 0;
					int tint = block == Blocks.GRASS_BLOCK && t.topLook[i] == floor ? ratio(t.topColor[i], look.topColor()) : block == Blocks.WATER ? 0x3F76E4 : 0xFFFFFF;
					quad(UP, x0, y, z0, x0 + step, y, z0 + step, tint, look.top(), Caves.light(c[k]), 0, look);
					glow = 0;
				}
				if (k == c.length - 1 || Caves.y(c[k + 1]) != y + 1) {
					var look = rock(i, y + 1);
					quad(DOWN, x0, y + 1, z0, x0 + step, y + 1, z0 + step, 0xFFFFFF, look.side(), Caves.light(c[k]), 0, look);
				}
			}
			for (int d : SIDES) {
				int n = i + DX[d] + DZ[d] * W, face = d == WEST ? EAST : d == EAST ? WEST : d == NORTH ? SOUTH : NORTH, bx = x0 + DX[d] * step, bz = z0 + DZ[d] * step;
				for (int k = 0; k < c.length; ) {
					int y = Caves.y(c[k]), end = k + 1;
					if (open(n, y)) {
						k++;
						continue;
					}
					var look = rock(n, y);
					int li = Caves.light(c[k]);
					while (end < c.length && Caves.y(c[end]) == y + end - k && Math.abs(Caves.light(c[end]) - li) < 2 && !open(n, y + end - k) && rock(n, y + end - k) == look) end++;
					quad(face, bx, y, bz, bx + step, y + end - k, bz + step, 0xFFFFFF, look.side(), li, 0, look);
					k = end;
				}
			}
		}
	}

	/**
	 * Dark floors below everything. A cave can lead over the edge of a tile to one that is built without caves so far, or whose cells are bigger.
	 * There one would look out below the land into the sky. The first floor is close, as tiles further away may be off the screen or behind a hill;
	 * the second one, at the same height everywhere, is for what gets past the edge of the first.
	 */
	private void bottom(int px, int pz) {
		// Without caves, as in the End, nobody can look out below the land, and the floors themselves would be seen between the islands.
		if (t.alone || t.solid) return;
		for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) if (t.ground[idx(px + x, pz + z)] == NONE) return; // Islands in the void really have nothing below.
		if (lowest == Integer.MAX_VALUE) for (int i = 0; i < W * W; i++) {
			if (t.ground[i] != NONE) lowest = Math.min(lowest, t.ground[i]);
			if (t.hollow != null && t.hollow[i] != null) lowest = Math.min(lowest, Caves.y(t.hollow[i][0]));
		}
		int near = Math.floorDiv(lowest - 2, 16) * 16, deep = Math.min(t.sea - 128, near - 16);
		floor(px, pz, near);
		floor(px, pz, deep);
	}

	/** The lowest place of the tile, ground or cave. */
	private int lowest = Integer.MAX_VALUE;

	private void floor(int px, int pz, int y) {
		int x0 = px * step, z0 = pz * step, x1 = x0 + PART * step, z1 = z0 + PART * step;
		var look = Looks.of(Blocks.DEEPSLATE);
		// It lies outside of the bounds on purpose, or more tiles would have to be drawn.
		if (layout.compact) compact(UP, x0, y, z0, x1, y, z1, 0xFFFFFF, look.top(), 0, 0);
		else full(UP, x0, y, z0, x1, y, z1, Looks.overWhite(look.top().average()) | 0xFF000000, Looks.whiteU, Looks.whiteV, Looks.whiteU, Looks.whiteV, 0, look);
	}

	private void beyond() {
		var b = t.beyond;
		for (var e : b.columns().int2ObjectEntrySet()) {
			int x = TileData.Beyond.x(e.getIntKey()), z = TileData.Beyond.z(e.getIntKey()), x0 = x * step, z0 = z * step;
			int side = x < 0 ? 0 : x >= N ? 2 : z < 0 ? 1 : 3;
			part = Math.clamp(z / PART, 0, PARTS - 1) * PARTS + Math.clamp(x / PART, 0, PARTS - 1);
			group = BEYOND + side;
			int[] c = e.getValue();
			for (int k = 0; k < c.length; k++) {
				int y = Caves.y(c[k]), floor = (c[k] & 0xFFFF) - 1;
				if (floor >= 0) {
					var look = Looks.get((short) floor);
					var block = look.state().getBlock();
					int i = nearest(x, z);
					glow = block == Blocks.LAVA ? 15 : 0;
					int tint = block == Blocks.GRASS_BLOCK && t.topLook[i] == floor ? ratio(t.topColor[i], look.topColor()) : block == Blocks.WATER ? 0x3F76E4 : 0xFFFFFF;
					quad(UP, x0, y, z0, x0 + step, y, z0 + step, tint, look.top(), Caves.light(c[k]), 0, look);
					glow = 0;
				}
				if (k == c.length - 1 || Caves.y(c[k + 1]) != y + 1) {
					var look = rockBeyond(x, y + 1, z);
					quad(DOWN, x0, y + 1, z0, x0 + step, y + 1, z0 + step, 0xFFFFFF, look.side(), Caves.light(c[k]), 0, look);
				}
			}
			for (int d : SIDES) {
				int nx = x + DX[d], nz = z + DZ[d], face = d == WEST ? EAST : d == EAST ? WEST : d == NORTH ? SOUTH : NORTH, bx = nx * step, bz = nz * step;
				for (int k = 0; k < c.length; ) {
					int y = Caves.y(c[k]), end = k + 1;
					if (openBeyond(nx, y, nz)) {
						k++;
						continue;
					}
					var look = rockBeyond(nx, y, nz);
					int li = Caves.light(c[k]);
					while (end < c.length && Caves.y(c[end]) == y + end - k && Math.abs(Caves.light(c[end]) - li) < 2 && !openBeyond(nx, y + end - k, nz) && rockBeyond(nx, y + end - k, nz) == look) end++;
					quad(face, bx, y, bz, bx + step, y + end - k, bz + step, 0xFFFFFF, look.side(), li, 0, look);
					k = end;
				}
			}
		}
		group = -1;
	}

	/** The cell of the tile, with its border, that is closest to one outside. */
	private static int nearest(int x, int z) { return idx(Math.clamp(x, -1, N), Math.clamp(z, -1, N)); }

	private boolean openBeyond(int x, int y, int z) {
		if (x >= 0 && z >= 0 && x < N && z < N) return open(idx(x, z), y);
		int key = TileData.Beyond.key(x, z), g = t.beyond.ground().getOrDefault(key, NONE);
		// Where nobody looked any further it goes on.
		return g == NONE || y >= g || inCave(t.beyond.columns().get(key), y);
	}

	private Looks.Look rockBeyond(int x, int y, int z) {
		int i = nearest(x, z), g = t.beyond.ground().getOrDefault(TileData.Beyond.key(x, z), t.ground[i]);
		return rock(i, g, y);
	}

	/** Islands that float: their sides as far as they go, and what one sees from below. */
	private void islands(int px, int pz) {
		for (int d : SIDES) cliffs(px, pz, d);
		boolean[] done = new boolean[PART * PART];
		for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) {
			int i = idx(px + x, pz + z);
			if (t.ground[i] == NONE || t.under[i] == NONE) continue;
			short[] more = t.deeper.get(i);
			for (int k = 0; more != null && k < more.length; k += 2) {
				level(UP, px + x, pz + z, 1, 1, more[k], i, 0);
				level(DOWN, px + x, pz + z, 1, 1, more[k + 1], i, 0);
			}
			if (done[z * PART + x]) continue;
			int y = t.under[i], w = 1, h = 1, key = soft ? key(DOWN, i, y - 1) : 0;
			while (w < run && x + w < PART && evenA(key) && !done[z * PART + x + w] && sameBelow(i, i + w, key)) w++;
			grow:
			while (h < run && z + h < PART && evenB(key)) {
				for (int k = 0; k < w; k++) if (done[(z + h) * PART + x + k] || !sameBelow(i, i + h * W + k, key)) break grow;
				h++;
			}
			for (int a = 0; a < h; a++) for (int b = 0; b < w; b++) done[(z + a) * PART + x + b] = true;
			level(DOWN, px + x, pz + z, w, h, y, i, key);
		}
	}

	private boolean sameBelow(int a, int b, int key) {
		return t.ground[b] != NONE && t.under[a] == t.under[b] && t.topLook[a] == t.topLook[b] && t.sideLook[a] == t.sideLook[b] && t.sideColor[a] == t.sideColor[b] && (!soft || key(DOWN, b, t.under[b] - 1) == key);
	}

	private void level(int face, int x, int z, int w, int h, int y, int i, int key) {
		var look = Looks.get(step < 4 ? t.sideLook[i] : t.topLook[i]);
		if (step < 4) look = Looks.of(look.deep());
		corners = key;
		smooth = key != 0;
		quad(face, x * step, y, z * step, (x + w) * step, y, (z + h) * step, step < 4 ? 0xFFFFFF : ratio(t.sideColor[i], look.topColor()), step < 4 ? look.side() : look.top(), 15, 0, look);
		smooth = false;
	}

	/** Free parts of one side of a cell: top of the layer they belong to, upper and lower end. */
	private int[] open = new int[24], next = new int[24];

	/** beside: the cell on that side, or -1 where the tile ends. There the whole side is needed: the next one may have bigger cells, or be bent another way. */
	private int[] open(int i, int beside, int[] out) {
		short[] more = t.deeper.get(i);
		int n = 0;
		for (int k = -2; k < (more == null ? 0 : more.length); k += 2) {
			int top = k < 0 ? t.ground[i] : more[k], low = k < 0 ? t.under[i] : more[k + 1];
			for (int to = top; to > low; ) {
				while (beside >= 0 && to > low && t.ground[beside] != NONE && to <= t.ground[beside] && t.filled(beside, to - 1)) to = Math.max(low, ends(beside, to - 1));
				if (to <= low) break;
				int from = beside < 0 || t.ground[beside] == NONE ? low : Math.max(low, begins(beside, to - 1));
				if (n + 4 > out.length) out = Arrays.copyOf(out, n * 2);
				out[n++] = top;
				out[n++] = to;
				out[n++] = from;
				to = from;
			}
		}
		out = n + 1 > out.length ? Arrays.copyOf(out, n + 1) : out;
		out[n] = Integer.MIN_VALUE;
		return out;
	}

	/** The lowest block of the layer a block belongs to. */
	private int ends(int i, int y) {
		if (t.under[i] == NONE) return Integer.MIN_VALUE;
		if (y >= t.under[i]) return t.under[i];
		short[] more = t.deeper.get(i);
		for (int k = 0; k < more.length; k += 2) if (y >= more[k + 1]) return more[k + 1];
		return Integer.MIN_VALUE;
	}

	/** The top of the next layer below an open block. */
	private int begins(int i, int y) {
		if (y >= t.ground[i]) return t.ground[i];
		short[] more = t.deeper.get(i);
		if (more != null) for (int k = 0; k < more.length; k += 2) if (y >= more[k]) return more[k];
		return Integer.MIN_VALUE;
	}

	private static boolean same(int[] a, int[] b) {
		for (int k = 0; ; k++) {
			if (a[k] != b[k]) return false;
			if (a[k] == Integer.MIN_VALUE) return true;
		}
	}

	private void cliffs(int px, int pz, int d) {
		boolean alongZ = d == WEST || d == EAST;
		int along = alongZ ? W : 1, out = DX[d] + DZ[d] * W;
		for (int a = 0; a < PART; a++) for (int b = 0; b < PART; b++) {
			int x = px + (alongZ ? a : b), z = pz + (alongZ ? b : a), i = idx(x, z), run = 1;
			if (t.ground[i] == NONE || t.under[i] == NONE) continue;
			boolean edge = x + DX[d] < 0 || z + DZ[d] < 0 || x + DX[d] >= N || z + DZ[d] >= N;
			open = open(i, edge ? -1 : i + out, open);
			if (open[0] == Integer.MIN_VALUE) continue;
			while (run < this.run && b + run < PART) {
				int o = i + run * along;
				if (t.ground[o] == NONE || t.under[o] == NONE || t.topLook[o] != t.topLook[i] || t.sideLook[o] != t.sideLook[i] || t.topColor[o] != t.topColor[i] || t.sideColor[o] != t.sideColor[i]) break;
				next = open(o, edge ? -1 : o + out, next);
				if (!same(open, next)) break;
				boolean shade = true;
				for (int k = 0; soft && shade && open[k] != Integer.MIN_VALUE; k += 3) shade = sameShade(d, i + out, o + out, open[k + 2], open[k + 1]);
				if (!shade) break;
				run++;
			}
			b += run - 1;
			for (int k = 0; open[k] != Integer.MIN_VALUE; k += 3) {
				cutHigh = open[k + 1];
				wall(d, x, z, i, run, alongZ, open[k], open[k + 2], lightAt(i + out, Math.max(open[k + 2], open[k + 1] - 3)));
			}
			cutHigh = Integer.MAX_VALUE;
		}
	}

	/** Part of a wall that is really there: from the lower to the upper height. */
	private int cutLow = Integer.MIN_VALUE, cutHigh = Integer.MAX_VALUE;

	/** Lower end of the wall on one side of a cell, or NONE if there is none. */
	private int foot(int x, int z, int d, int skirt) {
		int y = t.ground[idx(x, z)], nx = x + DX[d], nz = z + DZ[d], ny = t.ground[idx(nx, nz)];
		if (y == NONE) return NONE;
		// Floating islands (End) get a finite wall instead of one down to nowhere.
		if (ny == NONE) ny = y - Math.max(6, step);
		if (nx < 0 || nz < 0 || nx >= N || nz >= N) {
			ny = Math.min(ny, y) - skirt;
			// On whole layers, so that all of them along the edge can become one face.
			if (layout.joins()) ny = t.sea + Math.floorDiv(ny - t.sea, TileData.terrace(step)) * TileData.terrace(step);
		}
		return ny < y ? ny : NONE;
	}

	private void walls(int px, int pz, int d, int skirt) {
		boolean alongZ = d == WEST || d == EAST;
		for (int a = 0; a < PART; a++) for (int b = 0; b < PART; b++) {
			int x = px + (alongZ ? a : b), z = pz + (alongZ ? b : a), i = idx(x, z), foot = foot(x, z, d, skirt), n = idx(x + DX[d], z + DZ[d]), along = alongZ ? W : 1;
			if (foot == NONE || t.under != null && t.under[i] != NONE) continue;
			int y = t.ground[i], run = 1;
			boolean hollow = t.hollow != null && t.hollow[i] != null;
			// A high wall is one piece, so take the light near its top. The foot may be deep in water or a cave.
			int lit = Math.max(foot, y - 3);
			float li = lightAt(n, lit);
			while (!hollow && run < this.run && b + run < PART && (t.hollow == null || t.hollow[i + run * along] == null) && t.ground[i + run * along] == y && t.topLook[i + run * along] == t.topLook[i] && t.sideLook[i + run * along] == t.sideLook[i] && t.topColor[i + run * along] == t.topColor[i] && t.sideColor[i + run * along] == t.sideColor[i]
				&& foot(alongZ ? x : x + run, alongZ ? z + run : z, d, skirt) == foot && lightAt(n + run * along, lit) == li && (!soft || t.water[n] == t.water[n + run * along] && sameShade(d, n, n + run * along, foot, y))) run++;
			b += run - 1;
			int to = y;
			do {
				if (hollow) {
					// Only what caves have left of it.
					while (to > foot && inCave(i, to - 1)) to--;
					if (to <= foot) break;
					cutHigh = to;
					while (to > foot && !inCave(i, to - 1)) to--;
					cutLow = to;
				} else to = foot;
				wall(d, x, z, i, run, alongZ, y, foot, li);
			} while (to > foot);
			cutLow = Integer.MIN_VALUE;
			cutHigh = Integer.MAX_VALUE;
		}
	}

	private void wall(int d, int x, int z, int i, int run, boolean alongZ, int y, int foot, float li) {
		int x0 = x * step, z0 = z * step, x1 = x0 + (alongZ ? 1 : run) * step, z1 = z0 + (alongZ ? run : 1) * step;
		var look = Looks.get(t.sideLook[i]);
		// Coloured layers need more than one tone. Everything else has the one that its slope has from afar, as smaller cells do.
		if (blocks && t.bands != null && look.deep() == Blocks.TERRACOTTA) {
			stack(d, x0, z0, x1, z1, i, y, foot, li, look);
			return;
		}
		if (step >= 4) {
			look = Looks.get(t.topLook[i]);
			quad(d, x0, Math.max(foot, cutLow), z0, x1, Math.min(y, cutHigh), z1, ratio(t.sideColor[i], look.topColor()), look.top(), li, 0, look);
			return;
		}
		// First the block itself, then what lies below it.
		boolean grass = look.state().getBlock() == Blocks.GRASS_BLOCK;
		if (grass && !layout.compact) {
			// Without the two layer texture of real grass blocks: a green rim above dirt.
			var dirt = Looks.of(Blocks.DIRT);
			band(d, x0, z0, x1, z1, y - 1, y, foot, 0xFFFFFF, dirt.side(), li, 0, dirt);
			if (cutHigh >= y) rim(d, x0, z0, x1, z1, y, ratio(t.topColor[i], look.topColor()), look, li);
		} else {
			band(d, x0, z0, x1, z1, y - 1, y, foot, grass ? ratio(t.topColor[i], look.topColor()) : 0xFFFFFF, look.side(), li, grass ? GRASS : 0, look);
		}
		if (t.bands != null && look.deep() == Blocks.TERRACOTTA) {
			for (int to = y - 1, from; to > foot; to = from) {
				int k = Math.clamp(to - 1 - t.bandsY, 0, t.bands.length - 1);
				from = to - 1;
				while (from > foot && t.bands[Math.clamp(from - 1 - t.bandsY, 0, t.bands.length - 1)] == t.bands[k]) from--;
				var band = Looks.get(t.bands[k]);
				band(d, x0, z0, x1, z1, from, to, foot, 0xFFFFFF, band.side(), li, 0, band);
			}
			return;
		}
		var sub = Looks.of(look.below());
		band(d, x0, z0, x1, z1, y - 4, y - 1, foot, 0xFFFFFF, sub.side(), li, 0, sub);
		var deep = Looks.of(look.deep());
		band(d, x0, z0, x1, z1, foot, y - 4, foot, 0xFFFFFF, deep.side(), li, 0, deep);
	}

	/** A pile of big blocks: the one on top looks like the ground there, those below like what lies deeper. */
	private void stack(int d, int x0, int z0, int x1, int z1, int i, int y, int foot, float li, Looks.Look look) {
		int plain = TileData.wall(step) & 0xFFFFFF;
		boolean grass = look.state().getBlock() == Blocks.GRASS_BLOCK;
		// Blocks lie in layers that count from the sea, whatever height the ground was cut to.
		int from = Math.max(foot, t.sea + Math.floorDiv(y - 1 - t.sea, step) * step);
		if (grass && !layout.compact) {
			int rim = Math.max(from, y - step / 4);
			var dirt = Looks.of(Blocks.DIRT);
			quad(d, x0, rim, z0, x1, y, z1, ratio(t.topColor[i], look.topColor()), look.top(), li, 0, look);
			if (from < rim) quad(d, x0, from, z0, x1, rim, z1, plain, dirt.side(), li, 0, dirt);
		} else quad(d, x0, from, z0, x1, y, z1, grass ? ratio(t.topColor[i], look.topColor()) : t.sideLook[i] == t.topLook[i] ? ratio(t.sideColor[i], look.topColor()) : plain, look.side(), li, grass ? GRASS : 0, look);
		boolean layers = t.bands != null && look.deep() == Blocks.TERRACOTTA;
		for (int to = from; to > foot; to = from) {
			from = layers ? Math.max(foot, to - step) : foot;
			var deep = layers ? Looks.get(t.bands[Math.clamp(to - 1 - t.bandsY, 0, t.bands.length - 1)]) : Looks.of(look.deep());
			quad(d, x0, from, z0, x1, to, z1, plain, deep.side(), li, 0, deep);
		}
	}

	private void band(int d, int x0, int z0, int x1, int z1, int y0, int y1, int foot, int tint, Looks.Sprite s, float li, int flags, Looks.Look look) {
		if (step == 2) tint = Looks.mul(tint, TileData.wall(step)) & 0xFFFFFF;
		int from = Math.max(Math.max(y0, foot), cutLow);
		y1 = Math.min(y1, cutHigh);
		if (from >= y1) return;
		if (soft) {
			int n = z0 / step * W + x0 / step + W + 1 + DX[d] + DZ[d] * W;
			smooth = true;
			// In water it gets darker with every block, and that must not go on above it.
			int wet = t.water[n] == NONE ? from : Math.clamp(t.water[n], from, y1);
			for (int low = from; low < y1; ) {
				corners = key(d, n, low);
				int up = low + 1;
				// Far below the edge there are only skirts nobody gets to see.
				if (low < wet) while (up < wet && evenB(corners) && key(d, n, up) == corners) up++;
				// The sides of islands are open all the way down.
				else if (t.under != null || low < wet + SHADED || low >= y1 - SHADED) while (up < y1 && evenB(corners) && key(d, n, up) == corners) up++;
				else up = Math.max(up, y1 - SHADED);
				quad(d, x0, low, z0, x1, up, z1, tint, s, li, flags, look);
				low = up;
			}
			smooth = false;
			return;
		}
		dip = step <= 2 && Config.INSTANCE.shade && from == foot && y1 - from <= 3 ? 4 : 0;
		quad(d, x0, from, z0, x1, y1, z1, tint, s, li, flags, look);
		dip = 0;
	}

	private static final int SHADED = 6;

	/** Whether two columns of a wall look the same, so that they can be one. */
	private boolean sameShade(int d, int a, int b, int foot, int top) {
		for (int y = t.under != null ? foot : Math.max(foot, top - 2 * SHADED); y < top; y++) {
			int k = key(d, a, y);
			if (!evenA(k) || k != key(d, b, y)) return false;
		}
		return true;
	}

	private boolean solid(int cell, int y) {
		int g = t.ground[cell];
		if (g != NONE && y < g && t.filled(cell, y)) return t.hollow == null || !inCave(cell, y);
		return treeAt(cell, y);
	}

	private boolean treeAt(int cell, int y) {
		int l = y - bottom;
		return l >= 0 && layers > 0 && l < high[cell] && (columns[cell * words + (l >> 6)] >>> l & 1) != 0;
	}

	private float skyAt(int cell, int y) { return y == t.ground[cell] ? groundLight(cell) : lightAt(cell, y); }

	private final boolean[] full = new boolean[9];
	private final float[] sky = new float[9];

	/** Light of the corners of a face as the game works it out: from the four blocks that meet there. The open block in front of it is given. */
	private int key(int face, int cell, int y) {
		boolean flat = face == UP || face == DOWN;
		int da = face == WEST || face == EAST ? W : 1;
		float own = skyAt(cell, y);
		boolean any = false, same = true;
		for (int b = -1, i = 0; b <= 1; b++) for (int a = -1; a <= 1; a++, i++) {
			int c = cell + a * da + (flat ? b * W : 0), h = flat ? y : y + b;
			// Beyond the border nothing is known.
			boolean known = c >= 0 && c < W * W && Math.abs(c % W - cell % W) <= 1;
			full[i] = i != 4 && known && solid(c, h);
			sky[i] = full[i] || !known || i == 4 ? own : skyAt(c, h);
			any |= full[i];
			same &= sky[i] == own;
		}
		if (!any && same) return corner(3, own) * 0x1010101;
		int k = 0;
		for (int i = 0; i < 4; i++) {
			int a = (i & 1) == 0 ? 3 : 5, b = (i & 2) == 0 ? 1 : 7, c = a + b - 4;
			boolean closed = full[a] && full[b];
			int walls = (full[a] ? 1 : 0) + (full[b] ? 1 : 0) + (closed || full[c] ? 1 : 0);
			k |= corner(3 - walls, (own + sky[a] + sky[b] + (closed ? own : sky[c])) / 4) << i * 8;
		}
		return k;
	}

	private int corner(int open, float light) { return open << 6 | Math.round(light * 4 * layout.skyLight / 240f); }

	/** Whether the light stays the same along the first or the second direction of a face, so that it may grow there. */
	private static boolean evenA(int k) { return ((k ^ k >>> 8) & 0xFF00FF) == 0; }
	private static boolean evenB(int k) { return ((k ^ k >>> 16) & 0xFFFF) == 0; }

	/** Light of one corner of the current face, given by corner(). */
	private int lightOf(int face, int corner, float light) {
		if (!smooth) return corner(3, (corner & 2) != 0 ? light : Math.max(0, light - dip));
		int a = face == WEST || face == EAST ? corner >> 2 & 1 : corner & 1, b = face == UP || face == DOWN ? corner >> 2 & 1 : corner >> 1 & 1;
		return corners >>> (a | b << 1) * 8 & 255;
	}

	/** Bright corners are joined by the diagonal, or the shadow would be a zigzag. */
	private int turn(int face) {
		if (!smooth) return 0;
		int sum = 0, open = 0;
		for (int c = 0; c < 4; c++) {
			int l = lightOf(face, corner(face, c), 0), v = (2 + (l >> 6)) * (l & 63);
			sum += (c & 1) == 0 ? v : -v;
			open += (c & 1) == 0 ? l >> 6 : -(l >> 6);
		}
		// Without a sky there is no light to tell them apart.
		return sum < 0 || sum == 0 && open < 0 ? 1 : 0;
	}

	private void water(int px, int pz) {
		boolean[] done = new boolean[PART * PART];
		Looks.Look wet = Looks.of(Blocks.WATER), ice = Looks.of(Blocks.ICE);
		for (int z = 0; z < PART; z++) for (int x = 0; x < PART; x++) {
			int i = idx(px + x, pz + z);
			if (t.water[i] == NONE || done[z * PART + x]) continue;
			int w = 1, h = 1;
			while (w < run && x + w < PART && !done[z * PART + x + w] && sameWater(i, i + w)) w++;
			grow:
			while (h < run && z + h < PART) {
				for (int k = 0; k < w; k++) if (done[(z + h) * PART + x + k] || !sameWater(i, i + h * W + k)) break grow;
				h++;
			}
			for (int a = 0; a < h; a++) for (int b = 0; b < w; b++) done[(z + a) * PART + x + b] = true;
			int y = t.water[i];
			boolean cold = (t.waterColor[i] & TileData.ICE) != 0;
			// One looks through the ice at the water below it. With packs that would be a mirror under the ice. Both lie at the same height:
			// if the water were deeper, one would see past the edge of the ice onto that of the next quad, which is not drawn behind ice.
			if (!cold || layout.compact) quad(UP, (px + x) * step, y, (pz + z) * step, (px + x + w) * step, y, (pz + z + h) * step, ratio(t.waterColor[i], wet.topColor()), wet.top(), 15, cold ? WATER | CUT : WATER, wet);
			if (cold) quad(UP, (px + x) * step, y, (pz + z) * step, (px + x + w) * step, y, (pz + z + h) * step, 0xFFFFFF, ice.top(), 15, WATER | ICE, ice);
			// Open water lies a bit lower. Without the sides of the ice one would look through between the two.
			if (cold && layout.compact && step <= 2) {
				rim(WEST, px + x, pz + z, h, true, y, ice);
				rim(EAST, px + x + w - 1, pz + z, h, true, y, ice);
				rim(NORTH, px + x, pz + z, w, false, y, ice);
				rim(SOUTH, px + x, pz + z + h - 1, w, false, y, ice);
			}
		}
	}

	/** Sides of n columns of ice in a row, where there is open water next to them. */
	private void rim(int face, int x, int z, int n, boolean alongZ, int y, Looks.Look ice) {
		int next = face == WEST ? -1 : face == EAST ? 1 : face == NORTH ? -W : W, from = -1;
		for (int k = 0; k <= n; k++) {
			boolean open = false;
			if (k < n) {
				int i = idx(alongZ ? x : x + k, alongZ ? z + k : z) + next;
				open = t.water[i] == y && (t.waterColor[i] & TileData.ICE) == 0;
			}
			if (open && from < 0) from = k;
			if (open || from < 0) continue;
			int x0 = alongZ ? face == EAST ? x + 1 : x : x + from, z0 = alongZ ? z + from : face == SOUTH ? z + 1 : z;
			quad(face, x0 * step, y - 1, z0 * step, (alongZ ? x0 : x + k) * step, y, (alongZ ? z + k : z0) * step, 0xFFFFFF, ice.side(), 15, WATER | ICE, ice);
			from = -1;
		}
	}

	private boolean sameWater(int a, int b) { return t.water[a] == t.water[b] && t.waterColor[a] == t.waterColor[b]; }

	/** The tint that turns the average colour of a texture into the wanted one. */
	private static int ratio(int want, int avg) {
		int r = Math.min(255, (want >> 16 & 255) * 255 / Math.max(1, avg >> 16 & 255)), g = Math.min(255, (want >> 8 & 255) * 255 / Math.max(1, avg >> 8 & 255));
		return r << 16 | g << 8 | Math.min(255, (want & 255) * 255 / Math.max(1, avg & 255));
	}

	// ---- output

	/** A side of a box, in blocks relative to the tile. */
	private void quad(int face, int x0, int y0, int z0, int x1, int y1, int z1, int tint, Looks.Sprite s, float light, int flags, Looks.Look look) {
		mesh.minY = Math.min(mesh.minY, y0);
		mesh.maxY = Math.max(mesh.maxY, y1);
		mesh.tops[part] = Math.max(mesh.tops[part], y1);
		if (layout.compact) {
			int k = (flags & FINE) != 0 ? 16 : 1;
			compact(face, x0 * k, y0 * k, z0 * k, x1 * k, y1 * k, z1 * k, tint, s, light, flags);
			return;
		}
		boolean cold = (flags & ICE) != 0, water = (flags & WATER) != 0;
		if (step > 2 || water && !cold) {
			if (water && !cold) {
				full(face, x0, y0 - 1 / 9f, z0, x1, y1 - 1 / 9f, z1, Looks.overWet(Looks.mul(s.average(), tint)) | 0xFF000000, Looks.wetU, Looks.wetV, Looks.wetU, Looks.wetV, light, look);
				return;
			}
			full(face, x0, y0, z0, x1, y1, z1, Looks.overWhite(Looks.mul(s.average(), tint)) | (water ? 0xB4000000 : 0xFF000000), Looks.whiteU, Looks.whiteV, Looks.whiteU, Looks.whiteV, light, look);
			return;
		}
		// One quad per block. Walls deeper than a few blocks are mostly hidden skirts.
		boolean flat = face == UP || face == DOWN, alongZ = face == WEST || face == EAST;
		for (int a = alongZ || flat ? z0 : x0, endA = alongZ || flat ? z1 : x1; a < endA; a += step) {
			if (flat) {
				for (int x = x0; x < x1; x += Math.min(step, x1 - x0)) turned(s, x, face == UP ? y1 - 1 : y0, a).full(face, x, y0, a, Math.min(x + step, x1), y1, Math.min(a + step, z1), tint | 0xFF000000, s.u0(), s.v0(), s.u1(), s.v1(), light, look);
			} else for (int top = y1, n = 0; top > y0; n++) {
				int low = n < 6 ? Math.max(y0, top - step) : y0;
				float v1 = n < 6 ? s.v0() + (s.v1() - s.v0()) * (top - low) / step : s.v1();
				turned(s, alongZ ? face == WEST ? x0 : x1 - 1 : a, top - 1, alongZ ? a : face == NORTH ? z0 : z1 - 1);
				if (alongZ) full(face, x0, low, a, x1, top, Math.min(a + step, z1), tint | 0xFF000000, s.u0(), s.v0(), s.u1(), v1, light, look);
				else full(face, a, low, z0, Math.min(a + step, x1), top, z1, tint | 0xFF000000, s.u0(), s.v0(), s.u1(), v1, light, look);
				top = low;
			}
		}
		way = 0;
	}

	/** Where the tile lies, and how the texture of the next quad lies: which of the four ways, and 4 if they mirror. */
	private int originX, originZ, way;

	/** The first nextInt(4) of the random source that the game asks for a block's model. */
	public static int lies(int x, int y, int z) { return (int) ((net.minecraft.util.Mth.getSeed(x, y, z) ^ 0x5DEECE66DL) * 0x5DEECE66DL + 11 >>> 46 & 3); }

	/** Lays the texture of a single block like the game. */
	private Mesher turned(Looks.Sprite s, int x, int y, int z) {
		way = s.turns() == Looks.STILL ? 0 : lies(originX + x, y, originZ + z) | (s.turns() == Looks.MIRRORED ? 4 : 0);
		return this;
	}

	/** The upper quarter of a grass block's side, a hair in front of the dirt. */
	private void rim(int d, int x0, int z0, int x1, int z1, int y, int tint, Looks.Look look, float light) {
		var s = look.top();
		float o = .004f, v1 = s.v0() + (s.v1() - s.v0()) * .22f;
		boolean alongZ = d == WEST || d == EAST;
		for (int a = alongZ ? z0 : x0; a < (alongZ ? z1 : x1); a += step) {
			if (packed || pulled) o = hair((alongZ ? x0 : z0) + (d == EAST || d == SOUTH ? 1 : 0));
			if (pulled) {
				// The shader makes it lower and moves it.
				special = Math.round(o * 1024);
				full(d, alongZ ? x0 : a, y - 1, alongZ ? a : z0, alongZ ? x0 : a + step, y, alongZ ? a + step : z0, tint | 0xFF000000, s.u0(), s.v0(), s.u1(), v1, light, look);
				special = 0;
				continue;
			}
			float ax = (alongZ ? x0 : a) + DX[d] * o, az = (alongZ ? a : z0) + DZ[d] * o;
			full(d, ax, y - .22f, az, ax + step, y, az + step, tint | 0xFF000000, s.u0(), s.v0(), s.u1(), v1, light, look);
		}
	}

	private void begin(int face) {
		if (buf.remaining() < Math.max(PULL, 4 * stride)) {
			int at = buf.position();
			buf = MemoryUtil.memRealloc(buf, buf.capacity() * 2);
			buf.position(at);
		}
		bucket.add((short) ((group >= 0 ? group : face) * PARTS2 + part));
	}

	private void compact(int face, int x0, int y0, int z0, int x1, int y1, int z1, int tint, Looks.Sprite s, float light, int flags) {
		int unit = step > BLOCK_UNITS ? step : 1, base = (flags & FINE) != 0 ? mesh.base * 16 : mesh.base, info = face | s.log2() << 3 | flags | glow << 10;
		// The shader lays them like the game. TURNS alone: the top in quarters; with CUT: mirrored.
		if (s.turns() != Looks.STILL && face != DOWN && (flags & WATER) == 0) info = info & ~CUT | TURNS | (s.turns() == Looks.MIRRORED ? CUT : 0);
		boolean open = (info & (CUT | TURNS | WATER)) == CUT, own = open && group < 0 && !wet;
		// What is translucent is always drawn with holes, and so are plants.
		mesh.cut |= open && !own && !wet && group >= STEMS && group < OPEN;
		begin(own ? OPEN : face);
		int rgb = (tint >> 16 & 255) | tint & 0xFF00 | (tint & 255) << 16, turn = turn(face);
		int lights = 0;
		for (int c = 0; c < 4; c++) lights |= lightOf(face, corner(face, c), light) << c * 8;
		x0 /= unit;
		x1 /= unit;
		z0 /= unit;
		z1 /= unit;
		boolean alongZ = face == WEST || face == EAST, flat = face == UP || face == DOWN;
		record(face == EAST ? x1 : x0, (face == UP ? y1 : y0) - base, face == SOUTH ? z1 : z0, info, alongZ ? z1 - z0 : x1 - x0, flat ? z1 - z0 : y1 - y0, rgb | turn << 24, s, lights);
	}

	private void record(int x, int y, int z, int info, int right, int up, int rgb, Looks.Sprite s, int lights) {
		buf.putInt(x & 0xFFFF | y << 16).putInt(z & 0xFFFF | info << 16).putInt(right & 0xFFFF | up << 16).putInt(rgb).putInt(Math.round(s.u0() * 65535) | Math.round(s.v0() * 65535) << 16).putInt(lights);
	}

	/** Which corner of the box a vertex is: bit 0 far x, bit 1 far y, bit 2 far z. Counter-clockwise seen from outside, starting top left. */
	private static int corner(int face, int c) {
		boolean right = c >= 2, up = c == 0 || c == 3;
		return switch (face) {
			case WEST -> (up ? 2 : 0) | (right ? 4 : 0);
			case EAST -> 1 | (up ? 2 : 0) | (right ? 0 : 4);
			case NORTH -> (up ? 2 : 0) | (right ? 0 : 1);
			case SOUTH -> 4 | (up ? 2 : 0) | (right ? 1 : 0);
			case UP -> 2 | (right ? 1 : 0) | (up ? 0 : 4);
			default -> (right ? 1 : 0) | (up ? 4 : 0);
		};
	}

	/** For rim: how far it is moved, in 1024ths of a block. */
	private int special;

	/** Writes a face in the format PULLED. */
	private void whole(int x, int y, int z, int info, int right, int up, int abgr, int from, int to, int lights, int material, int special) {
		buf.putInt(x & 0xFFFF | y << 16).putInt(z & 0xFFFF | (info | glow << 11) << 16).putInt(right & 0xFFFF | up << 16).putInt(abgr).putInt(from).putInt(to).putInt(lights).putInt(material & 0xFFFF | special << 16);
	}

	/** Fifths of a colour. */
	private static int dim(int abgr, int part) { return abgr & 0xFF000000 | (abgr >> 16 & 255) * part / 5 << 16 | (abgr >> 8 & 255) * part / 5 << 8 | (abgr & 255) * part / 5; }

	private void full(int face, float x0, float y0, float z0, float x1, float y1, float z1, int argb, float u0, float v0, float u1, float v1, float li, Looks.Look look) {
		begin(face);
		if (layout.shade) {
			float s = SHADE[face];
			argb = argb & 0xFF000000 | (int) ((argb >> 16 & 255) * s) << 16 | (int) ((argb >> 8 & 255) * s) << 8 | (int) ((argb & 255) * s);
		}
		int abgr = argb & 0xFF00FF00 | (argb & 255) << 16 | argb >> 16 & 255, turn = turn(face);
		int mat = ent >= 0 || pulled ? layout.materialId.applyAsInt(look.state()) : 0;
		if (pulled) {
			// Water lies a ninth of a block below the edge, which the shader knows.
			boolean wet = y1 != Math.round(y1 * 16) / 16f, alongZ = face == WEST || face == EAST, flat = face == UP || face == DOWN;
			if (wet) {
				y0 += 1 / 9f;
				y1 += 1 / 9f;
			}
			int k = step <= 16 ? 16 : 1, unit = step > BLOCK_UNITS ? step : 1, lights = 0;
			for (int c = 0; c < 4; c++) lights |= lightOf(face, corner(face, c), li) << c * 8;
			int ax = Math.round(x0 * k) / unit, bx = Math.round(x1 * k) / unit, az = Math.round(z0 * k) / unit, bz = Math.round(z1 * k) / unit, ay = Math.round((y0 - mesh.base) * k), by = Math.round((y1 - mesh.base) * k);
			whole(face == EAST ? bx : ax, face == UP ? by : ay, face == SOUTH ? bz : az, face | way << 3 | turn << 6 | (k > 1 ? 1 << 7 : 0) | (wet ? 1 << 8 : 0), alongZ ? bz - az : bx - ax, flat ? bz - az : by - ay, abgr, unorm(u0, v0), unorm(u1, v1), lights, mat, special);
			return;
		}
		for (int q = 0; q < 4; q++) {
			int c = q + turn & 3, corner = corner(face, c), p = buf.position(), lit = lightOf(face, corner, li);
			boolean right = c >= 2, low = c == 1 || c == 2;
			if ((way & 2) != 0 && (way < 4 || face == UP)) {
				right = !right;
				low = !low;
			}
			if ((way & 1) != 0) {
				boolean was = right;
				right = way < 4 ? low : !right;
				if (way < 4) low = !was;
			}
			if (packed) {
				half(p, (corner & 1) != 0 ? x1 : x0, ((corner & 2) != 0 ? y1 : y0) - mesh.base, (corner & 4) != 0 ? z1 : z0);
				buf.putInt(p + uv, unorm(right ? u1 : u0, low ? v1 : v0)).putInt(p + mid, unorm((u0 + u1) / 2, (v0 + v1) / 2));
			} else buf.putFloat(p + pos, (corner & 1) != 0 ? x1 : x0).putFloat(p + pos + 4, (corner & 2) != 0 ? y1 : y0).putFloat(p + pos + 8, (corner & 4) != 0 ? z1 : z0);
			buf.putInt(p + col, lit >> 6 == 3 ? abgr : dim(abgr, 2 + (lit >> 6)));
			if (!packed) buf.putFloat(p + uv, right ? u1 : u0).putFloat(p + uv + 4, low ? v1 : v0);
			if (light >= 0) buf.putShort(p + light, (short) (glow * 16)).putShort(p + light + 2, (short) ((lit & 63) * 4));
			if (nor >= 0) buf.putInt(p + nor, switch (face) { case WEST -> 0x81; case EAST -> 0x7F; case DOWN -> 0x8100; case UP -> 0x7F00; case NORTH -> 0x810000; default -> 0x7F0000; });
			if (ent >= 0) buf.putShort(p + ent, (short) mat).putShort(p + ent + 2, (short) -1);
			if (!packed && mid >= 0) buf.putFloat(p + mid, (u0 + u1) / 2).putFloat(p + mid + 4, (v0 + v1) / 2);
			if (tan >= 0) buf.putInt(p + tan, (face == WEST || face == EAST ? 0x7F0000 : 0x7F) | 0x7F000000);
			if (midBlock >= 0) buf.putInt(p + midBlock, 0);
			buf.position(p + stride);
		}
	}
}
