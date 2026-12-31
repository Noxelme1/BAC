package dev.seedhorizon;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2ShortOpenHashMap;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;

/**
 * Keeps what the seed gives for a tile on disk, as working it out takes a hundred times longer than reading it. What the
 * player has explored is not part of it. One file per dimension that only grows; once it is full it becomes the old one,
 * and the one before is deleted. Thread safe.
 */
final class TileCache implements AutoCloseable {
	private static final int MAGIC = 0x53484C38;
	/** One view with exact blocks around takes about 100 MB. */
	private static final long FULL = 512L << 20, SMALL = 128L << 20;
	/** Below this much free space the files stay small. */
	private static final long SPARE = 20L << 30;
	/** key, size of the data. */
	private static final int HEAD = 12;
	/** Lowest bit of an entry's state: its ground is only the quick one. */
	static final int RUSHED = 1;
	/** The same file must not grow at two ends. */
	private static final Set<Path> OPEN = ConcurrentHashMap.newKeySet();

	record Entry(TileData data, boolean rushed) {}

	/** One file and where in it the tiles are: position << 24 | size. */
	private static final class Part {
		final RandomAccessFile file;
		final Long2LongOpenHashMap index = new Long2LongOpenHashMap();
		long end;

		Part(Path path, long stamp) throws IOException {
			file = new RandomAccessFile(path.toFile(), "rw");
			Path list = list(path);
			byte[] head = new byte[HEAD];
			long length = file.length();
			if (length >= HEAD) {
				file.readFully(head);
				var b = ByteBuffer.wrap(head);
				if (b.getInt() == MAGIC && b.getLong() == stamp) {
					end = HEAD;
					list(list, stamp, length);
					while (end + HEAD <= length) {
						file.seek(end);
						file.readFully(head);
						b = ByteBuffer.wrap(head);
						long key = b.getLong();
						int size = b.getInt();
						// The game may have been killed while writing.
						if (size <= 0 || size >= 1 << 24 || end + HEAD + size > length) break;
						index.put(key, end + HEAD << 24 | size);
						end += HEAD + size;
					}
					return;
				}
			}
			file.setLength(0);
			file.write(ByteBuffer.allocate(HEAD).putInt(MAGIC).putLong(stamp).array());
			end = HEAD;
			Files.deleteIfExists(list);
		}

		private static Path list(Path path) { return path.resolveSibling(path.getFileName() + ".list"); }

		/** Where the tiles are, as left by the last close(). Saves reading through the whole file; what came later is found the slow way. */
		private void list(Path list, long stamp, long length) throws IOException {
			if (!Files.exists(list)) return;
			var b = ByteBuffer.wrap(Files.readAllBytes(list));
			if (b.remaining() < 24 || b.getInt() != MAGIC || b.getLong() != stamp) return;
			long to = b.getLong();
			int n = b.getInt();
			if (to > length || b.remaining() != n * 16L) return;
			index.ensureCapacity(n);
			for (int i = 0; i < n; i++) index.put(b.getLong(), b.getLong());
			end = to;
		}

		void close(Path path, long stamp) throws IOException {
			file.close();
			var b = ByteBuffer.allocate(24 + index.size() * 16).putInt(MAGIC).putLong(stamp).putLong(end).putInt(index.size());
			for (var e : index.long2LongEntrySet()) b.putLong(e.getLongKey()).putLong(e.getLongValue());
			Files.write(list(path), b.array());
		}

		byte[] read(long key) throws IOException {
			long at = index.get(key);
			if (at == 0) return null;
			int size = (int) (at & 0xFFFFFF);
			byte[] data = new byte[HEAD + size];
			file.seek((at >>> 24) - HEAD);
			file.readFully(data);
			var b = ByteBuffer.wrap(data);
			return b.getLong() == key && b.getInt() == size ? Arrays.copyOfRange(data, HEAD, data.length) : null;
		}
	}

	private final Path path, older;
	private final long seed;
	private long stamp, opened, limit;
	private Part now, before;
	private boolean closed;

	TileCache(Path dir, long seed) {
		path = dir.resolve("terrain.bin").toAbsolutePath().normalize();
		older = dir.resolve("terrain-old.bin").toAbsolutePath().normalize();
		this.seed = seed;
		stamp = stamp();
		closed = !OPEN.add(path);
	}

	/** Changes with everything that can change a tile: the game, mods, data packs, resource packs. */
	private long stamp() {
		var s = new StringBuilder().append(seed);
		if (!Config.INSTANCE.waterFeatures) s.append("dry");
		FabricLoader.getInstance().getAllMods().stream().map(m -> m.getMetadata().getId() + m.getMetadata().getVersion().getFriendlyString()).sorted().forEach(s::append);
		var mc = Minecraft.getInstance();
		s.append(mc.getResourcePackRepository().getSelectedIds());
		if (mc.getSingleplayerServer() != null) s.append(mc.getSingleplayerServer().getPackRepository().getSelectedIds());
		else s.append(Rules.serverModded());
		// This goes to disk. Nobody must be able to work the seed out from it, as a server may want to keep that secret.
		try {
			return ByteBuffer.wrap(java.security.MessageDigest.getInstance("SHA-256").digest(s.toString().getBytes(StandardCharsets.UTF_8))).getLong();
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The same for others who keep something that depends on all this. */
	long id() { return stamp; }

	/** Render thread, when everything is built anew. */
	synchronized void check() {
		long s = stamp();
		if (s == stamp) return;
		stamp = s;
		shut();
	}

	private void open() throws IOException {
		if (now != null) return;
		Files.createDirectories(path.getParent());
		limit = Files.getFileStore(path.getParent()).getUsableSpace() < SPARE ? SMALL : FULL;
		now = new Part(path, opened = stamp);
		before = Files.exists(older) ? new Part(older, stamp) : null;
	}

	private void shut() {
		for (Part p : new Part[]{now, before}) if (p != null) try {
			p.close(p == now ? path : older, opened);
		} catch (IOException e) {
			SeedHorizon.LOG.warn("Could not close saved terrain", e);
		}
		now = before = null;
	}

	@Override public synchronized void close() {
		if (closed) return;
		closed = true;
		shut();
		OPEN.remove(path);
	}

	private void failed(Exception e) {
		SeedHorizon.LOG.warn("Terrain is not saved any more", e);
		close();
	}

	/** Trees, caves and the way trees are placed can be switched. */
	private static long key(int level, int tx, int tz) {
		var c = Config.INSTANCE;
		// Five bits for the level: there are 22, and with four the biggest tiles came back as small ones around the middle of the world.
		return (long) level << 58 | (long) ((c.trees ? 1 : 0) | (c.caves ? 2 : 0) | (c.fixedTrees ? 4 : 0) | (c.structures ? 8 : 0)) << 54 | (tx & 0x7FFFFFFL) << 27 | tz & 0x7FFFFFFL;
	}

	/** Null if there is none. exact: the quick ground will not do. */
	Entry load(int level, int tx, int tz, boolean exact) {
		byte[] packed;
		synchronized (this) {
			if (closed) return null;
			try {
				open();
				packed = now.read(key(level, tx, tz));
				if (packed == null && before != null) packed = before.read(key(level, tx, tz));
			} catch (IOException e) {
				failed(e);
				return null;
			}
		}
		if (packed == null || exact && (packed[0] & RUSHED) != 0) return null;
		var in = new Inflater();
		try {
			int size = ByteBuffer.wrap(packed).getInt(1);
			// Nothing gets more than about a thousand times smaller.
			if (size < 0 || size > packed.length * 1100L) return null;
			byte[] raw = new byte[size];
			in.setInput(packed, 5, packed.length - 5);
			for (int n = 0; n < raw.length; ) {
				int k = in.inflate(raw, n, raw.length - n);
				if (k == 0) return null;
				n += k;
			}
			return new Entry(read(ByteBuffer.wrap(raw)), (packed[0] & RUSHED) != 0);
		} catch (Exception e) {
			SeedHorizon.LOG.warn("Ignoring unreadable saved terrain", e);
			return null;
		} finally {
			in.end();
		}
	}

	/** Whether there is one, or no use in making one. */
	synchronized boolean has(int level, int tx, int tz) {
		if (closed) return true;
		try {
			open();
		} catch (IOException e) {
			failed(e);
			return true;
		}
		long key = key(level, tx, tz);
		return now.index.containsKey(key) || before != null && before.index.containsKey(key);
	}

	/** raw: from write(). */
	void save(int level, int tx, int tz, byte[] raw, boolean rushed) {
		long key = key(level, tx, tz);
		byte[] packed = new byte[raw.length + raw.length / 100 + 64];
		var out = new Deflater(Deflater.BEST_SPEED);
		int size = HEAD + 5;
		out.setInput(raw);
		out.finish();
		while (!out.finished()) {
			if (size == packed.length) packed = Arrays.copyOf(packed, size * 2);
			size += out.deflate(packed, size, packed.length - size);
		}
		out.end();
		ByteBuffer.wrap(packed).putLong(key).putInt(size - HEAD).put((byte) (rushed ? RUSHED : 0)).putInt(raw.length);
		if (size - HEAD >= 1 << 24) return;
		synchronized (this) {
			if (closed) return;
			try {
				open();
				if (now.end > limit) {
					shut();
					Files.move(path, older, StandardCopyOption.REPLACE_EXISTING);
					Files.move(Part.list(path), Part.list(older), StandardCopyOption.REPLACE_EXISTING);
					open();
				}
				now.file.seek(now.end);
				now.file.write(packed, 0, size);
				now.index.put(key, now.end + HEAD << 24 | size - HEAD);
				now.end += size;
			} catch (IOException e) {
				failed(e);
			}
		}
	}

	/** Numbers of looks differ from start to start, names do not. */
	private static final class Palette {
		final Short2ShortOpenHashMap ids = new Short2ShortOpenHashMap();
		final ShortArrayList looks = new ShortArrayList();

		short of(short look) {
			short i = ids.getOrDefault(look, (short) -1);
			if (i >= 0) return i;
			ids.put(look, i = (short) looks.size());
			looks.add(look);
			return i;
		}
	}

	static byte[] write(TileData d) {
		int cells = d.ground.length, spans = 0, trees = d.trees.size(), kinds = d.trees.looks.size();
		if (d.hollow != null) for (int[] c : d.hollow) if (c != null) spans += c.length;
		int over = 0;
		if (d.beyond != null) {
			over = 8 + d.beyond.ground().size() * 6;
			for (int[] c : d.beyond.columns().values()) over += 8 + c.length * 4;
		}
		int faces = 0;
		for (var h : d.builds) faces += h.faces().length + 3;
		var plants = d.trees.plants;
		int grown = plants == null ? 0 : plants.size();
		var soil = d.trees.soil;
		var b = ByteBuffer.allocate(80 + (soil == null ? 0 : soil.size() * 6 + soil.looks.size() * 6) + over + grown * 6 + (plants == null ? 0 : plants.looks.size() * 8) + faces * 4 + cells * 34 + trees * 6 + kinds * 6 + (d.bands == null ? 0 : d.bands.length * 2) + (d.hollow == null ? 0 : cells * 2 + spans * 4) + (d.under == null ? 0 : cells * 2 + 4 + d.deeper.values().stream().mapToInt(c -> 8 + c.length * 2).sum()));
		var p = new Palette();
		// Differences to the neighbour pack better.
		for (short[] a : new short[][]{d.ground, d.water}) {
			short last = 0;
			for (short v : a) {
				b.putShort((short) (v - last));
				last = v;
			}
		}
		for (int[] a : new int[][]{d.topColor, d.sideColor, d.waterColor}) for (int v : a) b.putInt(v);
		for (short[] a : new short[][]{d.topLook, d.sideLook}) for (short v : a) b.putShort(p.of(v));
		b.putInt(d.bands == null ? 0 : d.bands.length).putInt(d.bandsY);
		if (d.bands != null) for (short v : d.bands) b.putShort(p.of(v));
		b.putInt(kinds).putInt(trees);
		for (int i = 0; i < kinds; i++) b.putShort(p.of(d.trees.looks.getShort(i))).putInt(d.trees.tints.getInt(i));
		for (int i = 0; i < trees; i++) b.putInt(d.trees.pos.getInt(i));
		for (int i = 0; i < trees; i++) b.putShort(d.trees.kind.getShort(i));
		b.put((byte) ((d.crown != null ? 1 : 0) | (d.hollow != null ? 2 : 0) | (d.light != null ? 4 : 0) | (d.beyond != null ? 8 : 0) | (d.under != null ? 16 : 0)));
		if (d.under != null) {
			short last = 0;
			for (short v : d.under) {
				b.putShort((short) (v - last));
				last = v;
			}
			b.putInt(d.deeper.size());
			for (var e : d.deeper.int2ObjectEntrySet()) {
				b.putInt(e.getIntKey()).putInt(e.getValue().length);
				for (short v : e.getValue()) b.putShort(v);
			}
		}
		if (d.crown != null) {
			for (int v : d.crown) b.putInt(v);
			for (int v : d.crownMore) b.putInt(v);
			for (int v : d.crownTint) b.putInt(v);
			for (short v : d.crownLook) b.putShort(p.of(v));
		}
		if (d.hollow != null) for (int[] c : d.hollow) {
			b.putShort((short) (c == null ? -1 : c.length));
			if (c != null) for (int v : c) b.putInt((v & 0xFFFF) == 0 ? v : v & 0xFFFF0000 | p.of((short) ((v & 0xFFFF) - 1)) + 1);
		}
		if (d.light != null) b.put(d.light);
		if (d.beyond != null) {
			b.putInt(d.beyond.columns().size());
			for (var e : d.beyond.columns().int2ObjectEntrySet()) {
				b.putInt(e.getIntKey()).putInt(e.getValue().length);
				for (int v : e.getValue()) b.putInt((v & 0xFFFF) == 0 ? v : v & 0xFFFF0000 | p.of((short) ((v & 0xFFFF) - 1)) + 1);
			}
			b.putInt(d.beyond.ground().size());
			for (var e : d.beyond.ground().int2IntEntrySet()) b.putInt(e.getIntKey()).putShort((short) e.getIntValue());
		}
		var sprites = new it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap();
		b.putInt(d.builds.size());
		for (var h : d.builds) {
			int[] f = h.faces();
			b.putInt(f.length).putInt(h.x()).putInt(h.z());
			for (int i = 0; i < f.length; i++) {
				if (i % 5 == 3) sprites.putIfAbsent(f[i], sprites.size());
				b.putInt(i % 5 == 3 ? sprites.get(f[i]) : f[i]);
			}
		}
		b.putInt(plants == null ? 0 : plants.looks.size()).putInt(grown);
		if (plants != null) {
			for (int i = 0; i < plants.looks.size(); i++) {
				int s = plants.looks.getShort(i) & 0xFFFF;
				sprites.putIfAbsent(s, sprites.size());
				b.putInt(sprites.get(s)).putInt(plants.tints.getInt(i));
			}
			for (int i = 0; i < grown; i++) b.putInt(plants.pos.getInt(i));
			for (int i = 0; i < grown; i++) b.putShort(plants.kind.getShort(i));
		}
		b.putInt(soil == null ? 0 : soil.looks.size()).putInt(soil == null ? 0 : soil.size());
		if (soil != null) {
			for (int i = 0; i < soil.looks.size(); i++) b.putShort(p.of(soil.looks.getShort(i))).putInt(soil.tints.getInt(i));
			for (int i = 0; i < soil.size(); i++) b.putInt(soil.pos.getInt(i)).putShort(soil.kind.getShort(i));
		}
		var pictures = new StringBuilder();
		for (int s : sprites.keySet()) pictures.append(Looks.spriteName(s)).append('\n');
		byte[] more = pictures.toString().getBytes(StandardCharsets.UTF_8);
		var names = new StringBuilder();
		for (short l : p.looks) names.append(BuiltInRegistries.BLOCK.getKey(Looks.get(l).state().getBlock())).append('\n');
		byte[] text = names.toString().getBytes(StandardCharsets.UTF_8);
		return ByteBuffer.allocate(8 + text.length + more.length + b.position()).putInt(text.length).put(text).putInt(more.length).put(more).put(b.flip()).array();
	}

	/** How many follow. each: bytes of one. */
	private static int count(ByteBuffer b, int each) {
		int n = b.getInt();
		if (n < 0 || n > b.remaining() / each) throw new IllegalArgumentException("impossible number " + n);
		return n;
	}

	private static TileData read(ByteBuffer b) {
		byte[] text = new byte[count(b, 1)];
		b.get(text);
		String[] names = new String(text, StandardCharsets.UTF_8).split("\n");
		short[] p = new short[names.length];
		for (int i = 0; i < p.length; i++) {
			Block block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(names[i]));
			p[i] = Looks.of(block).index();
		}
		text = new byte[count(b, 1)];
		b.get(text);
		String[] pictures = text.length == 0 ? new String[0] : new String(text, StandardCharsets.UTF_8).split("\n");
		int[] sprites = new int[pictures.length];
		for (int i = 0; i < sprites.length; i++) sprites[i] = Looks.sprite(Identifier.parse(pictures[i])) & 0xFFFF;
		var d = new TileData();
		for (short[] a : new short[][]{d.ground, d.water}) {
			short last = 0;
			for (int i = 0; i < a.length; i++) a[i] = last += b.getShort();
		}
		for (int[] a : new int[][]{d.topColor, d.sideColor, d.waterColor}) for (int i = 0; i < a.length; i++) a[i] = b.getInt();
		for (short[] a : new short[][]{d.topLook, d.sideLook}) for (int i = 0; i < a.length; i++) a[i] = p[b.getShort()];
		int bands = count(b, 2);
		d.bandsY = b.getInt();
		if (bands > 0) {
			d.bands = new short[bands];
			for (int i = 0; i < bands; i++) d.bands[i] = p[b.getShort()];
		}
		int kinds = b.getInt(), trees = count(b, 6);
		for (int i = 0; i < kinds; i++) {
			d.trees.looks.add(p[b.getShort()]);
			d.trees.tints.add(b.getInt());
		}
		d.trees.pos.ensureCapacity(trees);
		d.trees.kind.ensureCapacity(trees);
		for (int i = 0; i < trees; i++) d.trees.pos.add(b.getInt());
		for (int i = 0; i < trees; i++) d.trees.kind.add(b.getShort());
		int has = b.get(), cells = d.ground.length;
		if ((has & 16) != 0) {
			d.under = new short[cells];
			short last = 0;
			for (int i = 0; i < cells; i++) d.under[i] = last += b.getShort();
			for (int n = b.getInt(); n > 0; n--) {
				int i = b.getInt();
				short[] c = new short[count(b, 2)];
				for (int k = 0; k < c.length; k++) c[k] = b.getShort();
				d.deeper.put(i, c);
			}
		}
		if ((has & 1) != 0) {
			d.crown = new int[cells];
			d.crownMore = new int[cells];
			d.crownTint = new int[cells];
			d.crownLook = new short[cells];
			for (int i = 0; i < cells; i++) d.crown[i] = b.getInt();
			for (int i = 0; i < cells; i++) d.crownMore[i] = b.getInt();
			for (int i = 0; i < cells; i++) d.crownTint[i] = b.getInt();
			for (int i = 0; i < cells; i++) d.crownLook[i] = p[b.getShort()];
		}
		if ((has & 2) != 0) {
			d.hollow = new int[cells][];
			for (int i = 0; i < cells; i++) {
				int n = b.getShort();
				if (n < 0) continue;
				int[] c = d.hollow[i] = new int[n];
				for (int k = 0; k < n; k++) {
					int v = b.getInt();
					c[k] = (v & 0xFFFF) == 0 ? v : v & 0xFFFF0000 | p[(v & 0xFFFF) - 1] + 1;
				}
			}
		}
		if ((has & 4) != 0) b.get(d.light = new byte[cells]);
		if ((has & 8) != 0) {
			d.beyond = new TileData.Beyond();
			for (int n = b.getInt(); n > 0; n--) {
				int key = b.getInt();
				int[] c = new int[count(b, 4)];
				for (int k = 0; k < c.length; k++) {
					int v = b.getInt();
					c[k] = (v & 0xFFFF) == 0 ? v : v & 0xFFFF0000 | p[(v & 0xFFFF) - 1] + 1;
				}
				d.beyond.columns().put(key, c);
			}
			for (int n = b.getInt(); n > 0; n--) d.beyond.ground().put(b.getInt(), b.getShort());
		}
		for (int n = b.getInt(); n > 0; n--) {
			int[] f = new int[count(b, 4)];
			int x = b.getInt(), z = b.getInt();
			for (int i = 0; i < f.length; i++) f[i] = i % 5 == 3 ? sprites[b.getInt()] : b.getInt();
			d.builds.add(new TileData.Built(f, x, z));
		}
		int sorts = b.getInt(), plants = count(b, 6);
		// There may be sorts without a single plant.
		if (sorts > 0) {
			var to = d.trees.plants();
			for (int i = 0; i < sorts; i++) {
				to.looks.add((short) sprites[b.getInt()]);
				to.tints.add(b.getInt());
			}
			to.pos.ensureCapacity(plants);
			to.kind.ensureCapacity(plants);
			for (int i = 0; i < plants; i++) to.pos.add(b.getInt());
			for (int i = 0; i < plants; i++) to.kind.add(b.getShort());
		}
		sorts = b.getInt();
		int patches = count(b, 6);
		if (sorts > 0) {
			var to = d.trees.soil();
			for (int i = 0; i < sorts; i++) {
				to.looks.add(p[b.getShort()]);
				to.tints.add(b.getInt());
			}
			for (int i = 0; i < patches; i++) {
				to.pos.add(b.getInt());
				to.kind.add(b.getShort());
			}
		}
		return d;
	}
}
