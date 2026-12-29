package dev.seedhorizon;

import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.lwjgl.system.MemoryUtil;

/**
 * Joins faces that lie side by side in one plane, whatever they look like. The card is held up by the number of faces and hardly
 * by pixels, so a joined face brings a table of how each of its cells looks, and the shader looks it up for every pixel.
 *
 * Such a face has 128 in the highest byte of its colour. In its flags stand the sizes of a cell as powers of two, along the
 * ground from bit 3 and upwards from bit 10 on. Instead of its picture and light it says how many texels further its pictures
 * and cells begin. A cell: light of its corners; colour, with the picture's number from bit 25 on and the diagonal in bit 24.
 * A picture: where it is; the flags of a face.
 */
final class Joiner {
	private static final int QUAD = Mesher.QUAD, SPECIAL = 128 << 24, CELLS = 48, PICTURES = 128, HIGHEST = 1024, TABLE = 512;
	/** Flags of a joined face: all cells of a column look the same, or all of a row, so that the table has only one of them. */
	private static final int ONE_ROW = 1 << 13, ONE_COLUMN = 1 << 6;
	private static final ThreadLocal<Joiner> OWN = ThreadLocal.withInitial(Joiner::new);

	static Joiner get() { return OWN.get(); }

	private long[] keys = new long[8192];
	/** Per plane: for each row the cells that are taken, and by which face. */
	private int[] rows = new int[64], left = new int[64];
	private int[] owner = new int[1024];
	/** Rectangles found: s, t, width, height in cells. */
	private int[] rects = new int[1024], other = new int[1024];
	private final LongArrayList cells = new LongArrayList(), pictures = new LongArrayList();
	private final Long2IntOpenHashMap numbers = new Long2IntOpenHashMap();
	private ByteBuffer from, to;
	private ShortArrayList outBuckets;

	/** Whether a cell of a plane lies inside of solid ground, where nobody can see what is drawn there. */
	interface Buried { boolean at(int face, int plane, int s, int t, boolean leaves); }
	private Buried buried;
	private int[] may = new int[64], covers = new int[256];

	private Joiner() { numbers.defaultReturnValue(-1); }

	/** What comes after the faces in the buffer. */
	int more() { return (cells.size() + pictures.size()) * 8; }

	/** Writes that, once it is known where each face lies. at: index of the face in the finished buffer. */
	void finish(long out, int faces) {
		long end = out + (long) faces * QUAD;
		for (int i = 0; i < cells.size(); i++) MemoryUtil.memPutLong(end + i * 8L, cells.getLong(i));
		for (int i = 0; i < pictures.size(); i++) MemoryUtil.memPutLong(end + (cells.size() + i) * 8L, pictures.getLong(i));
		for (int i = 0; i < faces; i++) {
			long p = out + (long) i * QUAD;
			if ((MemoryUtil.memGetInt(p + 12) & SPECIAL) == 0) continue;
			MemoryUtil.memPutInt(p + 16, (faces - i) * 3 + cells.size());
			MemoryUtil.memPutInt(p + 20, (faces - i) * 3 + MemoryUtil.memGetInt(p + 20));
		}
	}

	/** wide, high: blocks per cell along the ground and upwards, in the units of the positions. run: as many cells may become one face. */
	ByteBuffer join(ByteBuffer buf, ShortArrayList bucket, int wide, int high, int run, Buried buried) {
		this.buried = buried;
		int n = bucket.size(), k = 0;
		cells.clear();
		pictures.clear();
		numbers.clear();
		from = buf;
		to = MemoryUtil.memAlloc(Math.max(1, n) * QUAD);
		outBuckets = new ShortArrayList(n);
		if (keys.length < n) keys = new long[n * 2];
		long at = MemoryUtil.memAddress(buf, 0);
		for (int i = 0; i < n; i++) {
			long p = at + (long) i * QUAD;
			int info = MemoryUtil.memGetInt(p + 4) >>> 16, face = info & 7;
			if (fits(p, bucket.getShort(i), info, face, wide, high)) {
				int plane = face == Mesher.UP || face == Mesher.DOWN ? MemoryUtil.memGetShort(p + 2) : face == Mesher.WEST || face == Mesher.EAST ? MemoryUtil.memGetShort(p) : MemoryUtil.memGetShort(p + 4);
				keys[k++] = (long) (bucket.getShort(i)) << 52 | (long) face << 48 | (long) (plane & 0xFFFF) << 32 | i;
			} else copy(i, bucket.getShort(i));
		}
		Arrays.sort(keys, 0, k);
		for (int a = 0, b; a < k; a = b) {
			for (b = a + 1; b < k && keys[b] >>> 32 == keys[a] >>> 32; ) b++;
			if (b - a == 1) copy((int) keys[a], bucket.getShort((int) keys[a]));
			else plane(a, b, bucket.getShort((int) keys[a]), (int) (keys[a] >>> 48) & 7, wide, high, run);
		}
		MemoryUtil.memFree(buf);
		bucket.clear();
		bucket.addAll(outBuckets);
		var out = to;
		from = to = null;
		outBuckets = null;
		return out;
	}

	private boolean fits(long p, int bucket, int info, int face, int wide, int high) {
		int group = bucket / Mesher.PARTS2;
		if (group > Mesher.DOWN && group != Mesher.INSIDE && group != Mesher.OPEN || face > 5 || (info & 512) != 0 || (info & 384) == 256 || MemoryUtil.memGetInt(p + 12) >>> 24 > 1) return false;
		int size = MemoryUtil.memGetInt(p + 8), a = size & 0xFFFF, b = size >>> 16, tall = face == Mesher.UP || face == Mesher.DOWN ? wide : high;
		int y = MemoryUtil.memGetShort(p + 2);
		if (a % wide != 0 || b % tall != 0 || tall == high && Math.floorMod(y, high) != 0) return false;
		a /= wide;
		b /= tall;
		if (a == 0 || b == 0 || a > 16 || a * b > CELLS && (tall != high || b > HIGHEST)) return false;
		int l = MemoryUtil.memGetInt(p + 20), l0 = l & 255, l1 = l >> 8 & 255, l2 = l >> 16 & 255, l3 = l >>> 24;
		// Its cells have to look alike.
		return (a == 1 || l0 == l3 && l1 == l2) && (b == 1 || l0 == l1 && l2 == l3);
	}

	private void copy(int i, short bucket) {
		if ((outBuckets.size() + 1L) * QUAD > to.capacity()) to = MemoryUtil.memRealloc(to, to.capacity() * 2);
		MemoryUtil.memCopy(MemoryUtil.memAddress(from, 0) + (long) i * QUAD, MemoryUtil.memAddress(to, 0) + (long) outBuckets.size() * QUAD, QUAD);
		outBuckets.add(bucket);
	}

	private void plane(int a, int b, short bucket, int face, int wide, int high, int run) {
		long at = MemoryUtil.memAddress(from, 0);
		boolean flat = face == Mesher.UP || face == Mesher.DOWN, alongZ = face == Mesher.WEST || face == Mesher.EAST;
		int tall = flat ? wide : high, s0 = Integer.MAX_VALUE, t0 = Integer.MAX_VALUE, t1 = Integer.MIN_VALUE;
		for (int i = a; i < b; i++) {
			long p = at + (keys[i] & 0xFFFFFFFFL) * QUAD;
			int s = MemoryUtil.memGetShort(p + (alongZ ? 4 : 0)), t = MemoryUtil.memGetShort(p + (flat ? 4 : 2));
			s0 = Math.min(s0, s);
			t0 = Math.min(t0, t);
			t1 = Math.max(t1, t + (MemoryUtil.memGetInt(p + 8) >>> 16));
		}
		int count = (t1 - t0) / tall;
		if (rows.length < count) {
			rows = new int[count * 2];
			left = new int[count * 2];
		}
		if (owner.length < count * 32) owner = new int[count * 64];
		Arrays.fill(owner, 0, count * 16, -1);
		Arrays.fill(rows, 0, count, 0);
		for (int i = a; i < b; i++) {
			int q = (int) keys[i];
			long p = at + (long) q * QUAD;
			int s = (MemoryUtil.memGetShort(p + (alongZ ? 4 : 0)) - s0) / wide, t = (MemoryUtil.memGetShort(p + (flat ? 4 : 2)) - t0) / tall, size = MemoryUtil.memGetInt(p + 8), w = (size & 0xFFFF) / wide, h = (size >>> 16) / tall;
			int mask = (1 << w) - 1 << s;
			boolean free = s + w <= 16;
			for (int j = t; free && j < t + h; j++) free = (rows[j] & mask) == 0;
			if (!free) {
				copy(q, bucket);
				continue;
			}
			for (int j = t; j < t + h; j++) {
				rows[j] |= mask;
				for (int c = s; c < s + w; c++) owner[j * 16 + c] = q;
			}
		}
		int n = lying(count, run, flat ? run : count), m = standing(count, run, flat ? run : count);
		int[] best = n <= m ? rects : other;
		n = Math.min(n, m);
		if (n > 1) {
			int c = covering(count, bucket < 6 * Mesher.PARTS2, face, (int) (keys[a] >>> 32) << 16 >> 16, s0, t0, wide, tall, run, flat ? run : count, n);
			if (c < n) {
				n = c;
				best = covers;
			}
		}
		for (int r = 0; r < n; r++) {
			int s = best[r * 4], t = best[r * 4 + 1], w = best[r * 4 + 2], h = best[r * 4 + 3], first = -1;
			for (int j = t; first < 0; j++) for (int c = s; first < 0 && c < s + w; c++) first = owner[j * 16 + c];
			boolean same = true;
			for (int j = t; same && j < t + h; j++) for (int c = s; same && c < s + w; c++) same = owner[j * 16 + c] < 0 || alike(at, first, owner[j * 16 + c]);
			copy(first, bucket);
			long p = at + (long) first * QUAD, q = MemoryUtil.memAddress(to, 0) + (outBuckets.size() - 1L) * QUAD;
			MemoryUtil.memPutShort(q + (alongZ ? 4 : 0), (short) (s0 + s * wide));
			MemoryUtil.memPutShort(q + (flat ? 4 : 2), (short) (t0 + t * tall));
			MemoryUtil.memPutInt(q + 8, w * wide | h * tall << 16);
			if (same && even(MemoryUtil.memGetInt(p + 20), w, h)) continue;
			boolean oneRow = h > 1 && uniform(at, s, t, w, h, true), oneColumn = !oneRow && w > 1 && uniform(at, s, t, w, h, false);
			int rowsOf = oneRow ? 1 : h, columnsOf = oneColumn ? 1 : w, start = cells.size();
			boolean room = columnsOf * rowsOf <= TABLE;
			for (int j = 0; j < rowsOf && room; j++) for (int c = 0; c < columnsOf && room; c++) {
				// Nobody sees what a buried cell looks like.
				int k = owner[(t + j) * 16 + s + c];
				for (int o = 1; k < 0 && oneRow && o < h; o++) k = owner[(t + o) * 16 + s + c];
				for (int o = 1; k < 0 && oneColumn && o < w; o++) k = owner[(t + j) * 16 + s + o];
				long o = at + (long) (k < 0 ? first : k) * QUAD;
				int info = MemoryUtil.memGetInt(o + 4) >>> 16, sprite = MemoryUtil.memGetInt(o + 16), tint = MemoryUtil.memGetInt(o + 12);
				long picture = (long) info << 32 | sprite & 0xFFFFFFFFL;
				int number = numbers.get(picture);
				if (number < 0) {
					if (pictures.size() == PICTURES) {
						room = false;
						break;
					}
					numbers.put(picture, number = pictures.size());
					pictures.add(picture);
				}
				cells.add((long) (tint & 0x1FFFFFF | number << 25) << 32 | MemoryUtil.memGetInt(o + 20) & 0xFFFFFFFFL);
			}
			if (!room) {
				// Hardly ever: too many different ones in a tile, or in one face. Then those it was to be made of.
				cells.size(start);
				outBuckets.removeShort(outBuckets.size() - 1);
				single(bucket, s, t, w, h);
				continue;
			}
			MemoryUtil.memPutShort(q + 6, (short) (face | Integer.numberOfTrailingZeros(wide) << 3 | Integer.numberOfTrailingZeros(tall) << 10 | (oneRow ? ONE_ROW : 0) | (oneColumn ? ONE_COLUMN : 0)));
			MemoryUtil.memPutInt(q + 12, SPECIAL);
			MemoryUtil.memPutInt(q + 20, start);
		}
	}

	/**
	 * Fewer rectangles for the same cells: they may also run through solid ground, and lie on top of each other.
	 * Returns how many, or most if that saves nothing.
	 */
	private int covering(int count, boolean leaves, int face, int plane, int s0, int t0, int wide, int tall, int run, int up, int most) {
		if (may.length < count) may = new int[count * 2];
		int all = 0;
		for (int j = 0; j < count; j++) all |= rows[j];
		int end = 32 - Integer.numberOfLeadingZeros(all);
		boolean any = false;
		for (int j = 0; j < count; j++) {
			int m = rows[j];
			for (int c = 0; c < end; c++) if ((m >>> c & 1) == 0 && buried.at(face, plane, s0 + c * wide, t0 + j * tall, leaves)) m |= 1 << c;
			any |= m != rows[j];
			may[j] = m;
		}
		if (!any) return most;
		System.arraycopy(rows, 0, left, 0, count);
		int n = 0;
		for (int j = 0; j < count; j++) while (left[j] != 0) {
			if (n + 1 >= most) return most;
			int s = Integer.numberOfTrailingZeros(left[j]);
			// Along the ground first, then up; and the other way round.
			int lo = s, hi = s + 1;
			while (hi < end && hi - lo < run && (may[j] >>> hi & 1) != 0) hi++;
			while (lo > 0 && hi - lo < run && (may[j] >>> lo - 1 & 1) != 0) lo--;
			int mask = (1 << hi) - (1 << lo), h1 = 1, got1 = Integer.bitCount(left[j] & mask);
			while (h1 < up && j + h1 < count && (may[j + h1] & mask) == mask) got1 += Integer.bitCount(left[j + h1++] & mask);
			int h2 = 1, both = may[j];
			while (h2 < up && j + h2 < count && (may[j + h2] >>> s & 1) != 0) both &= may[j + h2++];
			int lo2 = s, hi2 = s + 1;
			while (hi2 < end && hi2 - lo2 < run && (both >>> hi2 & 1) != 0) hi2++;
			while (lo2 > 0 && hi2 - lo2 < run && (both >>> lo2 - 1 & 1) != 0) lo2--;
			int mask2 = (1 << hi2) - (1 << lo2), got2 = 0;
			for (int i = 0; i < h2; i++) got2 += Integer.bitCount(left[j + i] & mask2);
			int h = got1 >= got2 ? h1 : h2;
			if (got1 < got2) mask = mask2;
			// Only as large as needed.
			int used = 0, last = 0;
			for (int i = 0; i < h; i++) {
				int m = left[j + i] & mask;
				used |= m;
				if (m != 0) last = i;
				left[j + i] &= ~mask;
			}
			if (covers.length < n * 4 + 4) covers = Arrays.copyOf(covers, covers.length * 2);
			int from = Integer.numberOfTrailingZeros(used);
			put(covers, n++, from, j, 32 - Integer.numberOfLeadingZeros(used) - from, last + 1);
		}
		return n;
	}

	/** Whether in a rectangle all cells above each other look alike, or all beside each other. */
	private boolean uniform(long at, int s, int t, int w, int h, boolean upwards) {
		for (int a = 0; a < (upwards ? w : h); a++) {
			int first = -1;
			for (int b = 0; b < (upwards ? h : w); b++) {
				int o = owner[(t + (upwards ? b : a)) * 16 + s + (upwards ? a : b)];
				if (o < 0 || o == first) continue;
				if (first < 0) {
					if (!even(MemoryUtil.memGetInt(at + (long) o * QUAD + 20), upwards ? 1 : 2, upwards ? 2 : 1)) return false;
					first = o;
				} else if (!alike(at, first, o)) return false;
			}
		}
		return true;
	}

	/** The faces a rectangle was to be made of, as they came. */
	private void single(short bucket, int s, int t, int w, int h) {
		once.clear();
		for (int j = t; j < t + h; j++) for (int c = s; c < s + w; c++) if (owner[j * 16 + c] >= 0 && once.add(owner[j * 16 + c])) copy(owner[j * 16 + c], bucket);
	}

	private final it.unimi.dsi.fastutil.ints.IntOpenHashSet once = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

	private static boolean even(int l, int w, int h) {
		int l0 = l & 255, l1 = l >> 8 & 255, l2 = l >> 16 & 255, l3 = l >>> 24;
		return (w == 1 || l0 == l3 && l1 == l2) && (h == 1 || l0 == l1 && l2 == l3);
	}

	private static boolean alike(long at, int a, int b) {
		if (a == b) return true;
		long p = at + (long) a * QUAD, q = at + (long) b * QUAD;
		return MemoryUtil.memGetLong(p + 12) == MemoryUtil.memGetLong(q + 12) && MemoryUtil.memGetInt(p + 20) == MemoryUtil.memGetInt(q + 20) && MemoryUtil.memGetShort(p + 6) == MemoryUtil.memGetShort(q + 6);
	}

	/** As wide as possible, then as high as possible. */
	private int lying(int count, int most, int tall) {
		int n = 0;
		System.arraycopy(rows, 0, left, 0, count);
		for (int j = 0; j < count; j++) while (left[j] != 0) {
			int s = Integer.numberOfTrailingZeros(left[j]), w = Math.min(most, Integer.numberOfTrailingZeros(~(left[j] >>> s))), mask = (1 << w) - 1 << s, h = 1;
			while (h < tall && j + h < count && (left[j + h] & mask) == mask) h++;
			for (int i = 0; i < h; i++) left[j + i] &= ~mask;
			if (rects.length < n * 4 + 4) rects = Arrays.copyOf(rects, rects.length * 2);
			put(rects, n++, s, j, w, h);
		}
		return n;
	}

	/** The other way round. */
	private int standing(int count, int most, int tall) {
		int n = 0;
		System.arraycopy(rows, 0, left, 0, count);
		for (int j = 0; j < count; j++) while (left[j] != 0) {
			int s = Integer.numberOfTrailingZeros(left[j]), h = 1, w = 1, all = left[j];
			while (h < tall && j + h < count && (left[j + h] >>> s & 1) != 0) all &= left[j + h++];
			while (w < most && s + w < 16 && (all >>> s + w & 1) != 0) w++;
			int mask = (1 << w) - 1 << s;
			for (int i = 0; i < h; i++) left[j + i] &= ~mask;
			if (other.length < n * 4 + 4) other = Arrays.copyOf(other, other.length * 2);
			put(other, n++, s, j, w, h);
		}
		return n;
	}

	private static void put(int[] to, int n, int s, int t, int w, int h) {
		to[n * 4] = s;
		to[n * 4 + 1] = t;
		to[n * 4 + 2] = w;
		to[n * 4 + 3] = h;
	}
}
