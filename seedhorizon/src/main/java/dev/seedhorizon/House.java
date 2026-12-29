package dev.seedhorizon;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Arrays;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The part of a structure in one chunk, seen like a real chunk: with its neighbours, the ground around and the light that falls on it. */
final class House extends Capture {
	/** Blocks of structures in a chunk. Air is where they dug something away, null where they left things alone. */

	static final class Blocks {
		final int low, high;
		private final BlockState[] states;

		private Blocks(int low, int high) {
			this.low = low;
			this.high = high;
			states = new BlockState[(high - low + 1) * 256];
		}

		interface World { BlockState at(int x, int y, int z); }

		static Blocks of(LongOpenHashSet placed, int bx, int bz, World world) {
			int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
			for (long p : placed) {
				int y = BlockPos.getY(p);
				low = Math.min(low, y);
				high = Math.max(high, y);
			}
			if (low > high) return null;
			var b = new Blocks(low, high);
			for (long p : placed) {
				int x = BlockPos.getX(p) - bx, y = BlockPos.getY(p), z = BlockPos.getZ(p) - bz;
				if ((x | z) >>> 4 == 0) b.states[(y - low) * 256 + z * 16 + x] = world.at(x + bx, y, z + bz);
			}
			return b;
		}

		BlockState at(int x, int y, int z) { return y < low || y > high ? null : states[(y - low) * 256 + z * 16 + x]; }
	}

	/** Light comes in from this far beyond the chunk. */
	private static final int EDGE = 8, SIZE = 16 + 2 * EDGE;
	private static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), WATER = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(),
		STONE = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();

	/** Kept by each thread, see Capture. */
	private static final class Scratch {
		BlockState[] near = {};
		byte[] sky = {}, lamp = {};
		final it.unimi.dsi.fastutil.ints.IntArrayList queue = new it.unimi.dsi.fastutil.ints.IntArrayList();
	}
	private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

	private final Scratch scratch;
	private final int cells;
	private final Flora flora;
	private final Blocks[] around;
	private final int from, layers;
	/** Everything within reach by height, z and x, from the height from on; and the light there as in Capture.light. */
	private final BlockState[] near;
	private final byte[] lit;
	/** Of the ground without structures, and the water on it, NONE for none. */
	private final short[] ground = new short[SIZE * SIZE], pool = new short[SIZE * SIZE];

	House(Flora flora, int cx, int cz, Blocks[] around, int sea, boolean hasWater, int minY, int height) {
		this(flora, cx, cz, around, sea, hasWater, minY, range(flora, cx, cz, around, hasWater ? sea : minY, minY, height));
	}

	private static int[] range(Flora flora, int cx, int cz, Blocks[] around, int sea, int minY, int height) {
		int low = around[4].low, high = around[4].high;
		for (int i = 0; i < 256; i++) {
			int x = cx * 16 + (i & 15), z = cz * 16 + (i >> 4), g = ground(flora, x, z, minY);
			// Every fourth place, but up to the edge.
			low = Math.min(low, Math.min(g - 1, ground(flora, cx * 16 - EDGE + (i & 15) * 2, cz * 16 - EDGE + (i >> 4) * 2, minY) - 3));
			high = Math.max(high, Math.max(g, flora.area(x >> 6, z >> 6).water((z & 63) * 64 + (x & 63), sea)));
		}
		int a = Math.max(minY, low - 2) >> 4, b = Math.min(minY + height - 1, high + 2) >> 4;
		return new int[]{a, b - a + 1};
	}

	/** What lies in the dark below a chunk: the faces, and which blocks are open or bound an open one, by column, as in Caves.open. */
	record Cellar(int[] faces, int[][] open) {}

	/** Rooms in the dark. Around the blocks there is rock, except where caves are. */
	private House(Flora flora, int cx, int cz, Blocks[] around, int minY, int from, int sections, Flora.Air caves) {
		super(cx, cz, from, sections, minY, minY);
		dark = true;
		this.flora = flora;
		this.around = around;
		this.from = from << 4;
		layers = sections << 4;
		cells = layers * SIZE * SIZE;
		scratch = scratch(cells);
		near = scratch.near;
		lit = scratch.sky;
		for (int z = 0; z < SIZE; z++) for (int x = 0; x < SIZE; x++) {
			var h = around[(z - EDGE >> 4) * 3 + 4 + (x - EDGE >> 4)];
			for (int l = 0; l < layers; l++) {
				int y = this.from + l;
				BlockState s = h == null ? null : h.at(x - EDGE & 15, y, z - EDGE & 15);
				near[(l * SIZE + z) * SIZE + x] = s != null ? s : caves.at(bx + x - EDGE, y, bz + z - EDGE) ? AIR : STONE;
			}
		}
		lamps();
		for (int i = 0; i < cells; i++) lit[i] = scratch.lamp[i];
	}

	static Cellar cellar(Flora flora, int cx, int cz, Blocks[] around, int minY, Flora.Air caves) {
		var mine = around[4];
		int a = Math.max(minY, mine.low - 2) >> 4, b = mine.high + 2 >> 4;
		var h = new House(flora, cx, cz, around, minY, a, b - a + 1, caves);
		var open = new int[256][];
		var column = new it.unimi.dsi.fastutil.ints.IntArrayList();
		for (int i = 0; i < 256; i++) {
			int x = i & 15, z = i >> 4;
			column.clear();
			for (int y = mine.low; y <= mine.high; y++) {
				BlockState s = mine.at(x, y, z);
				if (s != null && (!s.isSolidRender() || h.beside(x, y, z))) column.add(y + 2048 << 20);
			}
			if (!column.isEmpty()) open[i] = column.toIntArray();
		}
		return new Cellar(h.rooms(mine), open);
	}

	/** Whether there is something open next to a block. */
	private boolean beside(int x, int y, int z) {
		return clear(x - 1, y, z) || clear(x + 1, y, z) || clear(x, y, z - 1) || clear(x, y, z + 1) || clear(x, y - 1, z) || clear(x, y + 1, z);
	}

	private boolean clear(int x, int y, int z) {
		var s = at(x, y, z);
		return !s.isSolidRender();
	}

	private static Scratch scratch(int cells) {
		var scratch = SCRATCH.get();
		if (scratch.near.length < cells) {
			scratch.near = new BlockState[cells];
			scratch.sky = new byte[cells];
			scratch.lamp = new byte[cells];
		} else {
			java.util.Arrays.fill(scratch.sky, 0, cells, (byte) 0);
			java.util.Arrays.fill(scratch.lamp, 0, cells, (byte) 0);
		}
		return scratch;
	}

	private static int ground(Flora flora, int x, int z, int minY) {
		int g = flora.area(x >> 6, z >> 6).ground()[(z & 63) * 64 + (x & 63)];
		return g == TileData.NONE ? minY : g;
	}

	private House(Flora flora, int cx, int cz, Blocks[] around, int sea, boolean hasWater, int minY, int[] range) {
		super(cx, cz, range[0], range[1], sea, minY);
		this.flora = flora;
		this.around = around;
		from = range[0] << 4;
		layers = range[1] << 4;
		cells = layers * SIZE * SIZE;
		scratch = scratch(cells);
		near = scratch.near;
		lit = scratch.sky;
		for (int z = 0; z < SIZE; z++) for (int x = 0; x < SIZE; x++) {
			int c = z * SIZE + x, wx = bx + x - EDGE, wz = bz + z - EDGE, g = ground(flora, wx, wz, minY);
			var area = flora.area(wx >> 6, wz >> 6);
			int i = (wz & 63) * 64 + (wx & 63), w = hasWater ? area.water(i, sea) : g;
			ground[c] = (short) g;
			pool[c] = w > g ? (short) w : TileData.NONE;
			var h = around[(z - EDGE >> 4) * 3 + 4 + (x - EDGE >> 4)];
			boolean inside = x >= EDGE && z >= EDGE && x < SIZE - EDGE && z < SIZE - EDGE;
			var style = area.styles()[(wz & 63) / 4 * 16 + (wx & 63) / 4];
			BlockState top = !inside ? STONE : flora.cover(area, wx, wz, null, flora.biomes), below = style.top().defaultBlockState();
			if (top == null) top = below;
			if (below.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || below.is(net.minecraft.world.level.block.Blocks.PODZOL) || below.is(net.minecraft.world.level.block.Blocks.MYCELIUM)) below = net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState();
			int high = Math.max(g, w);
			for (int l = 0; l < layers; l++) {
				int y = from + l;
				BlockState s = h == null ? null : h.at(wx & 15, y, wz & 15);
				if (s == null) s = y >= g ? y < w ? WATER : AIR : y == g - 1 ? top : y >= g - 4 ? below : STONE;
				// Fields have become wet by the time somebody sees them.
				else if (s.is(net.minecraft.world.level.block.Blocks.FARMLAND)) s = s.setValue(net.minecraft.world.level.block.FarmlandBlock.MOISTURE, 7);
				near[l * SIZE * SIZE + c] = s;
				if (y < g || !s.isAir()) high = Math.max(high, y + 1);
			}
			if (inside) heights[(z - EDGE) * 16 + x - EDGE] = (short) Math.min(high, from + layers - 1);
		}
		light();
	}

	/** Daylight and lamps, spread like in the game. */
	private void light() {
		int plane = SIZE * SIZE;
		var queue = scratch.queue;
		queue.clear();
		byte[] sky = scratch.sky, lamp = scratch.lamp;
		for (int c = 0; c < plane; c++) for (int l = layers - 1, v = 15; l >= 0; l--) {
			int i = l * plane + c;
			BlockState s = near[i];
			if (v == 0 || s.isSolidRender()) break;
			if (!s.getFluidState().isEmpty()) v--;
			else if (v == 15) v = 15 - Math.min(15, s.propagatesSkylightDown() ? 0 : s.getLightDampening());
			else v = Math.max(0, v - Math.max(1, s.getLightDampening()));
			sky[i] = (byte) v;
			if (v > 0) queue.add(i);
		}
		spread(sky, queue, plane);
		lamps();
		for (int i = 0; i < cells; i++) lit[i] = (byte) (sky[i] << 4 | lamp[i]);
	}

	private void lamps() {
		var queue = scratch.queue;
		byte[] lamp = scratch.lamp;
		queue.clear();
		for (int i = 0; i < cells; i++) {
			int e = near[i].getLightEmission();
			if (e == 0) continue;
			lamp[i] = (byte) e;
			queue.add(i);
		}
		spread(lamp, queue, SIZE * SIZE);
	}

	private void spread(byte[] light, it.unimi.dsi.fastutil.ints.IntArrayList queue, int plane) {
		for (int q = 0; q < queue.size(); q++) {
			int i = queue.getInt(q), v = light[i], c = i % plane, x = c % SIZE, z = c / SIZE;
			if (v <= 1) continue;
			for (int d = 0; d < 6; d++) {
				int j = switch (d) {
					case 0 -> x > 0 ? i - 1 : -1;
					case 1 -> x < SIZE - 1 ? i + 1 : -1;
					case 2 -> z > 0 ? i - SIZE : -1;
					case 3 -> z < SIZE - 1 ? i + SIZE : -1;
					case 4 -> i - plane;
					default -> i + plane;
				};
				if (j < 0 || j >= cells || light[j] >= v - 1 || near[j].isSolidRender()) continue;
				int to = v - Math.max(1, near[j].getLightDampening());
				if (to <= light[j]) continue;
				light[j] = (byte) to;
				queue.add(j);
			}
		}
	}

	private int index(int x, int y, int z) {
		x += EDGE;
		z += EDGE;
		return (x | z) < 0 || x >= SIZE || z >= SIZE || y < from || y >= from + layers ? -1 : ((y - from) * SIZE + z) * SIZE + x;
	}

	@Override BlockState at(int x, int y, int z) {
		int i = index(x, y, z);
		return i >= 0 ? near[i] : y < from || dark ? STONE : AIR;
	}

	@Override int light(int x, int y, int z) {
		int i = index(x, y, z);
		return i >= 0 ? lit[i] & 255 : y < from || dark ? 0 : 0xF0;
	}

	@Override public int getBlockTint(BlockPos p, ColorResolver r) {
		var s = flora.styleAt(p.getX(), p.getZ());
		return 0xFF000000 | (r == BiomeColors.GRASS_COLOR_RESOLVER ? s.grass() : r == BiomeColors.WATER_COLOR_RESOLVER ? s.water() : s.foliage());
	}

	/** Only columns whose ground is another one now keep a height; for the rest the ground stays as it is. */
	Explored.Chunk look() {
		var out = work();
		for (int i = 0; i < 256; i++) {
			int x = i & 15, z = i >> 4, c = (z + EDGE) * SIZE + x + EDGE, g = out.ground[i];
			boolean same = g == ground[c] && around[4].at(x, g - 1, z) == null;
			// Below a floor nobody sees the ground, and a hole in it would only show where its wall is missing.
			if (same || g == TileData.NONE) out.ground[i] = TileData.NONE;
			if (out.water[i] == pool[c]) out.waterColor[i] = -1;
		}
		return out;
	}
}
