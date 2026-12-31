package dev.seedhorizon.df;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;
import net.minecraft.core.Holder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * The land of Terrain Diffusion, which a neural network draws. A square of 256 blocks takes the graphics card about a second or two,
 * so only land close by is asked for like that. The network starts from a coarse map of its own, and that is what the distance shows.
 */
final class Diffused implements DensityFunction.SimpleFunction {
	/** Whether this thread works on land where every block counts. */
	private static final ThreadLocal<Boolean> NEAR = ThreadLocal.withInitial(() -> false);

	/** Returns what it was before. */
	static boolean near(boolean near) {
		boolean was = NEAR.get();
		NEAR.set(near);
		return was;
	}

	/** Places of the coarse map in a piece of it, blocks from one biome to the next in a place, places a piece needs around it. */
	private static final int PIECE = 32, BIOMES = 8, EDGE = 2;
	/** The network's places are that many metres wide, and the coarse map's that many of those. */
	private static final int METRES = 30, COARSE = 256;
	private static final int SQUARES = 256, PIECES = 64;

	/** Heights of a square, and the biomes of its quarters. */
	private record Square(short[] height, short[] biomes) {}
	private record Piece(float[] metres, short[] biomes) {}

	private final DensityFunction plain;
	private final Method provider, fetch, coarse, classify, toHeight, scaleNow;
	private final Field heights, kinds, shape, data;
	private final int size;
	/** The game waits in the same queue, so it should never find more than one of ours in front of it. */
	private final ReentrantLock turn = new ReentrantLock(true);
	private final Map<Long, CompletableFuture<Square>> squares = lru(SQUARES);
	private final Map<Long, CompletableFuture<Piece>> pieces = lru(PIECES);

	private static <V> Map<Long, V> lru(int n) {
		return new LinkedHashMap<>(16, .75f, true) {
			@Override protected boolean removeEldestEntry(Map.Entry<Long, V> e) { return size() > n; }
		};
	}

	static boolean is(Object f) { return f.getClass().getName().equals("com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction"); }

	Diffused(DensityFunction plain) throws ReflectiveOperationException {
		this.plain = plain;
		var loader = plain.getClass().getClassLoader();
		String in = "com.github.xandergos.terraindiffusionmc.";
		var p = loader.loadClass(in + "pipeline.LocalTerrainProvider");
		provider = p.getMethod("getInstance");
		fetch = p.getMethod("fetchHeightmap", int.class, int.class, int.class, int.class);
		coarse = p.getMethod("getPipelineCoarse", int.class, int.class, int.class, int.class);
		heights = fetch.getReturnType().getField("heightmap");
		kinds = fetch.getReturnType().getField("biomeIds");
		data = coarse.getReturnType().getField("data");
		shape = coarse.getReturnType().getField("shape");
		classify = loader.loadClass(in + "pipeline.BiomeClassifier").getMethod("classify", float[].class, float[].class, int.class, int.class, float[].class, int.class, int.class, float.class);
		toHeight = loader.loadClass(in + "world.HeightConverter").getMethod("convertToMinecraftHeight", short.class);
		scaleNow = loader.loadClass(in + "world.WorldScaleManager").getMethod("getCurrentScale");
		size = (int) loader.loadClass(in + "config.TerrainDiffusionConfig").getMethod("tileSize").invoke(null);
	}

	@Override public double compute(FunctionContext c) { return height(c.blockX(), c.blockZ()) - c.blockY(); }

	private int height(int x, int z) {
		if (!NEAR.get()) return afar(x, z);
		return square(x, z).height[Math.floorMod(z, size) * size + Math.floorMod(x, size)];
	}

	/** Like the mod's own, only that it is told apart how close one is. */
	BiomeManager.NoiseBiomeSource biomes(BiomeSource source) {
		Map<Short, Holder<Biome>> known;
		try {
			var f = source.getClass().getDeclaredField("biomeIdMap");
			f.setAccessible(true);
			// Filled in when first asked.
			source.possibleBiomes();
			var fill = source.getClass().getDeclaredMethod("requireBiomeIdMap");
			fill.setAccessible(true);
			fill.invoke(source);
			known = cast(f.get(source));
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
		var plains = known.get((short) 1);
		return (x, y, z) -> known.getOrDefault(NEAR.get() ? square(x << 2, z << 2).biomes[Math.floorMod(z, size >> 2) * (size >> 2) + Math.floorMod(x, size >> 2)] : kindAfar(x << 2, z << 2), plains);
	}

	@SuppressWarnings("unchecked")
	private static <T> T cast(Object o) { return (T) o; }

	private <V> V once(Map<Long, CompletableFuture<V>> all, int a, int b, java.util.concurrent.Callable<V> work) {
		long k = (long) a << 32 | b & 0xFFFFFFFFL;
		CompletableFuture<V> mine = null, there;
		synchronized (all) {
			there = all.get(k);
			if (there == null) all.put(k, there = mine = new CompletableFuture<>());
		}
		if (mine != null) {
			turn.lock();
			try {
				mine.complete(work.call());
			} catch (Throwable e) {
				synchronized (all) { all.remove(k); }
				mine.completeExceptionally(e);
			} finally {
				turn.unlock();
			}
		}
		return there.join();
	}

	private record Last(int a, int b, Object what) {}
	private final ThreadLocal<Last> lastSquare = new ThreadLocal<>(), lastPiece = new ThreadLocal<>();

	private Square square(int x, int z) {
		int a = Math.floorDiv(x, size), b = Math.floorDiv(z, size);
		var l = lastSquare.get();
		if (l != null && l.a == a && l.b == b) return (Square) l.what;
		var s = once(squares, a, b, () -> {
			var d = fetch.invoke(provider.invoke(null), b * size, a * size, b * size + size, a * size + size);
			var h = (short[][]) heights.get(d);
			var k = (short[][]) kinds.get(d);
			int q = size >> 2;
			var out = new Square(new short[size * size], new short[q * q]);
			for (int j = 0; j < size; j++) for (int i = 0; i < size; i++) out.height[j * size + i] = (short) (int) toHeight.invoke(null, h[j][i]);
			for (int j = 0; j < q; j++) for (int i = 0; i < q; i++) out.biomes[j * q + i] = k[j * 4][i * 4];
			return out;
		});
		lastSquare.set(new Last(a, b, s));
		return s;
	}

	private int scale() {
		try {
			return (int) scaleNow.invoke(null);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private Piece piece(int a, int b) {
		var l = lastPiece.get();
		if (l != null && l.a == a && l.b == b) return (Piece) l.what;
		var p = once(pieces, a, b, () -> work(a, b));
		lastPiece.set(new Last(a, b, p));
		return p;
	}

	private static final int ROW = PIECE + 2 * EDGE;

	private Piece work(int a, int b) throws ReflectiveOperationException {
		int i0 = b * PIECE - EDGE, j0 = a * PIECE - EDGE, n = ROW * ROW;
		var t = coarse.invoke(null, i0, j0, i0 + ROW, j0 + ROW);
		var v = (float[]) data.get(t);
		if (((int[]) shape.get(t))[0] != 7) throw new IllegalStateException("another coarse map");
		var field = new float[5][n];
		int[] channels = {0, 2, 3, 4, 5};
		for (int c = 0; c < 5; c++) for (int i = 0; i < n; i++) {
			float w = v[6 * n + i], x = w > 1e-8f ? v[channels[c] * n + i] / w : 0;
			field[c][i] = c == 0 ? Math.signum(x) * x * x : x;
		}
		// The mod's own way to choose biomes, on this map.
		int m = PIECE * BIOMES, wide = m + 2;
		float[] tall = new float[m * m], around = new float[wide * wide], climate = new float[4 * m * m];
		for (int z = 0; z < wide; z++) for (int x = 0; x < wide; x++) {
			float px = (x - .5f) / BIOMES + EDGE - .5f, pz = (z - .5f) / BIOMES + EDGE - .5f;
			float h = between(field[0], px, pz);
			around[z * wide + x] = h;
			if (x == 0 || z == 0 || x > m || z > m) continue;
			int i = (z - 1) * m + x - 1;
			tall[i] = h;
			for (int c = 0; c < 4; c++) climate[c * m * m + i] = between(field[c + 1], px, pz);
		}
		return new Piece(field[0], (short[]) classify.invoke(null, tall, climate, b * m, a * m, around, m, m, (float) METRES * COARSE / BIOMES));
	}

	/** Round, not in facets. */
	private static float between(float[] f, float x, float z) {
		int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
		float fx = x - ix, fz = z - iz, sum = 0;
		for (int j = -1; j <= 2; j++) {
			float row = 0;
			int at = Math.clamp(iz + j, 0, ROW - 1) * ROW;
			for (int i = -1; i <= 2; i++) row += f[at + Math.clamp(ix + i, 0, ROW - 1)] * weight(i, fx);
			sum += row * weight(j, fz);
		}
		return sum;
	}

	private static float weight(int i, float t) {
		return switch (i) {
			case -1 -> ((-t + 2) * t - 1) * t / 2;
			case 0 -> ((3 * t - 5) * t * t + 2) / 2;
			case 1 -> ((-3 * t + 4) * t + 1) * t / 2;
			default -> (t - 1) * t * t / 2;
		};
	}

	private int afar(int x, int z) {
		int wide = COARSE * scale(), piece = PIECE * wide, a = Math.floorDiv(x, piece), b = Math.floorDiv(z, piece);
		float h = between(piece(a, b).metres, Math.floorMod(x, piece) / (float) wide + EDGE - .5f, Math.floorMod(z, piece) / (float) wide + EDGE - .5f);
		try {
			return (int) toHeight.invoke(null, (short) Math.clamp(h, -32000, 32000));
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private short kindAfar(int x, int z) {
		int wide = COARSE * scale(), piece = PIECE * wide, cell = wide / BIOMES;
		return piece(Math.floorDiv(x, piece), Math.floorDiv(z, piece)).biomes[Math.floorMod(z, piece) / cell * PIECE * BIOMES + Math.floorMod(x, piece) / cell];
	}

	@Override public double minValue() { return plain.minValue(); }
	@Override public double maxValue() { return plain.maxValue(); }
	@Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
}
