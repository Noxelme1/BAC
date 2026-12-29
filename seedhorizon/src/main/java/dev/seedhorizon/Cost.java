package dev.seedhorizon;

import java.util.concurrent.atomic.LongAdder;

/** Where the time for building tiles goes, summed over all threads. Only read by tests; costs a few clock readings per tile. */
public enum Cost {
	LOAD, SHAPE, CAVES, BIOMES, SURFACE, TREES, HOUSES, EXPLORED, MESH, UPLOAD;

	public final LongAdder nanos = new LongAdder(), times = new LongAdder();

	/** Per level: drafts and complete tiles. */
	public static final LongAdder[] LEVEL_NANOS = adders(), LEVEL_TIMES = adders();

	private static LongAdder[] adders() {
		var a = new LongAdder[64];
		java.util.Arrays.setAll(a, i -> new LongAdder());
		return a;
	}

	static void level(int level, boolean draft, long nanos) {
		int i = level * 2 + (draft ? 0 : 1);
		LEVEL_NANOS[i].add(nanos);
		LEVEL_TIMES[i].increment();
	}

	/** Adds the time since then and returns the time now. */
	long since(long then) {
		long now = System.nanoTime();
		nanos.add(now - then);
		times.increment();
		return now;
	}

	public static void reset() {
		for (var a : LEVEL_NANOS) a.reset();
		for (var a : LEVEL_TIMES) a.reset();
		for (Cost c : values()) {
			c.nanos.reset();
			c.times.reset();
		}
	}
}
