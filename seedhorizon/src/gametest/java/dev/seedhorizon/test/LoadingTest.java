package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.Cost;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;

/** How long the distance takes: entering, somewhere new, back again, the same world opened again. */
final class LoadingTest {
	private static long start, lastFrame, longest;
	private static double covered = -1, filled = -1, sharp = -1, all = -1;
	private static int frames;
	private static long reported;
	private static boolean armed;

	static void run(ClientGameTestContext ctx) {
		LevelExtractionEvents.END_EXTRACTION.register(c -> frame());
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(12);
			mc.options.simulationDistance().set(5);
			Config.INSTANCE.forceVulkan = false;
			Config.INSTANCE.auto = false;
			Config.INSTANCE.threads = Integer.getInteger("lodtest.threads", Config.INSTANCE.threads);
			Mine.use(mc);
			if (RANGES) {
				Config.INSTANCE.distance = Config.BORDER;
				Config.INSTANCE.curvature = Config.Curvature.OFF;
				mc.options.enableVsync().set(false);
				mc.options.framerateLimit().set(Integer.getInteger("lodtest.cap", 120));
				mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
				mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			}
		});
		if (RANGES) {
			ctx.getInput().resizeWindow(1920, 1080);
			PortalTest.pack(ctx);
		}
		net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
		if (System.getProperty("lodtest.only").equals("loading-trace")) ctx.runOnClient(mc -> watch(Thread.currentThread()));
		ctx.runOnClient(mc -> arm());
		try (TestSingleplayerContext sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("8675309")).create()) {
			save = sp.getWorldSave();
			report(ctx, "enter new world");
			if (System.getProperty("lodtest.only").equals("loading-noise")) {
				sp.getServer().runOnServer(LoadingTest::noise);
				return;
			}
			if (System.getProperty("lodtest.only").equals("loading-same")) {
				sp.getServer().runOnServer(LoadingTest::trees);
				return;
			}
			sp.getServer().runCommand("gamemode spectator @a");
			if (System.getProperty("lodtest.only").equals("loading-self")) {
				self(ctx, sp);
				return;
			}
			if (System.getProperty("lodtest.only").equals("loading-endpics")) {
				ctx.runOnClient(mc -> {
					Config.INSTANCE.curvature = Config.Curvature.OFF;
					mc.options.renderDistance().set(6);
					mc.options.framerateLimit().set(30);
				});
				ctx.runOnClient(mc -> {
					for (String off : System.getProperty("lodtest.without", "").split(",")) if (!off.isEmpty()) try {
						Config.class.getField(off).setBoolean(Config.INSTANCE, false);
					} catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
				});
				String[] at = System.getProperty("lodtest.spots", "20000 120 0 45 8;40000 260 0 135 25").split(";");
				for (int i = 0; i < at.length; i++) {
					sp.getServer().runCommand("execute in minecraft:the_end run tp @a " + at[i]);
					ctx.waitTicks(80);
					ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-end-" + i + "-early").withSize(1600, 900));
					int w = 0;
					for (; w < 2400 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0); w += 5) ctx.waitTicks(5);
					ctx.waitTicks(60);
					System.out.printf("LODTEST loading end picture %d after %d more ticks%n", i, w);
					ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-end-" + i + "-late").withSize(1600, 900));
				}
				return;
			}
			if (System.getProperty("lodtest.only").equals("loading-end")) {
				for (int i = 1; i <= 3; i++) go(ctx, sp, "end " + i, 20000 * i + " 120 0 45 8", "execute in minecraft:the_end run tp @a ");
				return;
			}
			if (System.getProperty("lodtest.only").equals("loading-trace")) {
				go(ctx, sp, "teleport to new land 1", "40000 160 0 45 8");
				return;
			}
			if (RANGES) {
				for (int i = 1; i <= 3; i++) go(ctx, sp, "new land " + i, 40000 * i + " 160 0 45 8");
				go(ctx, sp, "back", "40000 160 0 45 8");
				ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
				go(ctx, sp, "without LODs", "300000 160 0 45 8");
				ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
				ctx.waitTicks(100);
				int x = 200_000;
				for (int height : new int[]{1000, 10_000, 100_000, 1_000_000}) go(ctx, sp, "height " + height, (x += 1_000_000) + " " + height + " 0 45 55");
				sp.getServer().runCommand("execute in minecraft:the_nether run tp @a 3000 100 0 45 8");
				ctx.waitTicks(40);
				go(ctx, sp, "nether", "9000 100 0 45 8");
				sp.getServer().runCommand("execute in minecraft:the_end run tp @a 3000 120 0 45 8");
				ctx.waitTicks(40);
				go(ctx, sp, "end", "9000 120 0 45 8");
				sp.getServer().runCommand("execute in minecraft:overworld run tp @a 40000 160 0 45 8");
				ctx.waitTicks(200);
			} else {
			go(ctx, sp, "teleport to new land 1", "40000 160 0 45 8");
			go(ctx, sp, "teleport to new land 2", "20000 160 0 45 8");
			for (int k = 0; k < 1; k++) {
				ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
				String to = 80000 + k * 20000 + " 160 0 45 8";
				sp.getServer().runCommand("tp @a " + to);
				ctx.runOnClient(mc -> arm());
				ctx.waitTicks(60);
				System.out.printf("LODTEST loading teleport without LODs: longest frame %.0f ms%n", longest / 1e6);
			}
			ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
			// Long enough away for its tiles to be thrown out of memory.
			ctx.waitTicks(100);
			go(ctx, sp, "teleport back", "40000 160 0 45 8");
			ctx.waitTicks(20);
			}
		}
		ctx.runOnClient(mc -> arm());
		try (var sp = save.open()) {
			report(ctx, "open world again");
		}
	}

	/** Seen from behind, ahead of the chunks: the player has to be there above the distant land as well. */
	private static void self(ClientGameTestContext ctx, TestSingleplayerContext sp) {
		PortalTest.pack(ctx);
		sp.getServer().runCommand("gamemode creative @a");
		sp.getServer().runCommand("item replace entity @a armor.chest with elytra");
		ctx.runOnClient(mc -> {
			mc.options.framerateLimit().set(30);
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		for (int i = 0; i < 2; i++) {
			sp.getServer().runOnServer(s -> {
				var p = s.getPlayerList().getPlayers().get(0);
				p.getAbilities().flying = true;
				p.onUpdateAbilities();
			});
			String to = 60000 + i * 20000 + " 170 " + i * 5000 + " 45 15";
			sp.getServer().runCommand("tp @a " + to);
			ctx.waitTicks(100);
			int early = 0;
			for (int k = 0; k < 160 && early < 2; k++) {
				// 40 blocks a tick, faster than any chunk.
				ctx.runOnClient(mc -> mc.player.setPos(mc.player.getX() - 28, mc.player.getY(), mc.player.getZ() + 28));
				ctx.waitTicks(1);
				boolean there = ctx.computeOnClient(mc -> mc.level.getChunkSource().getChunk(mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) != null);
				if (there || k < 60 + early * 60) continue;
				ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-self-" + i + "-" + early++).withSize(1600, 900));
			}
			System.out.printf("LODTEST loading self %d: %d pictures before the chunk was there%n", i, early);
			ctx.waitTicks(200);
			ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-self-" + i + "-late").withSize(1600, 900));
		}
	}

	/** Our way to work out the noise must give the game's own numbers to the last bit: worlds are made with it. Uneven sizes show mixed up axes. */
	private static void noise(net.minecraft.server.MinecraftServer server) {
		long wrong = 0, all = 0;
		for (var l : server.getAllLevels()) {
			if (!(l.getChunkSource().getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator g)) continue;
			var random = l.getChunkSource().randomState();
			var router = g.generatorSettings().value().noiseRouter();
			int bad = 0, n = 0;
			float[][] r = new float[2][];
			for (int i = 0; i < 24; i++) for (var f : java.util.List.of(router.finalDensity(), router.depth())) for (int step : new int[]{1, 4}) {
				var v = new net.minecraft.world.level.levelgen.densityfunction.DensityVolume(16, 24, 11, i * 7919 * 4 - 90000, i * 9, i * -5003 * 4, step, step == 1 ? 1 : 8, step);
				for (int way = 0; way < 2; way++) {
					dev.seedhorizon.Noises.off = way == 0;
					var buf = net.minecraft.world.level.levelgen.densityfunction.DensityBuffer.createUnpooled(v.size());
					random.getSampler(f).sampleVolume(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.builder().enableCaches().build(), buf, v);
					r[way] = new float[v.size()];
					for (int k = 0; k < r[way].length; k++) r[way][k] = buf.get(k);
				}
				for (int k = 0; k < r[0].length; k++) if (Float.floatToIntBits(r[0][k] + 0f) != Float.floatToIntBits(r[1][k] + 0f)) bad++;
				n += r[0].length;
			}
			System.out.printf("LODTEST noise in %s: %d of %d numbers differ from the game's%n", l.dimension().identifier().getPath(), bad, n);
			wrong += bad;
			all += n;
		}
		dev.seedhorizon.Noises.off = false;
		if (wrong > 0 || all == 0) throw new AssertionError("noise differs from the game: " + wrong);
	}

	/** The same trees as ever: a sum over all their blocks, whatever their order, and the time they take in dense forest. */
	private static void trees(net.minecraft.server.MinecraftServer server) {
		var t = new dev.seedhorizon.SeedTerrain(server.overworld());
		for (int round = 0; round < 6; round++) {
			long sum = 0, n = 0, nanos = 0;
			for (int i = 0; i < 24; i++) {
				int cx = 1240 + round * 40 + i % 6 * 6, cz = -20 + i / 6 * 6;
				t.placementGround(cx * 16, cz * 16);
				t.treesOf(cx + 1, cz + 1);
				long t0 = System.nanoTime();
				var v = t.treesOf(cx + 2, cz + 2);
				nanos += System.nanoTime() - t0;
				for (int k = 0; k < v.size(); k++) {
					int kind = v.kind.getShort(k);
					long h = v.pos.getInt(k) * 31L + v.tints.getInt(kind) + dev.seedhorizon.Looks.get(v.looks.getShort(kind)).state().getBlock().getDescriptionId().hashCode() * 1_000_003L + i * 7_919L;
					sum += h * 0x9E3779B97F4A7C15L ^ h >>> 17;
					n++;
				}
			}
			System.out.printf("LODTEST loading trees %d: %d blocks, sum %x, %.2f ms per chunk%n", round, n, sum, nanos / 24e6);
		}
	}

	private static void go(ClientGameTestContext ctx, TestSingleplayerContext sp, String name, String to) { go(ctx, sp, name, to, "tp @a "); }

	private static void go(ClientGameTestContext ctx, TestSingleplayerContext sp, String name, String to, String how) {
		double x = Double.parseDouble(to.substring(0, to.indexOf(' ')));
		if (RANGES) {
			// The clock starts with the last picture of the old place, however long the first one of the new place takes.
			ctx.runOnClient(mc -> {
				arm();
				target = x;
			});
			sp.getServer().runCommand(how + to);
			for (int i = 0; i < 200 && ctx.computeOnClient(mc -> start == 0); i++) ctx.waitTick();
			report(ctx, name);
			target = Double.NaN;
			return;
		}
		sp.getServer().runCommand(how + to);
		for (int i = 0; i < 100 && ctx.computeOnClient(mc -> Math.abs(mc.player.getX() - x) > 100); i++) ctx.waitTick();
		ctx.runOnClient(mc -> arm());
		report(ctx, name);
	}

	/** When every block was there up to 256, 512 and 1024 blocks. */
	private static double[] blocks, seen = new double[3];

	private static long traced;
	private static double target = Double.NaN;

	/** By distance: points all over the picture, when there was land at each of them and when it changed for the last time. */
	static final boolean RANGES = System.getProperty("lodtest.only", "").equals("loading-ranges");
	private static final int[] RINGS = {200, 500, 1000, 2000, 5000, 10_000, 50_000, 200_000, 1_000_000, 5_000_000};
	private static final int ACROSS = 21;
	private static final double[][] there = new double[RINGS.length][ACROSS], changed = new double[RINGS.length][ACROSS];
	private static final int[][] shown = new int[RINGS.length][ACROSS];

	private static void rings(double t) {
		var p = net.minecraft.client.Minecraft.getInstance().player;
		if (p == null) return;
		for (int r = 0; r < RINGS.length; r++) for (int i = 0; i < ACROSS; i++) {
			double a = Math.toRadians(p.getYRot() + (i - ACROSS / 2) * 4), x = p.getX() - Math.sin(a) * RINGS[r], z = p.getZ() + Math.cos(a) * RINGS[r];
			int step = 0;
			boolean draft = false;
			for (var l : SeedHorizon.lods().visible) if (x >= l.x0 && x < l.x0 + l.size && z >= l.z0 && z < l.z0 + l.size && (step == 0 || l.step < step)) {
				step = l.step;
				draft = l.draft;
			}
			if (step == 0) continue;
			if (there[r][i] < 0) there[r][i] = t;
			int as = draft ? -step : step;
			if (as != shown[r][i]) changed[r][i] = t;
			shown[r][i] = as;
		}
	}

	private static void tellRings(String name) {
		for (int r = 0; r < RINGS.length; r++) {
			var a = java.util.Arrays.stream(there[r]).filter(v -> v >= 0).sorted().toArray();
			var b = java.util.Arrays.stream(changed[r]).filter(v -> v >= 0).sorted().toArray();
			int n = a.length;
			if (n > 0) System.out.printf(java.util.Locale.ROOT, "LODTEST ring %s | %d | %d of %d | there median %.2f last %.2f | final median %.2f last %.2f | steps %s%n", name, RINGS[r], n, ACROSS, a[n / 2], a[n - 1], b[n / 2], b[n - 1], java.util.Arrays.stream(shown[r]).filter(v -> v != 0).boxed().collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new)));
		}
	}

	/** Writes down what the render thread does while a frame takes long. */
	static void watch(Thread render) {
		var t = new Thread(() -> {
			var seen = new java.util.LinkedHashMap<String, Integer>();
			while (true) {
				try {
					Thread.sleep(15);
				} catch (InterruptedException e) {
					return;
				}
				if (armed && start != 0 && System.nanoTime() - lastFrame > 80_000_000) {
					var s = new StringBuilder();
					int n = 0;
					for (var f : render.getStackTrace()) if (n < 44) {
						s.append(f.getClassName().replaceAll(".*[.]", "")).append('.').append(f.getMethodName().replaceAll("[$].*[$]", "~")).append(':').append(f.getLineNumber()).append(" < ");
						n++;
					}
					seen.merge(s.toString(), 1, Integer::sum);
				} else if (!seen.isEmpty()) {
					seen.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6).forEach(e -> System.out.println("LODTEST stuck " + e.getValue() + "x " + e.getKey()));
					seen.clear();
				}
			}
		});
		t.setDaemon(true);
		t.start();
	}

	private static void arm() {
		start = 0;
		lastFrame = longest = 0;
		frames = 0;
		reported = 0;
		blocks = new double[]{-1, -1, -1};
		seen = new double[]{-1, -1, -1};
		covered = filled = sharp = all = -1;
		Cost.reset();
		for (int r = 0; r < RINGS.length; r++) {
			java.util.Arrays.fill(there[r], -1);
			java.util.Arrays.fill(changed[r], -1);
			java.util.Arrays.fill(shown[r], 0);
		}
		armed = true;
	}

	private static void frame() {
		if (!armed) return;
		long now = System.nanoTime();
		frames++;
		// The first frame after a jump still knows the old place.
		if (start == 0) {
			if (!Double.isNaN(target)) {
				var p = net.minecraft.client.Minecraft.getInstance().player;
				if (p == null || Math.abs(p.getX() - target) > 100 || lastFrame == 0) {
					lastFrame = now;
					return;
				}
				start = lastFrame;
				frames = 3;
			} else {
				start = lastFrame = now;
				return;
			}
		}
		longest = Math.max(longest, now - lastFrame);
		lastFrame = now;
		double t = (now - start) / 1e9;
		if (longest > reported * 1.2 && longest > 150_000_000) {
			reported = longest;
			System.out.printf("LODTEST loading   slow frame %.0f ms at %.2f s%n", longest / 1e6, t);
		}
		var l = SeedHorizon.lods();
		if (l == null || !Config.INSTANCE.enabled) return;
		if (frames < 3) return;
		if (t < 4 && now - traced > 80_000_000 && System.getProperty("lodtest.only").equals("loading-trace")) {
			traced = now;
			System.out.printf("LODTEST trace %.2f frame %d empty %d %s%n", t, frames, l.empty, l.waiting());
		}
		if (RANGES) rings(t);
		if (covered < 0 && l.empty == 0) covered = t;
		if (filled < 0 && l.missing == 0) filled = t;
		if (sharp < 0 && filled >= 0 && l.unfinished == 0) sharp = t;
		for (int i = 0; i < 3; i++) {
			double to = Math.min(l.fullReach() - 72, 256 << i);
			if (blocks[i] < 0 && filled >= 0 && l.exact >= to) blocks[i] = t;
			if (seen[i] < 0 && filled >= 0 && l.exactSeen >= to) seen[i] = t;
		}
		if (all < 0 && sharp >= 0 && l.queued() - l.unpolished() <= 0) all = t;
	}

	private static void report(ClientGameTestContext ctx, String name) {
		for (int i = 0; i < Integer.getInteger("lodtest.ticks", 340) && ctx.computeOnClient(mc -> all < 0 && !(blocks[2] >= 0)); i++) ctx.waitTick();
		ctx.runOnClient(mc -> {
			var s = new StringBuilder();
			double sum = 0;
			for (Cost c : Cost.values()) {
				sum += c.nanos.sum() / 1e9;
				s.append(' ').append(c.name().toLowerCase()).append(' ').append("%.1f s/%d".formatted(c.nanos.sum() / 1e9, c.times.sum()));
			}
			System.out.printf("LODTEST loading %s: no void %.2f s, view filled %.2f s, sharp %.2f s, blocks to 256/512/1024 in sight %.2f/%.2f/%.2f s, everywhere %.2f/%.2f/%.2f s, all around %.2f s, %d tiles, longest frame %.0f ms; thread time %.1f s:%s%n", name, covered, filled, sharp, seen[0], seen[1], seen[2], blocks[0], blocks[1], blocks[2], all, SeedHorizon.lods() == null ? 0 : SeedHorizon.lods().tileCount(), longest / 1e6, sum, s);
			var by = new StringBuilder();
			for (int i = 0; i < 64; i++) if (Cost.LEVEL_TIMES[i].sum() > 0) by.append(" step%d%s %dx%.0fms".formatted(1 << i / 2, i % 2 == 0 ? "draft" : "", Cost.LEVEL_TIMES[i].sum(), Cost.LEVEL_NANOS[i].sum() / 1e6 / Cost.LEVEL_TIMES[i].sum()));
			System.out.println("LODTEST loading   levels:" + by);
			if (RANGES) tellRings(name);
			armed = false;
		});
	}
}
