package dev.seedhorizon.compat;

import dev.seedhorizon.SeedHorizon;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;

/**
 * Iris translates the text of a whole shader pack each time it is loaded, which takes seconds for every dimension. The same text and settings always give
 * the same result, so results are kept on the disk. A changed pack, option, mod or graphics system leads to other names of the files, never to wrong results.
 */
public final class ShaderCache {
	/** Test runs begin with an empty game folder. */
	private static final Path DIR = System.getProperty("lodtest.cache") != null ? Path.of(System.getProperty("lodtest.cache")) : FabricLoader.getInstance().getGameDir().resolve("cache").resolve("seedhorizon-shaders");
	private static final int MOST = 6000;
	private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
		var t = new Thread(r, "SeedHorizon shader cache");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});
	private static final byte[] MODS = mods();
	private static boolean pruned, complained;
	public static final java.util.concurrent.atomic.AtomicInteger HITS = new java.util.concurrent.atomic.AtomicInteger(), MISSES = new java.util.concurrent.atomic.AtomicInteger();

	/** Other mods may change what Iris does. */
	private static byte[] mods() {
		var all = FabricLoader.getInstance().getAllMods().stream().map(m -> m.getMetadata().getId() + " " + m.getMetadata().getVersion().getFriendlyString()).sorted().toList();
		return digest(String.join("\n", all).getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	/** What is known for a question, or null. Both are plain data. */
	public static Object find(String kind, Object question) {
		try {
			var b = read(name(kind, question));
			return b == null ? null : in(new DataInputStream(new ByteArrayInputStream(b)));
		} catch (IOException | ReflectiveOperationException | RuntimeException e) {
			if (!complained) SeedHorizon.LOG.warn("Shaders not usable from the cache", e);
			complained = true;
			return null;
		}
	}

	public static void keep(String kind, Object question, Object answer) {
		try {
			var b = new ByteArrayOutputStream();
			out(new DataOutputStream(b), answer, false);
			write(name(kind, question), b.toByteArray());
		} catch (IOException | ReflectiveOperationException | RuntimeException e) {
			if (!complained) SeedHorizon.LOG.warn("Shaders cannot be kept", e);
			complained = true;
		}
	}

	public static byte[] findBytes(String kind, Object question) {
		try {
			return read(name(kind, question));
		} catch (IOException | ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	public static void keepBytes(String kind, Object question, byte[] answer) {
		try {
			write(name(kind, question), answer);
		} catch (IOException | ReflectiveOperationException | RuntimeException e) {
			if (!complained) SeedHorizon.LOG.warn("Shaders cannot be kept", e);
			complained = true;
		}
	}

	private static String name(String kind, Object question) throws IOException, ReflectiveOperationException {
		var b = new ByteArrayOutputStream();
		var o = new DataOutputStream(b);
		o.writeUTF(kind);
		o.writeUTF(SeedHorizon.backend());
		o.writeBoolean(Iris.getIrisConfig() != null && Iris.getIrisConfig().areDebugOptionsEnabled());
		o.write(MODS);
		out(o, question, true);
		return HexFormat.of().formatHex(digest(b.toByteArray()), 0, 20);
	}

	private static byte[] digest(byte[] b) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(b);
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Records never change, and the big ones are part of nearly every question. Only used for questions. */
	private static final Map<Record, byte[]> SHORT = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

	/** Files read ahead, and the names asked for since the last note. */
	private static final Map<String, byte[]> AHEAD = new java.util.concurrent.ConcurrentHashMap<>();
	private static final Set<String> ASKED = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static volatile boolean noting;

	/** Reads what was needed the last time for this, best on another thread. */
	public static void ahead(String what) {
		if (find("list", what) instanceof List<?> l) for (var n : l) try {
			var b = load((String) n);
			if (b != null) AHEAD.put((String) n, b);
		} catch (IOException | RuntimeException e) {
			SeedHorizon.LOG.debug("Shader not read ahead", e);
		}
	}

	public static void note() {
		ASKED.clear();
		noting = true;
	}

	public static void noted(String what) {
		noting = false;
		keep("list", what, new ArrayList<>(ASKED));
		ASKED.clear();
		AHEAD.clear();
	}

	private static byte[] read(String name) throws IOException {
		if (noting) ASKED.add(name);
		var b = AHEAD.get(name);
		if (b != null) {
			HITS.incrementAndGet();
			return b;
		}
		return load(name);
	}

	private static byte[] load(String name) throws IOException {
		var f = DIR.resolve(name);
		if (!Files.exists(f)) {
			MISSES.incrementAndGet();
			return null;
		}
		HITS.incrementAndGet();
		byte[] all;
		try (var in = new InflaterInputStream(new ByteArrayInputStream(Files.readAllBytes(f)))) {
			all = in.readAllBytes();
		}
		int n = all.length - 4;
		if (n < 0 || new DataInputStream(new ByteArrayInputStream(all, n, 4)).readInt() != Arrays.hashCode(Arrays.copyOf(all, n))) return null;
		return Arrays.copyOf(all, n);
	}

	private static void write(String name, byte[] content) {
		WRITER.execute(() -> {
			try {
				Files.createDirectories(DIR);
				if (!pruned) prune();
				pruned = true;
				var t = DIR.resolve(name + ".tmp");
				try (var o = new DataOutputStream(new DeflaterOutputStream(Files.newOutputStream(t), new Deflater(Deflater.BEST_SPEED)))) {
					o.write(content);
					o.writeInt(Arrays.hashCode(content));
				}
				Files.move(t, DIR.resolve(name), StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException e) {
				SeedHorizon.LOG.debug("Shader not written", e);
			}
		});
	}

	/** Keeps the newest files only. */
	private static void prune() throws IOException {
		List<Path> all;
		try (var s = Files.list(DIR)) {
			all = new ArrayList<>(s.toList());
		}
		if (all.size() < MOST) return;
		var age = new java.util.HashMap<Path, FileTime>();
		for (var p : all) age.put(p, Files.getLastModifiedTime(p));
		all.sort(Comparator.comparing(age::get));
		for (var p : all.subList(0, all.size() - MOST / 2)) Files.deleteIfExists(p);
	}

	/** question: also takes ordinary objects, and puts whatever has no order in one. */
	private static void out(DataOutputStream o, Object v, boolean question) throws IOException, ReflectiveOperationException {
		switch (v) {
			case null -> o.writeByte(0);
			case String s -> {
				var b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
				o.writeByte(1);
				o.writeInt(b.length);
				o.write(b);
			}
			case Integer i -> {
				o.writeByte(2);
				o.writeInt(i);
			}
			case Boolean b -> {
				o.writeByte(3);
				o.writeBoolean(b);
			}
			case Float f -> {
				o.writeByte(4);
				o.writeFloat(f);
			}
			case Long l -> {
				o.writeByte(5);
				o.writeLong(l);
			}
			case Enum<?> e -> {
				o.writeByte(6);
				o.writeUTF(e.getDeclaringClass().getName());
				o.writeUTF(e.name());
			}
			case BitSet b -> {
				var a = b.toLongArray();
				o.writeByte(7);
				o.writeInt(a.length);
				for (long l : a) o.writeLong(l);
			}
			case Map<?, ?> m -> {
				o.writeByte(8);
				o.writeInt(m.size());
				var parts = new ArrayList<byte[]>();
				for (var e : m.entrySet()) {
					var b = new ByteArrayOutputStream();
					out(new DataOutputStream(b), e.getKey(), question);
					out(new DataOutputStream(b), e.getValue(), question);
					parts.add(b.toByteArray());
				}
				if (question) parts.sort(Arrays::compare);
				for (var b : parts) o.write(b);
			}
			case Collection<?> c -> {
				if (!(c instanceof List) && !(c instanceof Set)) throw new IllegalArgumentException(c.getClass().getName());
				o.writeByte(c instanceof Set ? 9 : 10);
				o.writeInt(c.size());
				var parts = new ArrayList<byte[]>();
				for (var e : c) {
					var b = new ByteArrayOutputStream();
					out(new DataOutputStream(b), e, question);
					parts.add(b.toByteArray());
				}
				if (question && c instanceof Set) parts.sort(Arrays::compare);
				for (var b : parts) o.write(b);
			}
			case Record r when question && !SHORT.containsKey(r) -> {
				var b = new ByteArrayOutputStream();
				var p = new DataOutputStream(b);
				p.writeUTF(r.getClass().getName());
				for (var c : r.getClass().getRecordComponents()) {
					var a = c.getAccessor();
					a.setAccessible(true);
					out(p, a.invoke(r), true);
				}
				var d = digest(b.toByteArray());
				if (SHORT.size() > 20_000) SHORT.clear();
				SHORT.put(r, d);
				o.writeByte(13);
				o.write(d);
			}
			case Record r when question -> {
				var d = SHORT.get(r);
				if (d == null) {
					out(o, r, true);
					return;
				}
				o.writeByte(13);
				o.write(d);
			}
			case Record r -> {
				o.writeByte(11);
				o.writeUTF(r.getClass().getName());
				for (var c : r.getClass().getRecordComponents()) {
					var a = c.getAccessor();
					a.setAccessible(true);
					out(o, a.invoke(r), false);
				}
			}
			default -> {
				if (!question || !v.getClass().getName().startsWith("net.irisshaders.") && !v.getClass().getName().startsWith("com.mojang.renderpearl.api.vertex.") && !v.getClass().getName().startsWith("com.mojang.blaze3d.vertex.VertexFormat")) throw new IllegalArgumentException(v.getClass().getName());
				o.writeByte(12);
				o.writeUTF(v.getClass().getName());
				for (Class<?> k = v.getClass(); k != Object.class; k = k.getSuperclass()) for (var f : k.getDeclaredFields()) {
					// Notes Iris makes there while it works.
					if (Modifier.isStatic(f.getModifiers()) || k == Parameters.class && (f.getName().equals("name") || f.getName().equals("type"))) continue;
					f.setAccessible(true);
					o.writeUTF(f.getName());
					out(o, f.get(v), true);
				}
			}
		}
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static Object in(DataInputStream d) throws IOException, ReflectiveOperationException {
		int type = d.readByte();
		switch (type) {
			case 0: return null;
			case 1: return new String(d.readNBytes(d.readInt()), java.nio.charset.StandardCharsets.UTF_8);
			case 2: return d.readInt();
			case 3: return d.readBoolean();
			case 4: return d.readFloat();
			case 5: return d.readLong();
			case 6: return Enum.valueOf((Class<Enum>) of(d.readUTF()).asSubclass(Enum.class), d.readUTF());
			case 7: {
				int n = d.readInt();
				if (n < 0 || n > d.available() / 8) throw new IOException("too long");
				var a = new long[n];
				for (int i = 0; i < a.length; i++) a[i] = d.readLong();
				return BitSet.valueOf(a);
			}
			case 8: {
				var m = new LinkedHashMap<Object, Object>();
				for (int n = d.readInt(); n > 0; n--) m.put(in(d), in(d));
				if (!m.isEmpty() && m.keySet().stream().allMatch(k -> k instanceof Enum)) return new EnumMap((Map) m);
				return m;
			}
			case 9, 10: {
				Collection<Object> c = type == 9 ? new LinkedHashSet<>() : new ArrayList<>();
				for (int n = d.readInt(); n > 0; n--) c.add(in(d));
				return c;
			}
			case 11: {
				var k = of(d.readUTF());
				if (!k.isRecord()) throw new IOException("not data: " + k.getName());
				var parts = k.getRecordComponents();
				var values = new Object[parts.length];
				for (int i = 0; i < values.length; i++) values[i] = in(d);
				var c = k.getDeclaredConstructor(Arrays.stream(parts).map(RecordComponent::getType).toArray(Class[]::new));
				c.setAccessible(true);
				return c.newInstance(values);
			}
			default: throw new IOException("unknown kind " + type);
		}
	}

	/** Only the data classes of Iris and the game are ever written. */
	private static Class<?> of(String name) throws ClassNotFoundException {
		if (!name.startsWith("net.irisshaders.") && !name.startsWith("com.mojang.")) throw new ClassNotFoundException(name);
		// Not started before it is clear that it is one of them.
		return Class.forName(name, false, ShaderCache.class.getClassLoader());
	}
}
