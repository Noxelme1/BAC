package dev.seedhorizon;

import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the folder of a RocksDB database, after the public description of the format: every table file and the log of what is not
 * in one yet. Where a key was written more than once the newest counts. Nothing is locked or written. Only keys of eight bytes or less.
 */
final class Rocks implements Closeable {
	/** Where a value is: the file and block it is in and its place there, or itself if it comes from the log. */
	private record Place(long when, int file, long block, int packed, int from, int size, byte[] value) {}

	private static final int MOST = 64 << 20;

	private final List<RandomAccessFile> files = new ArrayList<>();
	private final Map<String, Map<Long, Place>> families = new HashMap<>();
	private final Map<Integer, String> names = new HashMap<>();

	Rocks(Path dir) throws IOException {
		try {
			var logs = new ArrayList<Path>();
			try (var all = Files.newDirectoryStream(dir)) {
				for (var f : all) {
					String n = f.getFileName().toString();
					if (n.endsWith(".sst")) table(f);
					else if (n.matches("\\d+\\.log") && Files.size(f) > 0) logs.add(f);
				}
			}
			for (var f : logs) log(f);
		} catch (IOException | RuntimeException e) {
			close();
			throw e;
		}
	}

	java.util.Set<Long> keys(String family) { return families.getOrDefault(family, Map.of()).keySet(); }

	private long cached = -1;
	private int cachedFile;
	private byte[] block;

	/** Null if there is none. */
	byte[] get(String family, long key) throws IOException {
		var p = families.getOrDefault(family, Map.of()).get(key);
		if (p == null) return null;
		if (p.value != null) return p.value == GONE ? null : p.value;
		// Neighbours lie in the same one.
		if (cached != p.block || cachedFile != p.file) {
			block = block(files.get(p.file), p.block, p.packed);
			cached = p.block;
			cachedFile = p.file;
		}
		return Arrays.copyOfRange(block, p.from, p.from + p.size);
	}

	private void put(String family, byte[] key, int length, long when, Place p) {
		if (length > 8) return;
		long k = 0;
		for (int i = 0; i < length; i++) k = k << 8 | key[i] & 255;
		// Voxy's smaller pictures of the same land.
		if (length == 8 && k >>> 60 != 0) return;
		families.computeIfAbsent(family, f -> new HashMap<>()).merge(k, p, (a, b) -> b.when >= a.when ? b : a);
	}

	// ---- table files

	private static int number(byte[] b, int[] at) {
		long v = big(b, at);
		if (v < 0 || v > Integer.MAX_VALUE) throw new IndexOutOfBoundsException("impossible number");
		return (int) v;
	}

	private static long big(byte[] b, int[] at) {
		long v = 0;
		for (int shift = 0; shift < 64; shift += 7) {
			byte c = b[at[0]++];
			v |= (long) (c & 127) << shift;
			if (c >= 0) return v;
		}
		throw new IndexOutOfBoundsException("impossible number");
	}

	private static long little(byte[] b, int at, int bytes) {
		long v = 0;
		for (int i = bytes - 1; i >= 0; i--) v = v << 8 | b[at + i] & 255;
		return v;
	}

	private int version;

	private byte[] block(RandomAccessFile f, long at, int size) throws IOException {
		if (size < 0 || size > MOST || at < 0 || at + size + 5 > f.length()) throw new IOException("no such block");
		var b = new byte[size + 1];
		f.seek(at);
		f.readFully(b);
		int how = b[size];
		if (how == 0) return Arrays.copyOf(b, size);
		int[] p = {0};
		number(b, p);
		return switch (how) {
			case 4, 5 -> Unpack.lz4Block(b, p[0], size);
			case 7 -> Unpack.zstd(b, p[0], size);
			default -> throw new IOException("unknown packing " + how);
		};
	}

	private interface Entry { void take(byte[] key, int length, int from, int size) throws IOException; }

	/** Every key of a block with where its value is. short_: the size of the value is not told, as in lists of blocks. */
	private static void entries(byte[] b, boolean short_, Entry to) throws IOException {
		int tail = (int) little(b, b.length - 4, 4), stop = b.length - 4;
		if (tail < 0) stop -= 2 + (int) little(b, stop - 2, 2);
		stop -= (tail & 0xFFFFFFF) * 4;
		if (stop < 0) throw new IOException("broken block");
		var key = new byte[256];
		for (int[] at = {0}; at[0] < stop; ) {
			int same = number(b, at), more = number(b, at), size = short_ ? 0 : number(b, at);
			if (same + more > key.length) key = Arrays.copyOf(key, same + more);
			System.arraycopy(b, at[0], key, same, more);
			at[0] += more;
			to.take(key, same + more, at[0], size);
			if (!short_) at[0] += size;
			else {
				// Where a block is and how large.
				if (same != 0) throw new IOException("unknown list of blocks");
				big(b, at);
				big(b, at);
			}
		}
	}

	private void table(Path path) throws IOException {
		var f = new RandomAccessFile(path.toFile(), "r");
		int number = files.size();
		files.add(f);
		if (f.length() < 53) return;
		var foot = new byte[53];
		f.seek(f.length() - 53);
		f.readFully(foot);
		if (little(foot, 45, 8) != 0x88E241B785F4CFF7L) throw new IOException("unknown table file");
		version = (int) little(foot, 41, 4);
		int[] at = {1};
		long[] list = new long[2], about = new long[2];
		try {
			byte[] meta;
			if (version < 6) {
				long m = big(foot, at);
				int size = number(foot, at);
				list[0] = big(foot, at);
				list[1] = big(foot, at);
				meta = block(f, m, size);
			} else {
				int size = (int) little(foot, 13, 4);
				meta = block(f, f.length() - 53 - 5 - size, size);
			}
			entries(meta, false, (k, n, from, size) -> {
				String name = new String(k, 0, n, StandardCharsets.UTF_8);
				long[] into = name.equals("rocksdb.index") ? list : name.equals("rocksdb.properties") ? about : null;
				if (into == null) return;
				int[] p = {from};
				into[0] = big(meta, p);
				into[1] = big(meta, p);
			});
			var facts = new HashMap<String, byte[]>();
			byte[] props = block(f, about[0], (int) about[1]);
			entries(props, false, (k, n, from, size) -> facts.put(new String(k, 0, n, StandardCharsets.UTF_8), Arrays.copyOfRange(props, from, from + size)));
			String family = new String(facts.getOrDefault("rocksdb.column.family.name", new byte[0]), StandardCharsets.UTF_8);
			var id = facts.get("rocksdb.column.family.id");
			if (id != null) names.put(number(id, new int[]{0}), family);
			var kind = facts.get("rocksdb.block.based.table.index.type");
			if (kind != null && little(kind, 0, Math.min(4, kind.length)) > 1) throw new IOException("unknown list of blocks");
			var delta = facts.get("rocksdb.index.value.is.delta.encoded");
			boolean short_ = delta != null && number(delta, new int[]{0}) != 0;
			byte[] index = block(f, list[0], (int) list[1]);
			entries(index, short_, (k, n, from, size) -> {
				int[] p = {from};
				long block = big(index, p);
				int packed = number(index, p);
				byte[] b = block(f, block, packed);
				entries(b, false, (key, length, start, many) -> {
					if (length < 8) throw new IOException("broken key");
					long tail = little(key, length - 8, 8), when = tail >>> 8;
					int type = (int) tail & 255;
					if (type > 1 && type != 7) return;
					put(family, key, length - 8, when, new Place(when, number, block, packed, start, many, null));
					if (type != 1) deleted(family, key, length - 8, when);
				});
			});
		} catch (IndexOutOfBoundsException e) {
			throw new IOException("broken table file", e);
		}
	}

	private static final byte[] GONE = new byte[0];

	private void deleted(String family, byte[] key, int length, long when) { put(family, key, length, when, new Place(when, 0, 0, 0, 0, 0, GONE)); }

	// ---- the log

	private void log(Path path) throws IOException {
		var b = Files.readAllBytes(path);
		var whole = new java.io.ByteArrayOutputStream();
		try {
			for (int at = 0; at + 7 <= b.length; ) {
				int left = 32768 - (at & 32767);
				if (left < 7) {
					at += left;
					continue;
				}
				int size = (int) little(b, at + 4, 2), type = b[at + 6], head = type >= 5 && type <= 8 ? 11 : 7;
				if (type == 0 && size == 0) {
					at += left;
					continue;
				}
				// The game was stopped in the middle of writing it.
				if (at + head + size > b.length) break;
				int part = type > 4 ? type - 4 : type;
				if (type <= 8) {
					if (part == 1 || part == 2) whole.reset();
					whole.write(b, at + head, size);
					if (part == 1 || part == 4) batch(whole.toByteArray());
				} else if (type == 9 || type == 131) throw new IOException("packed log");
				at += head + size;
			}
		} catch (IndexOutOfBoundsException e) {
			SeedHorizon.LOG.warn("The log of a database ends in something unknown", e);
		}
	}

	private void batch(byte[] b) throws IOException {
		if (b.length < 12) return;
		long when = little(b, 0, 8);
		for (int[] at = {12}; at[0] < b.length; ) {
			int tag = b[at[0]++];
			int family = tag == 4 || tag == 5 || tag == 6 || tag == 8 || tag == 14 ? number(b, at) : 0;
			switch (tag) {
				case 0, 4, 7, 8 -> {
					var key = text(b, at);
					deleted(name(family), key, key.length, when++);
				}
				case 1, 5 -> {
					var key = text(b, at);
					var value = text(b, at);
					put(name(family), key, key.length, when, new Place(when++, 0, 0, 0, 0, 0, value));
				}
				case 2, 6, 14, 15 -> {
					text(b, at);
					text(b, at);
					when++;
				}
				case 3 -> text(b, at);
				case 9, 13 -> {}
				default -> throw new IndexOutOfBoundsException("unknown entry " + tag);
			}
		}
	}

	/** Voxy makes them in this order. */
	private String name(int family) { return names.getOrDefault(family, family == 1 ? "world_sections" : family == 2 ? "id_mappings" : "default"); }

	private static byte[] text(byte[] b, int[] at) {
		int n = number(b, at);
		if (n > b.length - at[0]) throw new IndexOutOfBoundsException("too long");
		at[0] += n;
		return Arrays.copyOfRange(b, at[0] - n, at[0]);
	}

	@Override public void close() throws IOException { for (var f : files) f.close(); }
}
