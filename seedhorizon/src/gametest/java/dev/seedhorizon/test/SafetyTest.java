package dev.seedhorizon.test;

import dev.seedhorizon.Explored;
import dev.seedhorizon.TileData;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

/** Broken and made-up files, names and chunks must not take the game down, and seeds stay out of the log. */
final class SafetyTest {
	private interface Writer { void to(DataOutputStream o) throws IOException; }

	static void run() {
		try {
			file("faces without end", o -> {
				head(o, 0);
				o.writeInt(0);
				o.write(new byte[256]);
				o.writeInt(Integer.MAX_VALUE);
				zeros(o, 1L << 20);
			});
			file("negative faces", o -> {
				head(o, 0);
				o.writeInt(0);
				o.write(new byte[256]);
				o.writeInt(-5);
			});
			file("trees without end", o -> {
				head(o, 1);
				o.writeInt(Integer.MAX_VALUE);
				zeros(o, 3L << 30);
			});
			file("cut off", o -> o.writeInt(0x53485A36));
			names();
			tiles();
			faces();
			queue();
		} catch (ReflectiveOperationException | IOException | InterruptedException e) {
			throw new AssertionError(e);
		}
	}

	private static void head(DataOutputStream o, int kinds) throws IOException {
		o.writeInt(0x53485A36);
		o.writeShort(1);
		o.writeUTF("minecraft:stone");
		o.writeShort(0);
		o.writeShort(1);
		o.writeShort(0);
		o.write(new byte[256 * 8 + 256 * 12]);
		o.writeShort(kinds);
		for (int i = 0; i < kinds; i++) o.write(new byte[6]);
	}

	private static void zeros(DataOutputStream o, long n) throws IOException { for (byte[] b = new byte[1 << 20]; n > 0; n -= b.length) o.write(b); }

	private static void file(String what, Writer w) throws IOException {
		Path dir = Files.createTempDirectory("lodtest-safety"), f = dir.resolve("r.0.0.bin");
		try (var o = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(f)))) { w.to(o); }
		long t = System.nanoTime(), size = Files.size(f);
		boolean any = new Explored(dir).apply(new TileData(), 0, 0, 1);
		System.out.printf("LODTEST safety file %s, %d KB: any land %s, %.0f ms%n", what, size >> 10, any, (System.nanoTime() - t) / 1e6);
		Files.delete(f);
		Files.delete(dir);
	}

	private static Method method(String type, String name, Class<?>... of) throws ReflectiveOperationException {
		var m = Class.forName("dev.seedhorizon." + type).getDeclaredMethod(name, of);
		m.setAccessible(true);
		return m;
	}

	private static void names() throws ReflectiveOperationException {
		var m = method("Explored", "fileName", String.class);
		for (String s : new String[]{"..", ".", "", "CON", "nul.txt", "com1", "a/../../b", "..\\..\\x", "server_mc.example.org", "World 1", "minecraft:overworld", "end. "}) {
			String n = (String) m.invoke(null, s);
			boolean bad = n.isEmpty() || n.contains("/") || n.contains("\\") || n.contains(":") || n.matches("[.]*") || n.matches("(?i)(con|nul|com1)([.].*)?") || !Path.of("x").resolve(n).normalize().startsWith("x") || Path.of("x").resolve(n).normalize().equals(Path.of("x"));
			System.out.println("LODTEST safety name " + s + " -> " + n);
			if (bad) throw new AssertionError("name " + s);
		}
		if (!m.invoke(null, "server_mc.example.org").equals("server_mc.example.org") || !m.invoke(null, "World 1").equals("World 1")) throw new AssertionError("ordinary names must stay");
	}

	private static void tiles() throws ReflectiveOperationException {
		var write = method("TileCache", "write", TileData.class);
		var read = method("TileCache", "read", ByteBuffer.class);
		byte[] good = (byte[]) write.invoke(null, new TileData());
		read.invoke(null, ByteBuffer.wrap(good));
		// Sorts of plants without a plant, with patches of ground behind them.
		var odd = new TileData();
		var plants = (dev.seedhorizon.Voxels) method("Voxels", "plants").invoke(odd.trees);
		var soil = (dev.seedhorizon.Voxels) method("Voxels", "soil").invoke(odd.trees);
		plants.looks.add((short) 0);
		plants.tints.add(7);
		soil.looks.add((short) 0);
		soil.tints.add(9);
		for (int i = 0; i < 3; i++) {
			soil.pos.add(i + 5);
			soil.kind.add((short) 0);
		}
		byte[] first = (byte[]) write.invoke(null, odd);
		if (!java.util.Arrays.equals(first, (byte[]) write.invoke(null, read.invoke(null, ByteBuffer.wrap(first))))) throw new AssertionError("saved terrain reads differently from how it was written");
		var r = new Random(5);
		int refused = 0, taken = 0;
		for (int i = 0; i < 1500; i++) {
			byte[] b = good.clone();
			// Numbers of things stand at the beginning and the end.
			for (int k = 0; k < 1 + i % 4; k++) ByteBuffer.wrap(b).putInt(r.nextBoolean() ? r.nextInt(64) : b.length - 4 - r.nextInt(Math.min(b.length - 4, 200)), r.nextInt());
			try {
				read.invoke(null, ByteBuffer.wrap(b));
				taken++;
			} catch (InvocationTargetException e) {
				if (!(e.getCause() instanceof Exception)) throw new AssertionError("tile " + i, e.getCause());
				refused++;
			}
		}
		System.out.println("LODTEST safety broken tiles: " + refused + " refused, " + taken + " harmless");
	}

	private static void faces() throws ReflectiveOperationException {
		var list = new it.unimi.dsi.fastutil.ints.IntArrayList();
		var add = method("Capture", "add", it.unimi.dsi.fastutil.ints.IntArrayList.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, short.class, int.class);
		for (int i = 0; i < 300_000; i++) add.invoke(null, list, 0, 0, 0, 0, 16, 16, 16, 0, 0, (short) 0, 0);
		System.out.println("LODTEST safety faces of an endless chunk: " + list.size() / 5);
		if (list.size() > 500_000) throw new AssertionError("faces");
	}

	private static void queue() throws InterruptedException {
		var done = new java.util.concurrent.CountDownLatch(1);
		var q = new kaptainwutax.seedcrackerX.finder.BlockUpdateQueue();
		q.add(new java.util.ArrayList<>(java.util.List.of(net.minecraft.core.BlockPos.ZERO)), net.minecraft.core.BlockPos.ZERO, new Thread(done::countDown));
		boolean ran = done.await(5, java.util.concurrent.TimeUnit.SECONDS);
		System.out.println("LODTEST safety dungeon is looked at without asking the server: " + ran);
		if (!ran) throw new AssertionError("dungeon");
	}

	static void log(long seed) {
		int lines = 0, bad = 0, hidden = 0;
		try {
			for (String l : new String(Files.readAllBytes(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("logs/latest.log")), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
				lines++;
				if (l.contains("<seed>")) hidden++;
				if (l.contains(Long.toString(seed)) && !l.contains("LODTEST")) {
					bad++;
					System.out.println("LODTEST safety in the log: " + l.replace(Long.toString(seed), "SEED").trim());
				}
			}
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		System.out.println("LODTEST safety log: " + lines + " lines, " + bad + " with the seed, " + hidden + " with it taken out");
		if (bad > 0 || hidden == 0) throw new AssertionError("seed in the log");
	}
}
