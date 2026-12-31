package dev.seedhorizon;

import static dev.seedhorizon.TileData.*;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Surfaces of chunks the player has really seen. They override the seed terrain and are stored per 32x32 chunk region. */
public final class Explored {
	private static final int MAGIC_1 = 0x53485A31, MAGIC = 0x53485A37;

	/** One chunk, 256 columns, index z * 16 + x. */
	static final class Chunk {
		final short[] ground = new short[256], water = new short[256], topLook = new short[256], sideLook = new short[256];
		final int[] topColor = new int[256], sideColor = new int[256], waterColor = new int[256];
		/** Blocks of trees, relative to the chunk. Without a list of plants nobody has looked for them. */
		Voxels trees = new Voxels();
		/** Sky light << 4 | block light above the ground, and the faces of everything built, see Mesher.built. */
		final byte[] light = new byte[256];
		int[] build;
		/** How far down floating land goes, NONE where nobody knows, or null. */
		short[] under;
		/** The layers below that, see TileData.deeper. Null where there is none. */
		short[][] deeper;
		/** Whether somebody has looked for vines. */
		boolean vines = true;
		{ java.util.Arrays.fill(light, (byte) 0xF0); }
		int[][] ints() { return new int[][]{topColor, sideColor, waterColor}; }
	}

	/** Of all the regions nobody has been to, which are thousands after a long flight. */
	private static final Chunk[] NONE_SEEN = new Chunk[1024];

	private static final class Region {
		volatile Chunk[] chunks = NONE_SEEN;
		boolean dirty;
		volatile long used = System.nanoTime();
	}

	private final Path dir;
	private final Map<Long, Region> regions = new ConcurrentHashMap<>();

	private boolean full;

	final Beams beams;

	public Explored(Path dir) {
		this.dir = dir;
		beams = new Beams(dir.resolve("beacons.txt"));
	}

	/** For names that come from a server. */
	static String fileName(String s) {
		s = s.replaceAll("[^A-Za-z0-9._ -]", "_").replaceAll("[. ]$", "_");
		// Devices to Windows, whatever comes after a dot.
		if (s.isEmpty() || s.matches("(?i)(con|prn|aux|nul|com\\d|lpt\\d)([. ].*)?")) s = "_" + s;
		return s.length() <= 150 ? s : s.substring(0, 140) + "_" + Integer.toHexString(s.hashCode());
	}

	Path beside(String name) { return dir.resolve(name); }

	private static long key(int x, int z) { return (long) x << 32 | z & 0xFFFFFFFFL; }

	private Region region(int rx, int rz) {
		Region r = regions.computeIfAbsent(key(rx, rz), k -> load(rx, rz));
		r.used = System.nanoTime();
		return r;
	}

	/** Any thread. Null if nobody has been there. */
	Chunk seen(int cx, int cz) { return region(cx >> 5, cz >> 5).chunks[(cz & 31) * 32 + (cx & 31)]; }

	boolean has(int cx, int cz) { return seen(cx, cz) != null; }

	/** Worker thread. */
	void put(int cx, int cz, Chunk c) {
		while (true) {
			Region r = region(cx >> 5, cz >> 5);
			synchronized (r) {
				// save() may just have dropped it.
				if (regions.get(key(cx >> 5, cz >> 5)) != r) continue;
				if (r.chunks == NONE_SEEN) r.chunks = new Chunk[1024];
				r.chunks[(cz & 31) * 32 + (cx & 31)] = c;
				r.dirty = true;
				return;
			}
		}
	}

	/** More than any real chunk has. A broken or made-up file must not fill the memory. */
	private static final int MOST_BLOCKS = 1 << 20, MOST_BYTES = 1 << 28;

	private static int count(int n, int most) throws IOException {
		if (n < 0 || n > most) throw new IOException("impossible number " + n);
		return n;
	}

	/** Worker thread. Overwrites columns of t that have been explored. Returns whether anything was found. */
	public boolean apply(TileData t, int x0, int z0, int step) {
		boolean any = false;
		for (int z = z0 - step >> 9; z <= z0 + W * step >> 9; z++) for (int x = x0 - step >> 9; x <= x0 + W * step >> 9; x++) any |= region(x, z).chunks != NONE_SEEN;
		if (!any) return false;
		any = false;
		int half = step < 4 ? step / 2 : step / 2 & ~3; // same points as SeedTerrain.tile
		Region r = null;
		long last = Long.MIN_VALUE;
		Chunk[] slabs = null;
		for (int z = 0; z < W; z++) for (int x = 0; x < W; x++) {
			int wx = x0 + (x - 1) * step + half, wz = z0 + (z - 1) * step + half;
			long k = key(wx >> 9, wz >> 9);
			if (r == null || k != last) {
				r = region(wx >> 9, wz >> 9);
				last = k;
			}
			Chunk c = r.chunks[(wz >> 4 & 31) * 32 + (wx >> 4 & 31)];
			if (c == null) continue;
			any = true;
			int i = z * W + x, j = (wz & 15) * 16 + (wx & 15);
			// Older versions only knew the top of what was built. High above the sea that is a platform, not a solid block.
			if (c.build == null && t.water[i] != NONE && c.ground[j] > t.water[i] + 12 && !(natural(c.topLook[j]) && natural(c.sideLook[j]))) {
				if (slabs == null) slabs = new Chunk[W * W];
				slabs[i] = c;
				if (t.crown != null) t.crown[i] = 0;
				continue;
			}
			t.ground[i] = c.ground[j]; t.water[i] = c.water[j];
			t.topLook[i] = c.topLook[j]; t.sideLook[i] = c.sideLook[j];
			t.topColor[i] = c.topColor[j]; t.sideColor[i] = c.sideColor[j];
			t.waterColor[i] = c.waterColor[j];
			if (t.under != null || c.under != null) t.lies(i, c.under == null ? NONE : c.under[j], c.deeper == null ? null : c.deeper[j]);
			if (c.light[j] != (byte) 0xF0) {
				if (t.light == null) java.util.Arrays.fill(t.light = new byte[W * W], (byte) 0xF0);
				t.light[i] = c.light[j];
			}
			// Farther away than single trees go, the stand-ins stay where the chunk has trees at all.
			if (t.crown != null && (step <= 8 || c.trees.size() == 0)) t.crown[i] = 0;
		}
		if (!any) return false;
		// What the seed builds may have been changed or torn down.
		t.builds.removeIf(b -> !b.dark() && chunk(x0 + b.x(), z0 + b.z()) != null);
		if (slabs != null && step <= 16) slabs(t, slabs, x0 + half, z0 + half, step);
		if (step > 1) walls(t, x0 + half, z0 + half, step);
		if (step <= 8) trees(t, x0 - step, z0 - step, W * step);
		for (int cz = z0 >> 4; cz < z0 + TileData.N * step >> 4; cz++) for (int cx = x0 >> 4; cx < x0 + TileData.N * step >> 4; cx++) {
			Chunk c = region(cx >> 5, cz >> 5).chunks[(cz & 31) * 32 + (cx & 31)];
			if (c != null && c.build != null) t.builds.add(new TileData.Built(Portals.without(c.build, cx << 4, cz << 4), (cx << 4) - x0, (cz << 4) - z0));
		}
		return any;
	}

	private static boolean natural(short look) { return Capture.natural(Looks.get(look).state()); }

	private static short sprite(short look, int side) {
		Form f = Form.of(Looks.get(look).state());
		return f.faces()[f.full() ? side : 0].sprite();
	}

	private static void slabs(TileData t, Chunk[] slabs, int x0, int z0, int step) {
		var f = new it.unimi.dsi.fastutil.ints.IntArrayList();
		int w = step * 16;
		for (int z = 0; z < TileData.N; z++) for (int x = 0; x < TileData.N; x++) {
			int i = idx(x, z), j = (z0 + z * step & 15) * 16 + (x0 + x * step & 15);
			Chunk c = slabs[i];
			if (c == null) continue;
			int y1 = c.ground[j] * 16, y0 = y1 - 32;
			short top = sprite(c.topLook[j], Mesher.UP), side = sprite(c.sideLook[j], Mesher.WEST);
			f.clear();
			Capture.add(f, Mesher.UP, 0, y1, 0, w, y1, w, 0, 0xF0, top, 0xFFFFFF);
			Capture.add(f, Mesher.DOWN, 0, y0, 0, w, y0, w, 0, 0xF0, side, 0xFFFFFF);
			if (slabs[i - 1] == null) Capture.add(f, Mesher.WEST, 0, y0, 0, 0, y1, w, 0, 0xF0, side, 0xFFFFFF);
			if (slabs[i + 1] == null) Capture.add(f, Mesher.EAST, w, y0, 0, w, y1, w, 0, 0xF0, side, 0xFFFFFF);
			if (slabs[i - W] == null) Capture.add(f, Mesher.NORTH, 0, y0, 0, w, y1, 0, 0, 0xF0, side, 0xFFFFFF);
			if (slabs[i + W] == null) Capture.add(f, Mesher.SOUTH, 0, y0, w, w, y1, w, 0, 0xF0, side, 0xFFFFFF);
			t.builds.add(new TileData.Built(f.toIntArray(), x * step, z * step));
		}
	}

	private Chunk chunk(int wx, int wz) { return region(wx >> 9, wz >> 9).chunks[(wz >> 4 & 31) * 32 + (wx >> 4 & 31)]; }

	/** The column a coarse cell was sampled from may lie inside a tower. What is seen from the side is the outermost column on the way down. */
	private void walls(TileData t, int x0, int z0, int step) {
		for (int z = 0; z < W; z++) for (int x = 0; x < W; x++) {
			int i = z * W + x, y = t.ground[i], low = y - 6, dx = 0, dz = 0;
			if (x > 0 && t.ground[i - 1] <= low) { low = t.ground[i - 1] - 1; dx = -1; }
			if (x < W - 1 && t.ground[i + 1] <= low) { low = t.ground[i + 1] - 1; dx = 1; }
			if (z > 0 && t.ground[i - W] <= low) { low = t.ground[i - W] - 1; dx = 0; dz = -1; }
			if (z < W - 1 && t.ground[i + W] <= low) { low = t.ground[i + W] - 1; dx = 0; dz = 1; }
			if (dx == 0 && dz == 0) continue;
			int wx = x0 + (x - 1) * step, wz = z0 + (z - 1) * step;
			if (chunk(wx, wz) == null) continue; // from the seed
			for (int s = 1; s < step; s++) {
				wx += dx;
				wz += dz;
				Chunk c = chunk(wx, wz);
				int j = (wz & 15) * 16 + (wx & 15);
				if (c == null || c.ground[j] * 2 < y + low) break;
				t.sideLook[i] = c.sideLook[j];
				t.sideColor[i] = c.sideColor[j];
			}
		}
	}

	/** Real trees replace the previewed ones chunk by chunk. */
	private void trees(TileData t, int x0, int z0, int size) {
		var out = new Voxels();
		int cx0 = x0 >> 4, cz0 = z0 >> 4, n = (x0 + size - 1 >> 4) - cx0 + 1;
		boolean[] known = new boolean[n * n];
		for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
			int cx = cx0 + x, cz = cz0 + z;
			Chunk c = region(cx >> 5, cz >> 5).chunks[(cz & 31) * 32 + (cx & 31)];
			if (c == null) continue;
			known[z * n + x] = true;
			Flora.copy(c.trees, out, cx * 16 - x0, cz * 16 - z0, size);
		}
		var seed = t.trees;
		int[] kinds = new int[seed.looks.size()];
		for (int i = 0; i < kinds.length; i++) kinds[i] = out.kindOf(seed.looks.getShort(i), seed.tints.getInt(i));
		for (int i = 0; i < seed.size(); i++) {
			int p = seed.pos.getInt(i), x = Voxels.x(p), z = Voxels.z(p);
			if (!known[((z + z0 >> 4) - cz0) * n + (x + x0 >> 4) - cx0]) out.add(x, Voxels.y(p), z, kinds[seed.kind.getShort(i)]);
		}
		if (seed.plants != null) {
			var to = out.plants();
			var from = seed.plants;
			for (int i = 0; i < from.size(); i++) {
				int p = from.pos.getInt(i), x = Voxels.x(p), y = Voxels.y(p), z = Voxels.z(p), wx = x + x0, wz = z + z0;
				Chunk c = chunk(wx, wz);
				// Older files say nothing about plants. Where the ground is still the same they will be as well.
				if (c != null && !c.vines && (from.tints.getInt(from.kind.getShort(i)) & Plants.HANGING) != 0) {
					to.add(x, y, z, to.kindOf(from.looks.getShort(from.kind.getShort(i)), from.tints.getInt(from.kind.getShort(i))));
					continue;
				}
				if (c != null && (c.trees.plants != null || y - c.ground[(wz & 15) * 16 + (wx & 15)] >>> 1 != 0)) continue;
				to.add(x, y, z, to.kindOf(from.looks.getShort(from.kind.getShort(i)), from.tints.getInt(from.kind.getShort(i))));
			}
		}
		if (seed.soil != null) {
			var from = seed.soil;
			for (int i = 0; i < from.size(); i++) {
				int p = from.pos.getInt(i), x = Voxels.x(p), z = Voxels.z(p), k = from.kind.getShort(i);
				if (!known[((z + z0 >> 4) - cz0) * n + (x + x0 >> 4) - cx0]) out.soil().add(x, Voxels.y(p), z, out.soil.kindOf(from.looks.getShort(k), from.tints.getInt(k)));
			}
		}
		t.trees = out;
	}

	private Path file(long k) { return dir.resolve("r." + (int) (k >> 32) + "." + (int) k + ".bin"); }

	private Region load(int rx, int rz) {
		var r = new Region();
		Path f = file(key(rx, rz));
		if (!Files.exists(f)) return r;
		try (var in = new DataInputStream(new BufferedInputStream(new Limited(new GZIPInputStream(Files.newInputStream(f)))))) {
			int magic = in.readInt();
			int version = magic - MAGIC_1 + 1;
			if (version < 1 || magic > MAGIC) return r;
			r.chunks = new Chunk[1024];
			boolean faces3 = version >= 3;
			short[] map = new short[in.readUnsignedShort()];
			for (int i = 0; i < map.length; i++) {
				Block b = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(in.readUTF())).orElse(Blocks.STONE);
				map[i] = Looks.of(b).index();
			}
			short[] sprites = new short[faces3 ? in.readUnsignedShort() : 0];
			for (int i = 0; i < sprites.length; i++) sprites[i] = Looks.sprite(Identifier.parse(in.readUTF()));
			int n = in.readUnsignedShort();
			for (int c = 0; c < n; c++) {
				int slot = in.readUnsignedShort();
				var ch = new Chunk();
				ch.vines = version >= 6;
				if (magic == MAGIC_1) old(in, ch, map);
				else {
					for (short[] a : new short[][]{ch.ground, ch.water, ch.topLook, ch.sideLook}) for (int i = 0; i < 256; i++) a[i] = in.readShort();
					for (int[] a : ch.ints()) for (int i = 0; i < 256; i++) a[i] = in.readInt();
					int[] kinds = new int[in.readUnsignedShort()];
					for (int i = 0; i < kinds.length; i++) kinds[i] = ch.trees.kindOf(map[in.readUnsignedShort()], in.readInt());
					for (int i = count(in.readInt(), MOST_BLOCKS); i > 0; i--) {
						ch.trees.pos.add(in.readInt());
						ch.trees.kind.add((short) kinds[in.readUnsignedShort()]);
					}
					if (faces3) {
						in.readFully(ch.light);
						int faces = count(in.readInt(), Capture.MOST_FACES * 5);
						if (faces % 5 != 0) throw new IOException("half a face");
						if (faces > 0) {
							ch.build = new int[faces];
							for (int i = 0; i < faces; i++) ch.build[i] = i % 5 == 3 ? sprites[in.readInt()] & 0xFFFF : in.readInt();
						}
						if (version >= 6) ch.vines = in.readBoolean();
						if (version >= 7 && in.readBoolean()) {
							ch.under = new short[256];
							for (int i = 0; i < 256; i++) ch.under[i] = in.readShort();
							for (int left = in.readShort(); left > 0; left--) {
								if (ch.deeper == null) ch.deeper = new short[256][];
								short[] more = ch.deeper[in.readUnsignedByte()] = new short[2 * in.readUnsignedByte()];
								for (int i = 0; i < more.length; i++) more[i] = in.readShort();
							}
						}
						if (version >= 5 && in.readBoolean()) {
							int[] plants = new int[in.readUnsignedShort()];
							var to = ch.trees.plants();
							for (int i = 0; i < plants.length; i++) plants[i] = to.kindOf(sprites[in.readUnsignedShort()], in.readInt());
							for (int i = count(in.readInt(), MOST_BLOCKS); i > 0; i--) {
								to.pos.add(in.readInt());
								to.kind.add((short) plants[in.readUnsignedShort()]);
							}
						}
					}
				}
				if (magic == MAGIC_1) System.arraycopy(ch.topLook, 0, ch.sideLook, 0, 256);
				for (short[] a : new short[][]{ch.topLook, ch.sideLook}) for (int i = 0; i < 256; i++) a[i] = map[a[i]];
				if (version < 4) blend(ch);
				r.chunks[slot] = ch;
			}
		} catch (Exception e) {
			SeedHorizon.LOG.warn("Ignoring unreadable LOD region {}", f.getFileName(), e);
		}
		return r;
	}

	/** Ends with an error after far more than a region ever has. */
	private static final class Limited extends java.io.FilterInputStream {
		private long left = MOST_BYTES;

		Limited(java.io.InputStream in) { super(in); }

		private int took(int n) throws IOException {
			if ((left -= n) < 0) throw new IOException("too much");
			return n;
		}

		@Override public int read() throws IOException {
			took(1);
			return super.read();
		}

		@Override public int read(byte[] b, int at, int n) throws IOException { return took(super.read(b, at, n)); }
	}

	/** Until version 0.4.2 water and grass at the edge of a chunk could have the colour of a wrong biome. */
	private static void blend(Chunk ch) {
		for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
			int i = z * 16 + x, j = Math.clamp(z, 4, 11) * 16 + Math.clamp(x, 4, 11);
			if (i == j) continue;
			if (ch.water[i] != NONE && ch.water[j] != NONE) ch.waterColor[i] = ch.waterColor[j];
			if (ch.topLook[i] == ch.topLook[j] && Looks.get(ch.topLook[i]).state().is(Blocks.GRASS_BLOCK)) {
				ch.topColor[i] = ch.topColor[j];
				ch.sideColor[i] = ch.sideColor[j];
			}
		}
	}

	/** Files of version 0.1.0 only knew the top and bottom of each crown. */
	private static void old(DataInputStream in, Chunk ch, short[] map) throws IOException {
		short[] top = new short[256], bottom = new short[256], look = new short[256];
		int[] color = new int[256];
		for (short[] a : new short[][]{ch.ground, ch.water, top, bottom, ch.topLook, look}) for (int i = 0; i < 256; i++) a[i] = in.readShort();
		for (int[] a : new int[][]{ch.topColor, ch.sideColor, color, ch.waterColor}) for (int i = 0; i < 256; i++) a[i] = in.readInt();
		for (int i = 0; i < 256; i++) {
			if (top[i] == NONE) continue;
			int avg = Looks.get(map[look[i]]).topColor(), tint = 0;
			for (int s = 0; s <= 16; s += 8) tint |= Math.min(255, (color[i] >> s & 255) * 255 / Math.max(1, avg >> s & 255)) << s;
			for (int y = bottom[i]; y < top[i]; y++) ch.trees.add(i & 15, y, i >> 4, ch.trees.kindOf(map[look[i]], tint & 0xFCFCFC));
		}
	}

	/** Writes changed regions and drops ones not used for a while. */
	public void save() { save(true); }

	/** write: false if the player does not want anything on disk. It then stays in memory. */
	void save(boolean write) {
		if (write) beams.save();
		regions.forEach((k, r) -> {
			synchronized (r) {
				if (r.dirty) {
					if (!write) return;
					try {
						write(file(k), r);
						r.dirty = false;
					} catch (IOException e) {
						SeedHorizon.LOG.warn("Could not save LOD region", e);
						return;
					}
				}
				if (System.nanoTime() - r.used > 120_000_000_000L) regions.remove(k, r);
			}
		});
	}

	private void write(Path f, Region r) throws IOException {
		Files.createDirectories(dir);
		// A server could send land without end.
		if (Files.getFileStore(dir).getUsableSpace() < 1L << 30) {
			if (!full) SeedHorizon.LOG.warn("Less than 1 GB left on the disk. Explored land is not saved any more");
			full = true;
			return;
		}
		Map<Short, Integer> palette = new LinkedHashMap<>();
		Map<Integer, Integer> sprites = new LinkedHashMap<>();
		List<Integer> slots = new ArrayList<>();
		for (int s = 0; s < 1024; s++) {
			Chunk c = r.chunks[s];
			if (c == null) continue;
			slots.add(s);
			for (int i = 0; i < 256; i++) {
				palette.putIfAbsent(c.topLook[i], palette.size());
				palette.putIfAbsent(c.sideLook[i], palette.size());
			}
			for (short l : c.trees.looks) palette.putIfAbsent(l, palette.size());
			if (c.build != null) for (int i = 3; i < c.build.length; i += 5) sprites.putIfAbsent(c.build[i], sprites.size());
			if (c.trees.plants != null) for (short l : c.trees.plants.looks) sprites.putIfAbsent(l & 0xFFFF, sprites.size());
		}
		Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
		try (var out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp))))) {
			out.writeInt(MAGIC);
			out.writeShort(palette.size());
			for (short l : palette.keySet()) out.writeUTF(BuiltInRegistries.BLOCK.getKey(Looks.get(l).state().getBlock()).toString());
			out.writeShort(sprites.size());
			for (int i : sprites.keySet()) out.writeUTF(Looks.spriteName(i).toString());
			out.writeShort(slots.size());
			for (int s : slots) {
				Chunk c = r.chunks[s];
				out.writeShort(s);
				for (short v : c.ground) out.writeShort(v);
				for (short v : c.water) out.writeShort(v);
				for (short v : c.topLook) out.writeShort(palette.get(v));
				for (short v : c.sideLook) out.writeShort(palette.get(v));
				for (int[] a : c.ints()) for (int v : a) out.writeInt(v);
				out.writeShort(c.trees.looks.size());
				for (int i = 0; i < c.trees.looks.size(); i++) {
					out.writeShort(palette.get(c.trees.looks.getShort(i)));
					out.writeInt(c.trees.tints.getInt(i));
				}
				out.writeInt(c.trees.size());
				for (int i = 0; i < c.trees.size(); i++) {
					out.writeInt(c.trees.pos.getInt(i));
					out.writeShort(c.trees.kind.getShort(i));
				}
				out.write(c.light);
				out.writeInt(c.build == null ? 0 : c.build.length);
				if (c.build != null) for (int i = 0; i < c.build.length; i++) out.writeInt(i % 5 == 3 ? sprites.get(c.build[i]) : c.build[i]);
				var plants = c.trees.plants;
				out.writeBoolean(c.vines);
				out.writeBoolean(c.under != null);
				if (c.under != null) {
					for (short v : c.under) out.writeShort(v);
					int n = 0;
					if (c.deeper != null) for (short[] more : c.deeper) if (more != null) n++;
					out.writeShort(n);
					for (int i = 0; n > 0 && i < 256; i++) if (c.deeper[i] != null) {
						out.writeByte(i);
						out.writeByte(c.deeper[i].length / 2);
						for (short v : c.deeper[i]) out.writeShort(v);
					}
				}
				out.writeBoolean(plants != null);
				if (plants == null) continue;
				out.writeShort(plants.looks.size());
				for (int i = 0; i < plants.looks.size(); i++) {
					out.writeShort(sprites.get(plants.looks.getShort(i) & 0xFFFF));
					out.writeInt(plants.tints.getInt(i));
				}
				out.writeInt(plants.size());
				for (int i = 0; i < plants.size(); i++) {
					out.writeInt(plants.pos.getInt(i));
					out.writeShort(plants.kind.getShort(i));
				}
			}
		}
		try {
			Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
