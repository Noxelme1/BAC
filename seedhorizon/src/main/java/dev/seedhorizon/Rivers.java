package dev.seedhorizon;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.locks.LockSupport;

/**
 * Streams that a mod cuts into finished land. The mod itself is asked where they are, the same way the game does it when a
 * chunk is made. Finding their courses can take it many seconds, so that happens on one thread with nothing better to do,
 * from the player outwards. What comes out is kept like chunks the player has seen, and laid over the land in the same way.
 */
final class Rivers implements AutoCloseable {
	/** Not tried enough yet, so only for tests. The switch in both menus belongs to it. */
	static final boolean READY = Boolean.getBoolean("seedhorizon.rivers");
	/** So far away streams are shown, in areas of 64 blocks. */
	private static final int REACH = Integer.getInteger("seedhorizon.streams", 2048) / 64;
	private static final int MAGIC = 0x53485731;
	/** Only one at a time, also when one world is left and another one entered. */
	private static final Object TURN = new Object();

	private final SeedTerrain terrain;
	private final Explored chunks;
	private final Path file;
	private final long stamp;
	/** Areas that were looked at. */
	private final LongOpenHashSet done = new LongOpenHashSet();
	private final Queue<Long> changed = new ConcurrentLinkedQueue<>();
	private volatile double x, z;
	private volatile boolean calm, closed;
	private volatile int found, areas;
	private volatile boolean complete;

	Rivers(SeedTerrain terrain, Path dir, long stamp) {
		this.terrain = terrain;
		this.stamp = stamp;
		file = dir.resolve("done.bin");
		load(dir);
		chunks = new Explored(dir);
		var t = new Thread(this::run, "SeedHorizon streams");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		t.start();
	}

	/** Render thread. calm: nothing else is left to do. */
	void at(double x, double z, boolean calm) {
		this.x = x;
		this.z = z;
		this.calm = calm;
	}

	/** Render thread: a chunk that looks different now, or null. */
	Long next() { return changed.poll(); }

	/** Worker thread. Lays the streams over a piece of land. */
	void apply(TileData t, int x0, int z0, int step) {
		if (Config.INSTANCE.streams) chunks.apply(t, x0, z0, step);
	}

	String state() { return found + " chunks with streams, " + areas + " areas looked at" + (complete ? ", complete" : ""); }

	private void run() {
		synchronized (TURN) {
			int failed = 0;
			long saved = System.nanoTime();
			while (!closed) {
				Long k = calm && Config.INSTANCE.streams ? nearest() : null;
				if (k == null) LockSupport.parkNanos(200_000_000);
				else {
					int ax = (int) (k >> 32), az = (int) (long) k;
					try {
						var here = terrain.streams(ax, az);
						if (closed) return;
						for (int i = 0; i < 16; i++) if (here[i] != null) {
							int cx = ax * 4 + i % 4, cz = az * 4 + i / 4;
							chunks.put(cx, cz, here[i]);
							changed.add((long) cx << 32 | cz & 0xFFFFFFFFL);
							found++;
						}
						failed = 0;
					} catch (Throwable e) {
						if (closed) return;
						// Others may want more of a world than there is. Then the land stays as it is without them.
						if (failed++ == 0) SeedHorizon.LOG.warn("Cannot ask for the streams of an area: {}", e.toString());
						if (failed == 8) {
							SeedHorizon.LOG.warn("Streams are not shown in the distance");
							return;
						}
					}
					synchronized (done) { done.add((long) k); }
					areas++;
				}
				if (System.nanoTime() - saved > 30_000_000_000L) {
					save();
					saved = System.nanoTime();
				}
			}
		}
	}

	private int ring, ringX, ringZ;

	/** The next area to look at, from near to far. */
	private Long nearest() {
		int ax = (int) Math.floor(x / 64), az = (int) Math.floor(z / 64);
		if (ax != ringX || az != ringZ) {
			ringX = ax;
			ringZ = az;
			ring = 0;
		}
		synchronized (done) {
			for (; ring <= REACH; ring++) for (int d = -ring; d <= ring; d++) for (int side = 0; side < 4; side++) {
				long k = Shared.key(ax + (side == 0 ? d : side == 1 ? -d : side == 2 ? ring : -ring), az + (side == 0 ? -ring : side == 1 ? ring : d));
				if (!done.contains(k)) {
					complete = false;
					return k;
				}
			}
		}
		complete = true;
		return null;
	}

	/** What belongs to another state of the game is thrown away. */
	private void load(Path dir) {
		try {
			if (!Files.isDirectory(dir)) return;
			if (Files.exists(file)) try (var in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(file)))) {
				if (in.readInt() == MAGIC && in.readLong() == stamp) {
					for (int n = in.readInt(); n > 0; n--) done.add(in.readLong());
					return;
				}
			}
			done.clear();
			try (var old = Files.newDirectoryStream(dir, "r.*.bin")) {
				for (Path p : old) Files.delete(p);
			}
			Files.deleteIfExists(file);
		} catch (IOException e) {
			done.clear();
			SeedHorizon.LOG.warn("Ignoring saved streams", e);
		}
	}

	private void save() {
		boolean write = Config.INSTANCE.saveExplored;
		// The land first: whoever is on the list is not looked at again.
		chunks.save(write);
		if (!write || areas == 0) return;
		long[] all;
		synchronized (done) { all = done.toLongArray(); }
		try {
			Files.createDirectories(file.getParent());
			Path to = file.resolveSibling("done.tmp");
			try (var out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(to)))) {
				out.writeInt(MAGIC);
				out.writeLong(stamp);
				out.writeInt(all.length);
				for (long k : all) out.writeLong(k);
			}
			Files.move(to, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			SeedHorizon.LOG.warn("Could not save streams", e);
		}
	}

	@Override public void close() {
		if (closed) return;
		closed = true;
		Thread.ofVirtual().start(this::save);
	}
}
