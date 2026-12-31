package dev.seedhorizon;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Unpacks what other mods packed: Zstandard (RFC 8878), LZ4 frames and XZ with LZMA2, each written after its public description.
 * Slower than the libraries, but those would be larger than this mod. Broken data ends in an IOException.
 */
final class Unpack {
	private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
	/** More than any part of distant land has. */
	private static final int MOST = 64 << 20;

	private byte[] in;
	private int at, end;
	private byte[] out = new byte[1 << 16];
	private int n;

	private Unpack(byte[] in, int from, int to) {
		this.in = in;
		at = from;
		end = to;
	}

	static byte[] zstd(byte[] in) throws IOException { return zstd(in, 0, in.length); }

	static byte[] zstd(byte[] in, int from, int to) throws IOException { return run(new Unpack(in, from, to), 0); }

	static byte[] lz4(byte[] in) throws IOException { return run(new Unpack(in, 0, in.length), 1); }

	static byte[] xz(byte[] in) throws IOException { return run(new Unpack(in, 0, in.length), 2); }

	/** One block of LZ4 without anything around it. */
	static byte[] lz4Block(byte[] in, int from, int to) throws IOException { return run(new Unpack(in, from, to), 3); }

	private static byte[] run(Unpack u, int how) throws IOException {
		try {
			switch (how) {
				case 0 -> u.zstdFrames();
				case 1 -> u.lz4Frames();
				case 2 -> u.xzStream();
				default -> u.lz4Block(u.end);
			}
			return Arrays.copyOf(u.out, u.n);
		} catch (IndexOutOfBoundsException | NegativeArraySizeException e) {
			throw new IOException("broken data", e);
		}
	}

	private int u8() throws IOException {
		if (at >= end) throw new IOException("data ends too early");
		return in[at++] & 255;
	}

	private int u16() throws IOException { return u8() | u8() << 8; }
	private int u24() throws IOException { return u16() | u8() << 16; }
	private int u32() throws IOException { return u16() | u16() << 16; }

	private void room(int more) throws IOException {
		if (more < 0 || more > MOST - n) throw new IOException("too much data");
		if (n + more > out.length) out = Arrays.copyOf(out, Math.max(n + more, Math.min(MOST, out.length * 2)));
	}

	private void raw(int count) throws IOException {
		if (count < 0 || count > end - at) throw new IOException("data ends too early");
		room(count);
		System.arraycopy(in, at, out, n, count);
		at += count;
		n += count;
	}

	/** Repeats what was there this far back. Both may overlap. */
	private void again(int back, int count) throws IOException {
		if (back <= 0 || back > n) throw new IOException("points before the beginning");
		room(count);
		if (back >= count) System.arraycopy(out, n - back, out, n, count);
		else for (int i = 0; i < count; i++) out[n + i] = out[n + i - back];
		n += count;
	}

	// ---- LZ4

	private void lz4Frames() throws IOException {
		while (at < end) {
			int magic = u32();
			if ((magic & 0xFFFFFFF0) == 0x184D2A50) {
				at += u32();
				continue;
			}
			if (magic != 0x184D2204) throw new IOException("not LZ4");
			int flags = u8();
			at += 1 + ((flags & 8) != 0 ? 8 : 0) + ((flags & 1) != 0 ? 4 : 0) + 1;
			for (int size; (size = u32()) != 0; ) {
				int to = at + (size & 0x7FFFFFFF);
				if (to < at || to > end) throw new IOException("data ends too early");
				if (size < 0) raw(to - at);
				else lz4Block(to);
				at = to + ((flags & 16) != 0 ? 4 : 0);
			}
			if ((flags & 4) != 0) at += 4;
		}
	}

	private void lz4Block(int to) throws IOException {
		while (at < to) {
			int token = u8(), count = token >> 4;
			if (count == 15) for (int b = 255; b == 255; count += b) b = u8();
			raw(count);
			if (at >= to) return;
			int back = u16();
			count = token & 15;
			if (count == 15) for (int b = 255; b == 255; count += b) b = u8();
			again(back, count + 4);
		}
	}

	// ---- Zstandard

	private void zstdFrames() throws IOException {
		while (at < end) {
			int magic = u32();
			if ((magic & 0xFFFFFFF0) == 0x184D2A50) {
				at += u32();
				continue;
			}
			if (magic != 0xFD2FB528) throw new IOException("not Zstandard");
			int head = u8();
			boolean single = (head & 32) != 0;
			if (!single) at++;
			at += new int[]{0, 1, 2, 4}[head & 3] + new int[]{single ? 1 : 0, 2, 4, 8}[head >> 6];
			repeat[0] = 1;
			repeat[1] = 4;
			repeat[2] = 8;
			huffman = null;
			Arrays.fill(tables, null);
			for (boolean last = false; !last; ) {
				int b = u24(), size = b >> 3;
				last = (b & 1) != 0;
				switch (b >> 1 & 3) {
					case 0 -> raw(size);
					case 1 -> {
						room(size);
						Arrays.fill(out, n, n + size, (byte) u8());
						n += size;
					}
					case 2 -> {
						int to = at + size, all = end;
						if (to > end) throw new IOException("data ends too early");
						end = to;
						zstdBlock();
						at = to;
						end = all;
					}
					default -> throw new IOException("unknown block");
				}
			}
			if ((head & 4) != 0) at += 4;
		}
	}

	/** What decides about the next symbol: the symbol, how many bits to read, and what to add to them for the next state. */
	private record Table(int log, byte[] symbol, byte[] bits, char[] base) {}

	private final int[] repeat = new int[3];
	/** Symbol << 4 | bits, and how many bits to look at. */
	private short[] huffman;
	private int huffmanBits;
	/** Of the last block: lengths of literals, offsets and lengths of matches. */
	private final Table[] tables = new Table[3];

	private static final int[] LITERAL_BITS = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
	private static final int[] MATCH_BITS = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
	private static final int[] LITERAL_BASE = bases(LITERAL_BITS, 0), MATCH_BASE = bases(MATCH_BITS, 3);
	private static final Table[] USUAL = {
		table(6, 4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1, -1, -1, -1, -1),
		table(5, 1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1),
		table(6, 1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1)
	};

	private static int[] bases(int[] bits, int first) {
		int[] b = new int[bits.length];
		for (int i = 0, v = first; i < b.length; v += 1 << bits[i++]) b[i] = v;
		return b;
	}

	/** From how often each symbol comes, in parts of 1 << log; -1 for less than one part. */
	private static Table table(int log, int... often) {
		int size = 1 << log, high = size - 1;
		var symbol = new byte[size];
		int[] next = new int[often.length];
		for (int s = 0; s < often.length; s++) {
			if (often[s] == -1) symbol[high--] = (byte) s;
			next[s] = Math.abs(often[s]);
		}
		int p = 0, step = (size >> 1) + (size >> 3) + 3;
		for (int s = 0; s < often.length; s++) for (int i = 0; i < often[s]; i++) {
			symbol[p] = (byte) s;
			do p = p + step & size - 1; while (p > high);
		}
		var bits = new byte[size];
		var base = new char[size];
		for (int i = 0; i < size; i++) {
			int k = next[symbol[i]]++, b = log - (31 - Integer.numberOfLeadingZeros(k));
			bits[i] = (byte) b;
			base[i] = (char) ((k << b) - size);
		}
		return new Table(log, symbol, bits, base);
	}

	/** Reads such a table from the data. */
	private Table table(int mostLog, int symbols) throws IOException {
		long hold = 0;
		int held = 0, log = 0, left = 1, s = 0;
		int[] often = new int[symbols];
		boolean first = true;
		while (first || left > 0) {
			while (held <= 24) {
				hold |= (at < end ? in[at] & 255L : 0) << held;
				at++;
				held += 8;
			}
			if (first) {
				first = false;
				log = (int) (hold & 15) + 5;
				if (log > mostLog) throw new IOException("table too large");
				left = 1 << log;
				hold >>>= 4;
				held -= 4;
				continue;
			}
			if (s >= symbols) throw new IOException("too many symbols");
			int bits = 32 - Integer.numberOfLeadingZeros(left + 1), v = (int) (hold & (1 << bits) - 1), low = v & (1 << bits - 1) - 1, spare = (1 << bits) - 1 - (left + 1);
			int used = bits;
			if (low < spare) {
				v = low;
				used--;
			} else if (v >= 1 << bits - 1) v -= spare;
			hold >>>= used;
			held -= used;
			often[s++] = v - 1;
			left -= Math.abs(v - 1);
			if (v == 1) for (int more = 3; more == 3; ) {
				while (held <= 8) {
					hold |= (at < end ? in[at] & 255L : 0) << held;
					at++;
					held += 8;
				}
				more = (int) (hold & 3);
				hold >>>= 2;
				held -= 2;
				s += more;
			}
		}
		if (left < 0) throw new IOException("broken table");
		at -= held >> 3;
		if (at > end) throw new IOException("data ends too early");
		return table(log, Arrays.copyOf(often, Math.min(s, symbols)));
	}

	/** Bits from the end of some bytes to their beginning. Past it there are only zeros. */
	private final class Back {
		private final int from;
		/** How many bits are left; less than none if some were read that are not there. */
		int left;

		Back(int from, int to) throws IOException {
			this.from = from;
			if (to <= from || to > end || in[to - 1] == 0) throw new IOException("broken bits");
			left = (to - from) * 8 - Integer.numberOfLeadingZeros(in[to - 1] & 255) + 24 - 1;
		}

		/** The next bits without taking them, at most 32. */
		int look(int count) {
			if (count == 0) return 0;
			int p = left - count;
			if (p < 0) return left <= 0 ? 0 : (int) (get(0) & (1L << left) - 1) << -p;
			return (int) (get(p) & (1L << count) - 1);
		}

		private long get(int bit) {
			int b = from + (bit >> 3);
			if (b + 8 <= in.length) return (long) LONG.get(in, b) >>> (bit & 7);
			long v = 0;
			for (int i = in.length - 1; i >= b; i--) v = v << 8 | in[i] & 255;
			return v >>> (bit & 7);
		}

		int read(int count) {
			int v = look(count);
			left -= count;
			return v;
		}
	}

	private void zstdBlock() throws IOException {
		byte[] literals = literals();
		int count = u8();
		if (count == 255) count = u16() + 0x7F00;
		else if (count > 127) count = (count - 128 << 8) + u8();
		if (count == 0) {
			room(literals.length);
			System.arraycopy(literals, 0, out, n, literals.length);
			n += literals.length;
			return;
		}
		int modes = u8();
		for (int i = 0; i < 3; i++) switch (modes >> 6 - i * 2 & 3) {
			case 0 -> tables[i] = USUAL[i];
			case 1 -> tables[i] = new Table(0, new byte[]{(byte) u8()}, new byte[1], new char[1]);
			case 2 -> tables[i] = table(i == 1 ? 8 : 9, i == 0 ? 36 : i == 1 ? 32 : 53);
			default -> { if (tables[i] == null) throw new IOException("no table to repeat"); }
		}
		var bits = new Back(at, end);
		Table l = tables[0], o = tables[1], m = tables[2];
		int ls = bits.read(l.log), os = bits.read(o.log), ms = bits.read(m.log), used = 0;
		for (int i = 0; i < count; i++) {
			int oc = o.symbol[os], lc = l.symbol[ls], mc = m.symbol[ms];
			if (oc > 31) throw new IOException("offset too large");
			long value = (1L << oc) + (bits.read(oc) & 0xFFFFFFFFL);
			int match = MATCH_BASE[mc] + bits.read(MATCH_BITS[mc]), literal = LITERAL_BASE[lc] + bits.read(LITERAL_BITS[lc]), back;
			if (value > 3) {
				if (value > Integer.MAX_VALUE) throw new IOException("offset too large");
				back = (int) value - 3;
				repeat[2] = repeat[1];
				repeat[1] = repeat[0];
				repeat[0] = back;
			} else {
				int which = (int) value - (literal == 0 ? 0 : 1);
				back = which == 3 ? repeat[0] - 1 : repeat[which];
				if (which > 1) repeat[2] = repeat[1];
				if (which > 0) {
					repeat[1] = repeat[0];
					repeat[0] = back;
				}
			}
			if (literal > literals.length - used) throw new IOException("too few literals");
			room(literal);
			System.arraycopy(literals, used, out, n, literal);
			used += literal;
			n += literal;
			again(back, match);
			if (i == count - 1) break;
			ls = l.base[ls] + bits.read(l.bits[ls]);
			ms = m.base[ms] + bits.read(m.bits[ms]);
			os = o.base[os] + bits.read(o.bits[os]);
		}
		if (bits.left != 0) throw new IOException("bits left over");
		room(literals.length - used);
		System.arraycopy(literals, used, out, n, literals.length - used);
		n += literals.length - used;
	}

	private byte[] literals() throws IOException {
		int head = u8(), type = head & 3, form = head >> 2 & 3;
		if (type < 2) {
			int size = head >> 3;
			if (form == 1) size = head >> 4 | u8() << 4;
			else if (form == 3) size = head >> 4 | u16() << 4;
			if (type == 0) {
				if (size > end - at) throw new IOException("data ends too early");
				at += size;
				return Arrays.copyOfRange(in, at - size, at);
			}
			var all = new byte[size];
			Arrays.fill(all, (byte) u8());
			return all;
		}
		int width = form < 2 ? 10 : form == 2 ? 14 : 18, more = form < 2 ? 2 : form + 1;
		long v = head;
		for (int i = 1; i <= more; i++) v |= (long) u8() << i * 8;
		int size = (int) (v >> 4 & (1 << width) - 1), packed = (int) (v >> 4 + width & (1 << width) - 1), to = at + packed;
		if (to > end || size > 1 << 17) throw new IOException("data ends too early");
		if (type == 2) huffmanTable(to);
		else if (huffman == null) throw new IOException("no table to repeat");
		var all = new byte[size];
		if (form == 0) huffman(all, 0, size, at, to);
		else {
			int a = at + 6 + u16(), b = a + u16(), c = b + u16(), part = (size + 3) / 4;
			huffman(all, 0, part, at, a);
			huffman(all, part, part * 2, a, b);
			huffman(all, part * 2, part * 3, b, c);
			huffman(all, part * 3, size, c, to);
		}
		at = to;
		return all;
	}

	private void huffman(byte[] all, int i, int until, int from, int to) throws IOException {
		var bits = new Back(from, to);
		while (i < until) {
			int e = huffman[bits.look(huffmanBits)];
			all[i++] = (byte) (e >> 4);
			bits.left -= e & 15;
		}
		if (bits.left != 0) throw new IOException("bits left over");
	}

	private void huffmanTable(int to) throws IOException {
		int head = u8(), count = 0;
		int[] weight = new int[256];
		if (head >= 128) {
			count = head - 127;
			for (int i = 0; i < count; i += 2) {
				int b = u8();
				weight[i] = b >> 4;
				weight[i + 1] = b & 15;
			}
		} else {
			int stop = at + head, all = end;
			if (stop > to) throw new IOException("data ends too early");
			end = stop;
			var t = table(6, 13);
			var bits = new Back(at, stop);
			int a = bits.read(t.log), b = bits.read(t.log);
			while (true) {
				// Two states take turns. When there are too few bits for the next one, the other has the last word.
				weight[count++] = t.symbol[a];
				if (bits.left < t.bits[a]) {
					weight[count++] = t.symbol[b];
					break;
				}
				int next = t.base[a] + bits.read(t.bits[a]);
				a = b;
				b = next;
				if (count > 253) throw new IOException("too many symbols");
			}
			at = stop;
			end = all;
		}
		int sum = 0;
		for (int i = 0; i < count; i++) if (weight[i] > 0) sum += 1 << weight[i] - 1;
		if (sum == 0) throw new IOException("empty table");
		int most = 32 - Integer.numberOfLeadingZeros(sum), rest = (1 << most) - sum;
		if (most > 12 || Integer.bitCount(rest) != 1) throw new IOException("broken table");
		weight[count++] = 32 - Integer.numberOfLeadingZeros(rest);
		huffmanBits = most;
		huffman = new short[1 << most];
		int p = 0;
		for (int w = 1; w <= most; w++) for (int s = 0; s < count; s++) if (weight[s] == w) {
			Arrays.fill(huffman, p, p + (1 << w - 1), (short) (s << 4 | most + 1 - w));
			p += 1 << w - 1;
		}
	}

	// ---- XZ

	private void xzStream() throws IOException {
		if (u32() != 0x587A37FD || u16() != 0x5A) throw new IOException("not XZ");
		at++;
		int check = u8() & 15, sum = check == 0 ? 0 : 4 << (check - 1) / 3;
		at += 4;
		while (at < end) {
			int start = at, head = u8();
			// The list of blocks at the end.
			if (head == 0) return;
			at = start + (head + 1) * 4;
			int data = at;
			lzma2();
			at = data + (at - data + 3 & ~3) + sum;
		}
	}

	private short[] chances;
	private int lc, lp, pb, state, range, code, dict;
	private final int[] last = new int[4];

	/** Where the chances of each decision begin. */
	private static final int MATCH = 0, REP = 192, REP0 = 204, REP1 = 216, REP2 = 228, LONG0 = 240, SLOT = 432, SPECIAL = 688, ALIGN = 816, LENGTH = 832, REP_LENGTH = 1376, LITERAL = 1920;

	private void lzma2() throws IOException {
		while (true) {
			int c = u8();
			if (c == 0) return;
			if (c < 128) {
				if (c > 2) throw new IOException("unknown chunk");
				if (c == 1) dict = n;
				raw((u8() << 8 | u8()) + 1);
				continue;
			}
			int size = ((c & 31) << 16 | u8() << 8 | u8()) + 1, packed = (u8() << 8 | u8()) + 1, reset = c >> 5 & 3;
			if (reset == 3) dict = n;
			if (reset >= 2) {
				int p = u8();
				if (p >= 225) throw new IOException("broken settings");
				lc = p % 9;
				lp = p / 9 % 5;
				pb = p / 45;
				if (lc + lp > 4) throw new IOException("broken settings");
			}
			if (reset >= 1) {
				chances = new short[LITERAL + (0x300 << lc + lp)];
				Arrays.fill(chances, (short) 1024);
				state = 0;
				Arrays.fill(last, 0);
			}
			if (chances == null) throw new IOException("no settings");
			int to = at + packed;
			if (to > end) throw new IOException("data ends too early");
			u8();
			code = u8() << 24 | u8() << 16 | u8() << 8 | u8();
			range = -1;
			lzma(n + size);
			at = to;
		}
	}

	private int bit(int p) throws IOException {
		int c = chances[p], bound = (range >>> 11) * c;
		if (Integer.compareUnsigned(code, bound) < 0) {
			range = bound;
			chances[p] = (short) (c + (2048 - c >> 5));
			shift();
			return 0;
		}
		range -= bound;
		code -= bound;
		chances[p] = (short) (c - (c >> 5));
		shift();
		return 1;
	}

	private void shift() throws IOException {
		if (range >>> 24 != 0) return;
		range <<= 8;
		// The very last shift may ask for a byte that nobody needs.
		code = code << 8 | (at < end ? in[at++] & 255 : 0);
	}

	private int tree(int p, int bits) throws IOException {
		int m = 1;
		for (int i = 0; i < bits; i++) m = m << 1 | bit(p + m);
		return m - (1 << bits);
	}

	private int treeBack(int p, int bits) throws IOException {
		int m = 1, v = 0;
		for (int i = 0; i < bits; i++) {
			int b = bit(p + m);
			m = m << 1 | b;
			v |= b << i;
		}
		return v;
	}

	private int length(int p, int place) throws IOException {
		if (bit(p) == 0) return 2 + tree(p + 16 + place * 8, 3);
		if (bit(p + 1) == 0) return 10 + tree(p + 144 + place * 8, 3);
		return 18 + tree(p + 272, 8);
	}

	private void lzma(int until) throws IOException {
		room(until - n);
		while (n < until) {
			int place = n - dict & (1 << pb) - 1;
			if (bit(MATCH + state * 16 + place) == 0) {
				int before = n > dict ? out[n - 1] & 255 : 0, p = LITERAL + 0x300 * (((n - dict & (1 << lp) - 1) << lc) + (before >> 8 - lc)), m = 1;
				if (state >= 7) {
					if (last[0] >= n) throw new IOException("points before the beginning");
					int guess = out[n - last[0] - 1] & 255;
					while (m < 256) {
						int g = guess >> 7 & 1, b = bit(p + (1 + g << 8) + m);
						guess <<= 1;
						m = m << 1 | b;
						if (g != b) break;
					}
				}
				while (m < 256) m = m << 1 | bit(p + m);
				out[n++] = (byte) m;
				state = state < 4 ? 0 : state < 10 ? state - 3 : state - 6;
				continue;
			}
			int count;
			if (bit(REP + state) == 0) {
				last[3] = last[2];
				last[2] = last[1];
				last[1] = last[0];
				count = length(LENGTH, place);
				state = state < 7 ? 7 : 10;
				int slot = tree(SLOT + Math.min(count - 2, 3) * 64, 6);
				if (slot < 4) last[0] = slot;
				else {
					int bits = (slot >> 1) - 1, v = (2 | slot & 1) << bits;
					if (slot < 14) v += treeBack(SPECIAL + v - slot, bits);
					else {
						int direct = 0;
						for (int i = bits - 4; i > 0; i--) {
							range >>>= 1;
							int b = Integer.compareUnsigned(code, range) >= 0 ? 1 : 0;
							if (b == 1) code -= range;
							direct = direct << 1 | b;
							shift();
						}
						v += (direct << 4) + treeBack(ALIGN, 4);
					}
					last[0] = v;
				}
			} else {
				if (bit(REP0 + state) == 0) {
					if (bit(LONG0 + state * 16 + place) == 0) {
						state = state < 7 ? 9 : 11;
						again(last[0] + 1, 1);
						continue;
					}
				} else {
					int d;
					if (bit(REP1 + state) == 0) d = last[1];
					else {
						if (bit(REP2 + state) == 0) d = last[2];
						else {
							d = last[3];
							last[3] = last[2];
						}
						last[2] = last[1];
					}
					last[1] = last[0];
					last[0] = d;
				}
				count = length(REP_LENGTH, place);
				state = state < 7 ? 8 : 11;
			}
			if (count > until - n) throw new IOException("too much data");
			again(last[0] + 1, count);
		}
	}
}
