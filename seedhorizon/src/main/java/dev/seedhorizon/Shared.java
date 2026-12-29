package dev.seedhorizon;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongFunction;

/** Results many threads need. Each is computed once, and unlike computeIfAbsent nobody waits for an unrelated one. */
final class Shared<V> {
	/** What was asked for since the last rest, and what has not been since then. */
	private volatile ConcurrentHashMap<Long, CompletableFuture<V>> map = new ConcurrentHashMap<>(), old = new ConcurrentHashMap<>();
	private final LongFunction<V> compute;

	Shared(LongFunction<V> compute) { this.compute = compute; }

	static long key(int x, int z) { return (long) x << 32 | z & 0xFFFFFFFFL; }

	/** Neighbours differ in few bits, and a hash map would put many of them into the same place. Every number has exactly one mixed one. */
	private static long mix(long k) { return (k ^ k >>> 29) * 0x9E3779B97F4A7C15L; }

	V get(int x, int z) {
		var f = find(mix(key(x, z)));
		if (f == null) f = claim(key(x, z));
		return f.join();
	}

	private CompletableFuture<V> find(long k) {
		var now = map;
		var f = now.get(k);
		if (f == null && (f = old.get(k)) != null) now.put(k, f);
		return f;
	}

	/** What is there already, or null. */
	V peek(int x, int z) {
		var f = find(mix(key(x, z)));
		return f == null || !f.isDone() || f.isCompletedExceptionally() ? null : f.join();
	}

	/** For results that come from elsewhere. */
	void put(int x, int z, V value) { map.put(mix(key(x, z)), CompletableFuture.completedFuture(value)); }

	/** Computes what nobody has started yet in a range of keys (ends included), so that waiting for the rest comes last. */
	void prepare(int x0, int z0, int x1, int z1) {
		for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) if (find(mix(key(x, z))) == null) claim(key(x, z));
	}

	private CompletableFuture<V> claim(long key) {
		var mine = new CompletableFuture<V>();
		var map = this.map;
		var other = map.putIfAbsent(mix(key), mine);
		if (other != null) return other;
		try {
			mine.complete(compute.apply(key));
		} catch (Throwable e) {
			map.remove(mix(key), mine);
			mine.completeExceptionally(e);
		}
		return mine;
	}

	void clear() {
		old.clear();
		map.clear();
	}

	int size() { return map.size() + old.size(); }

	/** Never keeps more than that. What has not been needed for the longest time goes first. */
	void thin(int limit) { if (map.size() > limit / 2) rest(); }

	/** Drops what has not been needed since the last time. */
	synchronized void rest() {
		old = map;
		map = new ConcurrentHashMap<>();
	}
}
