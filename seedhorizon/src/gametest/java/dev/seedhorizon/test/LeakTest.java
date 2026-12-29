package dev.seedhorizon.test;

import dev.seedhorizon.LodManager;
import dev.seedhorizon.PortalRenderer;
import dev.seedhorizon.SeedHorizon;
import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.system.MemoryUtil;

/** Enters a world, goes through a portal and back and leaves, again and again: what stays behind? */
final class LeakTest {
	private static final Map<String, WeakReference<Object>> SEEN = new LinkedHashMap<>();

	private static String round(int i) { return String.valueOf(i); }

	private static void watch(String name, Object o) { if (o != null) SEEN.put(name, new WeakReference<>(o)); }

	/** Live bytes by class. */
	private static Map<String, Long> classes() {
		var out = new java.util.HashMap<String, Long>();
		try {
			var text = (String) java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
				new Object[]{new String[0]}, new String[]{String[].class.getName()});
			for (var l : text.split("\n")) {
				var p = l.trim().split("\\s+");
				if (p.length >= 4 && p[0].endsWith(":")) out.merge(p[3], Long.parseLong(p[2]), Long::sum);
			}
		} catch (javax.management.JMException e) {
			throw new IllegalStateException(e);
		}
		return out;
	}

	private static void grown(String what, Map<String, Long> a, Map<String, Long> b) {
		var out = new StringBuilder();
		b.entrySet().stream().map(e -> Map.entry(e.getKey(), e.getValue() - a.getOrDefault(e.getKey(), 0L))).sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(9)
			.forEach(e -> out.append(' ').append(e.getValue() >> 10).append(" KB ").append(e.getKey()).append(','));
		System.out.printf("LODTEST leak %s: %+d KB in all, most of it%s%n", what, b.values().stream().mapToLong(v -> v).sum() - a.values().stream().mapToLong(v -> v).sum() >> 10, out);
	}

	/** Far across the land in one world. */
	static void flight(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			ctx.runOnClient(mc -> mc.options.renderDistance().set(6));
			Map<String, Long> then = null;
			for (int i = 0; i <= 45; i++) {
				sp.getServer().runCommand("tp @a " + i * 2500 + " 160 0 -90 10");
				ctx.waitTicks(16);
				if (i % 15 != 0 || i == 0) continue;
				ctx.waitTicks(60);
				var now = classes();
				System.out.printf("LODTEST leak after %d blocks: heap %d MB, land on the card %d MB, %d tiles, %s%n", i * 2500, now.values().stream().mapToLong(v -> v).sum() >> 20, LodManager.memory >> 20,
					(int) ctx.computeOnClient(mc -> SeedHorizon.lods().tileCount()), nativeMemory());
				if (then != null) grown("flight", then, now);
				System.out.println("LODTEST leak kinds " + now.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(16).map(e -> (e.getValue() >> 20) + " " + e.getKey().replaceAll(".*[./]", "")).toList());
				System.out.println("LODTEST leak caches " + ctx.computeOnClient(mc -> SeedHorizon.lods().memoryUse()));
				then = now;
			}
		}
	}

	static void run(ClientGameTestContext ctx) {
		if ("flight".equals(System.getProperty("lodtest.part"))) {
			flight(ctx);
			return;
		}
		Map<String, Long> then = null;
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		int rounds = Integer.getInteger("lodtest.part", 3);
		Map<String, Long> first = null;
		int kept = 0;
		for (int i = 0; i < rounds; i++) {
			visit(ctx, i);
			ctx.waitTicks(10);
			for (int n = 0; n < 4; n++) {
				System.gc();
				ctx.waitTicks(4);
			}
			var alive = new StringBuilder();
			// The game's own renderer keeps the last world until the next one.
			for (var e : SEEN.entrySet()) if (e.getValue().get() != null && !e.getKey().matches(round(i) + " (home|back) world")) {
				alive.append(", ").append(e.getKey());
				kept++;
			}
			var rt = Runtime.getRuntime();
			System.out.printf("LODTEST leak round %d: heap %d MB, on the card: land %d KB, portals %d KB, still there: %s%n", i, rt.totalMemory() - rt.freeMemory() >> 20, LodManager.memory >> 10, PortalRenderer.onCard() >> 10,
				alive.isEmpty() ? "nothing" : alive.substring(2));
			if (i > 0) {
				var all = classes();
				if (then != null) grown("round " + i, then, all);
				then = all;
			}
			var now = nativeMemory();
			if (first == null) first = now;
			else for (var e : now.entrySet()) {
				long more = e.getValue() - first.getOrDefault(e.getKey(), 0L);
				if (more > 16_384) System.out.printf("LODTEST leak native +%d KB since the first round: %s%n", more >> 10, e.getKey());
			}
		}
		if (Boolean.getBoolean("lodtest.dump")) try {
			var to = java.nio.file.Path.of("leak.hprof").toAbsolutePath();
			java.nio.file.Files.deleteIfExists(to);
			java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class).dumpHeap(to.toString(), true);
			System.out.println("LODTEST leak dump written");
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		if (kept > 0 || LodManager.memory != 0 || PortalRenderer.onCard() != 0) throw new AssertionError("something stays behind");
	}

	/** On its own, as variables of a method that still runs keep things alive. */
	private static void visit(ClientGameTestContext ctx, int round) {
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			if (round == 0) PortalTest.pack(ctx);
			server.runCommand("gamemode creative @a");
			ctx.runOnClient(mc -> mc.options.renderDistance().set(6));
			server.runCommand("tp @a 600.5 150 606.5 180 5");
			ctx.waitTicks(30);
			server.runCommand("fill 594 149 594 607 149 612 smooth_stone");
			server.runCommand("fill 598 149 600 603 154 600 obsidian");
			server.runCommand("fill 599 150 600 602 153 600 nether_portal[axis=x]");
			for (int n = 0; n < 200 && !ctx.computeOnClient(mc -> PortalRenderer.shown); n++) ctx.waitTick();
			note(ctx, round + " home");
			for (String way : new String[]{"nether", "back"}) {
				var from = ctx.computeOnClient(mc -> mc.level.dimension());
				if (way.equals("nether")) server.runCommand("tp @a 600.5 150 600.9 180 5");
				else server.runCommand("execute as @a in minecraft:overworld run tp @s 600.5 150 604.5 180 5");
				for (int n = 0; n < 200 && ctx.computeOnClient(mc -> mc.level.dimension()) == from; n++) ctx.waitTick();
				// Some leave while the other side is still being built.
				ctx.waitTicks(round % 2 == 0 ? 40 : 14);
				note(ctx, round + " " + way);
			}
		}
	}

	private static void note(ClientGameTestContext ctx, String when) {
		ctx.runOnClient(mc -> {
			watch(when + " world", mc.level);
			watch(when + " server", mc.getSingleplayerServer());
			watch(when + " land", SeedHorizon.lods());
			var h = PortalRenderer.held();
			watch(when + " link", h[0]);
			watch(when + " scene", h[1]);
			watch(when + " far world", h[2]);
		});
	}

	/** The same for the whole game: megabytes by the first two places outside of the library. */
	static String everything() {
		var out = new java.util.HashMap<String, long[]>();
		long[] all = new long[2];
		MemoryUtil.memReport((address, bytes, thread, name, stack) -> {
			var at = new StringBuilder();
			int n = 0;
			if (stack != null) for (var s : stack) if (!s.getClassName().startsWith("org.lwjgl") && !s.getClassName().contains("ByteBufferBuilder") && n++ < 3) at.append(s.getClassName().replaceAll(".*\\.", "")).append('.').append(s.getMethodName()).append(' ');
			var e = out.computeIfAbsent(at.toString(), k -> new long[2]);
			e[0] += bytes;
			e[1]++;
			all[0] += bytes;
			all[1]++;
		});
		var text = new StringBuilder("LODTEST native %d MB in %d pieces".formatted(all[0] >> 20, all[1]));
		out.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0])).limit(22).forEach(e -> text.append("\nLODTEST native %.1f MB in %d: %s".formatted(e.getValue()[0] / 1048576.0, e.getValue()[1], e.getKey())));
		return text.toString();
	}

	/** Bytes not given back, by the place of this mod that asked for them. */
	private static Map<String, Long> nativeMemory() {
		var out = new TreeMap<String, Long>();
		try {
			MemoryUtil.memReport((address, bytes, thread, name, stack) -> {
				if (stack == null) return;
				for (var s : stack) if (s.getClassName().startsWith("dev.seedhorizon.") && !s.getClassName().contains(".test.")) {
					out.merge(s.getClassName().substring(16) + "." + s.getMethodName() + ":" + s.getLineNumber(), bytes, Long::sum);
					break;
				}
			});
		} catch (RuntimeException | LinkageError e) {
			System.out.println("LODTEST leak: native memory unknown, " + e);
		}
		return out;
	}
}
