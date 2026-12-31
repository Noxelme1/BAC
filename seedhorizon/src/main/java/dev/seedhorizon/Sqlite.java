package dev.seedhorizon;

import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads tables of an SQLite file from beginning to end, after the public description of the format. It is never written to. */
final class Sqlite implements Closeable {
	/** One row. Numbers are Long, texts String, everything else byte[] or null. */
	interface Row { boolean take(Object[] values) throws IOException; }

	/** More than one value of distant land ever has. */
	private static final int MOST = 64 << 20;

	private final RandomAccessFile file, log;
	private final int page, usable;
	/** Pages that were changed but are still in the log beside the file, and where. */
	private final Map<Integer, Long> changed = new HashMap<>();
	private final Map<String, Table> tables = new HashMap<>();

	private record Table(int root, List<String> columns) {}

	Sqlite(Path path) throws IOException {
		file = new RandomAccessFile(path.toFile(), "r");
		RandomAccessFile log = null;
		try {
			byte[] head = new byte[100];
			file.readFully(head);
			if (!new String(head, 0, 15, StandardCharsets.US_ASCII).equals("SQLite format 3")) throw new IOException("not an SQLite file");
			int p = (head[16] & 255) << 8 | head[17] & 255;
			page = p == 1 ? 65536 : p;
			if (page < 512 || Integer.bitCount(page) != 1) throw new IOException("impossible page size");
			usable = page - (head[20] & 255);
			var beside = path.resolveSibling(path.getFileName() + "-wal");
			if (Files.exists(beside) && Files.size(beside) > 32) log = log(beside);
			this.log = log;
			walk(1, 0, 5, v -> {
				if ("table".equals(v[0]) && v[3] instanceof Long root && v[4] instanceof String made) tables.put(String.valueOf(v[1]).toLowerCase(Locale.ROOT), new Table(root.intValue(), columns(made)));
				return true;
			});
		} catch (IOException | RuntimeException e) {
			file.close();
			if (log != null) log.close();
			throw e;
		}
	}

	private RandomAccessFile log(Path path) throws IOException {
		var f = new RandomAccessFile(path.toFile(), "r");
		var head = new byte[32];
		f.readFully(head);
		var h = ByteBuffer.wrap(head);
		if ((h.getInt(0) & ~1) != 0x377F0682 || h.getInt(8) != page) return f;
		var waiting = new HashMap<Integer, Long>();
		var one = new byte[24];
		for (long at = 32; at + 24 + page <= f.length(); at += 24 + page) {
			f.seek(at);
			f.readFully(one);
			var b = ByteBuffer.wrap(one);
			// What is left from an earlier round.
			if (b.getInt(8) != h.getInt(16) || b.getInt(12) != h.getInt(20)) break;
			waiting.put(b.getInt(0), at + 24);
			if (b.getInt(4) != 0) {
				changed.putAll(waiting);
				waiting.clear();
			}
		}
		return f;
	}

	/** The names out of CREATE TABLE. */
	private static List<String> columns(String made) {
		var out = new ArrayList<String>();
		made = made.replaceAll("--[^\n]*", " ").replaceAll("(?s)/\\*.*?\\*/", " ");
		int from = made.indexOf('('), to = made.lastIndexOf(')'), deep = 0, start = from + 1;
		for (int i = from + 1; from >= 0 && i <= to; i++) {
			char c = made.charAt(i);
			if (c == '(') deep++;
			else if (c == ')' && i < to) deep--;
			else if (c == ',' && deep == 0 || i == to) {
				String name = made.substring(start, i).trim().split("\\s+")[0].replaceAll("[\"`\\[\\]']", "").toLowerCase(Locale.ROOT);
				if (!name.isEmpty() && !name.startsWith("primary") && !name.startsWith("constraint") && !name.startsWith("unique") && !name.startsWith("foreign") && !name.startsWith("check")) out.add(name);
				start = i + 1;
			}
		}
		return out;
	}

	boolean has(String table) { return tables.containsKey(table.toLowerCase(Locale.ROOT)); }

	/** The values of these columns of every row; null where a file has no such column. */
	void read(String table, List<String> columns, Row to) throws IOException {
		var t = tables.get(table.toLowerCase(Locale.ROOT));
		if (t == null) throw new IOException("no table " + table);
		int[] places = columns.stream().mapToInt(c -> t.columns.indexOf(c.toLowerCase(Locale.ROOT))).toArray();
		walk(t.root, 0, t.columns.size(), v -> {
			var out = new Object[places.length];
			for (int i = 0; i < out.length; i++) out[i] = places[i] < 0 || places[i] >= v.length ? null : v[places[i]];
			return to.take(out);
		});
	}

	private byte[] page(int number) throws IOException {
		var b = new byte[page];
		var in = changed.get(number);
		if (number < 1 || in == null && (long) number * page > file.length()) throw new IOException("no page " + number);
		var f = in == null ? file : log;
		f.seek(in == null ? (number - 1L) * page : in);
		f.readFully(b);
		return b;
	}

	private static int u16(byte[] b, int at) { return (b[at] & 255) << 8 | b[at + 1] & 255; }
	private static int u32(byte[] b, int at) { return u16(b, at) << 16 | u16(b, at + 2); }

	/** Reads a number of up to nine bytes and moves on. */
	private static long number(byte[] b, int[] at) {
		long v = 0;
		for (int i = 0; i < 8; i++) {
			byte c = b[at[0]++];
			v = v << 7 | c & 127;
			if (c >= 0) return v;
		}
		return v << 8 | b[at[0]++] & 255;
	}

	private boolean walk(int number, int deep, int columns, Row to) throws IOException {
		if (deep > 30) throw new IOException("tree too deep");
		try {
			var b = page(number);
			int head = number == 1 ? 100 : 0, type = b[head], count = u16(b, head + 3);
			boolean inner = type == 5 || type == 2, rows = type == 13 || type == 10 || type == 2;
			if (!inner && !rows) throw new IOException("unknown page");
			for (int i = 0; i < count; i++) {
				int[] at = {u16(b, head + (inner ? 12 : 8) + i * 2)};
				if (inner) {
					if (!walk(u32(b, at[0]), deep + 1, columns, to)) return false;
					at[0] += 4;
				}
				if (!rows) continue;
				long size = number(b, at);
				if (type == 13) number(b, at);
				if (size < 0 || size > MOST) throw new IOException("impossible size");
				if (!to.take(values(content(b, at[0], (int) size, type == 13)))) return false;
			}
			return !inner || walk(u32(b, head + 8), deep + 1, columns, to);
		} catch (IndexOutOfBoundsException e) {
			throw new IOException("broken page " + number, e);
		}
	}

	/** What does not fit into a page goes on in others. */
	private byte[] content(byte[] b, int at, int size, boolean table) throws IOException {
		int most = table ? usable - 35 : (usable - 12) * 64 / 255 - 23, here = size;
		if (size > most) {
			int least = (usable - 12) * 32 / 255 - 23;
			here = least + (size - least) % (usable - 4);
			if (here > most) here = least;
		}
		var out = new byte[size];
		System.arraycopy(b, at, out, 0, here);
		if (here < size) for (int next = u32(b, at + here); here < size; ) {
			var p = page(next);
			int n = Math.min(size - here, usable - 4);
			System.arraycopy(p, 4, out, here, n);
			here += n;
			next = u32(p, 0);
		}
		return out;
	}

	private static Object[] values(byte[] b) throws IOException {
		int[] at = {0};
		int head = (int) number(b, at), p = head;
		var out = new ArrayList<Object>();
		while (at[0] < head) {
			long t = number(b, at);
			if (t >= 12) {
				int n = (int) (t - 12 >> 1);
				if (n < 0 || n > b.length - p) throw new IOException("impossible size");
				out.add((t & 1) != 0 ? new String(b, p, n, StandardCharsets.UTF_8) : java.util.Arrays.copyOfRange(b, p, p + n));
				p += n;
			} else if (t == 0) out.add(null);
			else if (t == 8 || t == 9) out.add(t - 8);
			else {
				int n = t < 5 ? (int) t : t == 5 ? 6 : 8;
				long v = b[p];
				for (int i = 1; i < n; i++) v = v << 8 | b[p + i] & 255;
				p += n;
				out.add(t == 7 ? (Object) (long) Double.longBitsToDouble(v) : (Object) v);
			}
		}
		return out.toArray();
	}

	@Override public void close() throws IOException {
		file.close();
		if (log != null) log.close();
	}
}
