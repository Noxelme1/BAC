package dev.seedhorizon.df;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;

/** Stands for one of the game's marks at functions whose results are worth keeping, or are only worked out here and there. */
final class Cached implements DensityFunction {
	final int id, wide, high;
	private static final AtomicInteger PLACES = new AtomicInteger();
	/** Where every thread keeps the last column of this one, or -1 if it differs with the height. */
	private final int place;
	final DensityFunctions.Marker.Type kind;
	final DensityFunction f;

	Cached(int id, DensityFunctions.Marker.Type kind, DensityFunction f, int wide, int high) {
		this.id = id;
		this.kind = kind;
		this.f = f;
		this.wide = wide;
		this.high = high;
		place = kind == DensityFunctions.Marker.Type.FlatCache || kind == DensityFunctions.Marker.Type.Cache2D ? PLACES.getAndIncrement() : -1;
	}

	/** What a thread knows already. Whoever looks for the ground asks for one height after the other of the same column. */
	private static final class Columns {
		private static final ThreadLocal<Columns> OF = ThreadLocal.withInitial(Columns::new);
		private long[] at = {};
		private double[] value = {};
	}

	@Override public double compute(FunctionContext c) {
		if (c instanceof DensityVolume.Point p) return p.volume.get(this, p);
		if (place < 0) return f.compute(c);
		var k = Columns.OF.get();
		if (place >= k.at.length) {
			int n = k.at.length;
			k.at = Arrays.copyOf(k.at, PLACES.get() + 16);
			k.value = Arrays.copyOf(k.value, k.at.length);
			Arrays.fill(k.at, n, k.at.length, Long.MIN_VALUE);
		}
		// The game keeps one value for a square of 4 blocks. Functions that ask next to where they are asked themselves depend on that.
		boolean flat = kind == DensityFunctions.Marker.Type.FlatCache;
		int x = flat ? c.blockX() & ~3 : c.blockX(), z = flat ? c.blockZ() & ~3 : c.blockZ();
		long at = (long) x << 32 | z & 0xFFFFFFFFL;
		if (k.at[place] == at) return k.value[place];
		double v = f.compute(flat && (x != c.blockX() || z != c.blockZ() || c.blockY() != 0) ? new SinglePointContext(x, 0, z) : c);
		k.at[place] = at;
		return k.value[place] = v;
	}

	@Override public void fillArray(double[] out, ContextProvider places) { places.fillAllDirectly(out, this); }
	@Override public DensityFunction mapAll(Visitor v) { return v.apply(this); }
	@Override public DensityFunction mapChildren(Visitor v) { return this; }
	@Override public double minValue() { return f.minValue(); }
	@Override public double maxValue() { return f.maxValue(); }
	@Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
}
