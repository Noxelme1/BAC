package dev.seedhorizon.df;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;

/** The height of FreeTerraForged with what rain washed away, which that mod only works out for whole squares of land. Too slow for what is far away. */
final class Eroded implements DensityFunction.SimpleFunction {
	private static final int KEPT = 96;
	private final DensityFunction plain;
	private final Object generator, heightmap, field;
	private final Method generate, lookup, read, close;
	private final int size;
	private final Map<Long, CompletableFuture<float[]>> squares = new LinkedHashMap<>(16, .75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<Long, CompletableFuture<float[]>> e) { return size() > KEPT; }
	};

	/** Single places, as the layers of far land are all worked out one by one. */
	private final ThreadLocal<Long2DoubleOpenHashMap> places = ThreadLocal.withInitial(Long2DoubleOpenHashMap::new);
	private static final int PLACES = 1 << 15;

	private Eroded(DensityFunction plain, Object field, Object generator) throws ReflectiveOperationException {
		this.plain = plain;
		this.field = field;
		this.generator = generator;
		heightmap = generator.getClass().getMethod("getHeightmap").invoke(generator);
		size = (int) generator.getClass().getMethod("getTileBlockSize").invoke(generator);
		generate = generator.getClass().getMethod("generate", int.class, int.class);
		var tile = plain.getClass().getClassLoader().loadClass(plain.getClass().getPackageName() + ".tile.Tile");
		lookup = tile.getMethod("lookup", int.class, int.class);
		close = tile.getMethod("close");
		read = field.getClass().getSuperclass().getMethod("read", lookup.getReturnType(), heightmap.getClass());
		read.setAccessible(true);
	}

	/** The function itself if it is no height, or if this version of the mod works in another way. */
	static DensityFunction of(DensityFunction f, Supplier<Object> context) {
		if (!f.getClass().getSimpleName().equals("CellSampler")) return f;
		try {
			var field = f.getClass().getMethod("field").invoke(f);
			if (!field.toString().equals("HEIGHT")) return f;
			var c = context.get();
			return c == null ? f : new Eroded(f, field, c.getClass().getField("generator").get(c));
		} catch (ReflectiveOperationException | RuntimeException e) {
			dev.seedhorizon.SeedHorizon.LOG.warn("Land without erosion", e);
			return f;
		}
	}

	@Override public double compute(FunctionContext c) {
		if (!(c instanceof DensityVolume.Point p) || !p.volume.fine) return place(c);
		int x = c.blockX(), z = c.blockZ(), tx = Math.floorDiv(x, size), tz = Math.floorDiv(z, size);
		var last = p.volume.square;
		if (last == null || p.volume.squareX != tx || p.volume.squareZ != tz) {
			p.volume.square = last = square(tx, tz);
			p.volume.squareX = tx;
			p.volume.squareZ = tz;
		}
		return last[(z - tz * size) * size + x - tx * size];
	}

	private double place(FunctionContext c) {
		var known = places.get();
		long k = (long) c.blockX() << 32 | c.blockZ() & 0xFFFFFFFFL;
		double v = known.getOrDefault(k, Double.NaN);
		if (v == v) return v;
		if (known.size() >= PLACES) known.clear();
		known.put(k, v = plain.compute(c));
		return v;
	}

	private float[] square(int tx, int tz) {
		CompletableFuture<float[]> mine = null, there;
		synchronized (squares) {
			there = squares.get((long) tx << 32 | tz & 0xFFFFFFFFL);
			if (there == null) squares.put((long) tx << 32 | tz & 0xFFFFFFFFL, there = mine = new CompletableFuture<>());
		}
		if (mine != null) try {
			mine.complete(work(tx, tz));
		} catch (Throwable e) {
			mine.completeExceptionally(e);
		}
		return there.join();
	}

	private float[] work(int tx, int tz) throws ReflectiveOperationException {
		var tile = ((CompletableFuture<?>) generate.invoke(generator, tx, tz)).join();
		var out = new float[size * size];
		for (int z = 0; z < size; z++) for (int x = 0; x < size; x++) out[z * size + x] = (float) read.invoke(field, lookup.invoke(tile, x, z), heightmap);
		close.invoke(tile);
		return out;
	}

	@Override public double minValue() { return plain.minValue(); }
	@Override public double maxValue() { return plain.maxValue(); }
	@Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
}
