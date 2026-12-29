package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.SeedTerrain;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/** Flies through a normal world, checks heights against real chunks and takes pictures. */
@SuppressWarnings("UnstableApiUsage")
public class LodTest implements FabricClientGameTest {
	private static final int LIMIT = Integer.getInteger("lodtest.wait", 300);
	/** Comma separated view names; empty runs everything. */
	private static final String ONLY = System.getProperty("lodtest.only", "");

	@Override public void runTest(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			System.out.println("LODTEST backend " + com.mojang.blaze3d.systems.RenderSystem.getDevice().getDeviceInfo().backendName());
		});
		ctx.runOnClient(mc -> checks());
		if (ONLY.contains("alpina")) {
			AlpinaTest.run(ctx);
			return;
		}
		if (ONLY.contains("melt")) {
			MeltTest.run(ctx);
			return;
		}
		if (ONLY.contains("plants")) {
			PlantsTest.run(ctx);
			return;
		}
		if (ONLY.contains("growth")) {
			TreeCost.run(ctx);
			return;
		}
		if (ONLY.contains("same") && !ONLY.contains("loading")) {
			SameTest.run(ctx);
			return;
		}
		if (ONLY.contains("lab")) {
			LabTest.run(ctx);
			return;
		}
		if (ONLY.contains("curve")) {
			CurveTest.run(ctx);
			return;
		}
		if (ONLY.contains("loading")) {
			LoadingTest.run(ctx);
			return;
		}
		if (ONLY.contains("reload")) {
			reload(ctx);
			return;
		}
		net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
		try (TestSingleplayerContext sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("8675309")).create()) {
			var server = sp.getServer();
			server.runCommand("gamemode spectator @a");
			save = sp.getWorldSave();
			entered(ctx, "new world");
			if (ONLY.contains("fly")) for (int i = 0; i < 4; i++) fly(ctx, sp, i % 2 == 0, i * 5000);
			server.runCommand("time set noon");
			if (ONLY.contains("elytra")) elytra(ctx, sp);
			if (ONLY.isEmpty() || ONLY.contains("accuracy") || ONLY.contains("treesonly")) server.runOnServer(s -> {
				if (!ONLY.contains("treesonly")) accuracy(s.overworld());
				if (ONLY.contains("treesonly-cost")) {
					var t = new SeedTerrain(s.overworld());
					for (int i = 0; i < 3; i++) {
						long t0 = System.nanoTime();
						for (int k = 0; k < 40; k++) t.tile(k * 4096 + i * 1_000_000, 70_000, 32, true);
						System.out.printf("LODTEST cost: %.2f ms per tile of step 32%n", (System.nanoTime() - t0) / 4e7);
					}
					System.out.println("LODTEST cost: wrong biomes " + t.wrongBiomes(300_000) + " of 300000");
					// Warm up, then forests and coasts alike.
					for (int i = 0; i < 40; i++) t.placementGround(-70000 + i * 64, 5000);
					for (int round = 0; round < 3; round++) {
						long t0 = System.nanoTime();
						for (int i = 0; i < 100; i++) t.placementGround(round * 90000 + i % 10 * 64, i / 10 * 64);
						long t1 = System.nanoTime();
						for (int i = 0; i < 12; i++) t.trees(round * 90000 + 40000 + i * 512, 0, 256);
						System.out.printf("LODTEST cost: ground %.2f ms per 64x64 blocks, trees with ground %.0f ms per 256x256%n", (t1 - t0) / 1e8, (System.nanoTime() - t1) / 12e6);
					}
					return;
				}
				if (ONLY.contains("treesonly-trace")) {
					for (String c : System.getProperty("lodtest.spots").split(";")) trace(s.overworld(), Integer.parseInt(c.split(",")[0]), Integer.parseInt(c.split(",")[1]));
					return;
				}
				if (ONLY.contains("treesonly-rules")) {
					treeRules(s.overworld());
					return;
				}
				if (!ONLY.contains("treesonly-tops")) trees(s.overworld());
				tops(s.overworld());
				if (ONLY.contains("treesonly")) return;
				densityCost(s.overworld());
				endSpeed(s.getLevel(net.minecraft.world.level.Level.END));
			});
			if (ONLY.contains("truth")) {
				String first = System.getProperty("lodtest.packs", "").split(";")[0];
				if (!first.isEmpty()) ctx.runOnClient(mc -> Shaders.use(first));
				truth(ctx, sp);
				if (!first.isEmpty()) return;
			}
			// The numbers below belong to this quality.
			ctx.runOnClient(mc -> Config.INSTANCE.pixels = 3.2f);
			view(ctx, sp, "overworld", "0 160 0 45 8", Config.Curvature.NATURAL);
			// Zoom mods narrow the field of view, so a narrow one shows what they get.
			if (ONLY.isEmpty() || ONLY.contains("zoom")) {
				ctx.runOnClient(mc -> mc.options.fov().set(30));
				view(ctx, sp, "zoom", "0 160 0 45 3", Config.Curvature.NATURAL);
				var fine = ctx.computeOnClient(mc -> SeedHorizon.lods().visible.stream().filter(t -> t.step <= 4).mapToDouble(t -> Math.hypot(t.x0, t.z0)).max().orElse(0));
				ctx.runOnClient(mc -> mc.options.fov().set(70));
				ctx.waitTicks(20);
				var normal = ctx.computeOnClient(mc -> SeedHorizon.lods().visible.stream().filter(t -> t.step <= 4).mapToDouble(t -> Math.hypot(t.x0, t.z0)).max().orElse(0));
				System.out.printf("LODTEST zoom: single trees up to %.0f blocks, without zoom %.0f%n", fine, normal);
				if (fine < normal * 1.5) throw new AssertionError("zooming in does not refine distant tiles");
			}
			view(ctx, sp, "high-flat", "0 700 0 45 25", Config.Curvature.OFF);
			view(ctx, sp, "high-strong", "0 700 0 45 20", Config.Curvature.STRONG);
			String packs = System.getProperty("lodtest.packs", "");
			if (!packs.isEmpty()) {
				view(ctx, sp, "sodium", "0 160 0 45 8", Config.Curvature.NATURAL);
				int n = 0;
				for (String pack : packs.split(";")) {
					ctx.runOnClient(mc -> Shaders.use(pack));
					ctx.waitTicks(40);
					System.out.println("LODTEST pack " + pack + ": " + ctx.computeOnClient(mc -> Shaders.state()));
					view(ctx, sp, "pack" + n++, "0 300 0 45 10", Config.Curvature.NATURAL);
				}
			} else {
				view(ctx, sp, "far-away", "1000000 200 1000000 200 12", Config.Curvature.NATURAL);
				server.runCommand("execute in minecraft:the_end run tp @a 1500 140 0 60 15");
				view(ctx, sp, "end", null, Config.Curvature.NATURAL);
			}
		}
		ctx.setScreen(() -> new dev.seedhorizon.SettingsScreen(null));
		ctx.waitTicks(5);
		ctx.takeScreenshot("lod-settings");
		ctx.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		// Everything seen must have been saved when the world was closed.
		ctx.waitTicks(20);
		var root = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("seedhorizon");
		if (ONLY.isEmpty() || ONLY.contains("reopen")) try (TestSingleplayerContext sp = save.open()) {
			entered(ctx, "opened again");
			var at = ctx.computeOnClient(mc -> mc.player.position());
			if (ctx.computeOnClient(mc -> SeedHorizon.filledAfter) > 1) System.out.println("LODTEST WARNING slow start");
			System.out.println("LODTEST opened at " + at);
			ctx.waitTicks(40);
			ctx.takeScreenshot("lod-reopened");
		}
		try (var files = java.nio.file.Files.walk(root)) {
			var saved = files.filter(java.nio.file.Files::isRegularFile).toList();
			long bytes = 0;
			for (var f : saved) bytes += java.nio.file.Files.size(f);
			var dir = saved.stream().filter(f -> f.getFileName().toString().equals("r.0.0.bin")).findFirst().orElseThrow().getParent();
			var tile = new dev.seedhorizon.TileData();
			// Blocks not seen since the start need their pictures, which only the client's thread may ask for here.
			boolean found = ctx.computeOnClient(mc -> new dev.seedhorizon.Explored(dir).apply(tile, 0, 0, 1));
			System.out.printf("LODTEST saved %d files, %d KB, readable after closing: %s%n", saved.size(), bytes / 1024, found);
			if (!found) throw new AssertionError("Explored chunks were not saved");
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/** Half an area made before leaving the world and half after it must fit together like one made at once. */
	private static void reload(ClientGameTestContext ctx) {
		var all = new java.util.ArrayList<java.util.Set<String>>();
		for (int round = 0; round < 2; round++) {
			boolean cut = round == 1;
			net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
			var found = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
			try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("8675309")).create()) {
				save = sp.getWorldSave();
				sp.getServer().runOnServer(s -> leaves(s.overworld(), 60, cut ? 64 : 68, found));
			}
			if (cut) try (var sp = save.open()) {
				sp.getServer().runOnServer(s -> leaves(s.overworld(), 64, 68, found));
				// The first half has got parts of trees of the second by now.
				sp.getServer().runOnServer(s -> leaves(s.overworld(), 60, 64, found));
			}
			all.add(found);
		}
		var both = new java.util.HashSet<>(all.get(0));
		both.retainAll(all.get(1));
		// What was read before the reload counts only if it is still there, so compare against the final state alone.
		System.out.println("LODTEST reload: at once " + all.get(0).size() + " tree blocks, in two halves " + all.get(1).size() + ", same " + both.size());
	}

	private static void leaves(ServerLevel l, int x0, int x1, java.util.Set<String> out) {
		var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
		for (int cx = x0; cx < x1; cx++) for (int cz = -42; cz < -36; cz++) l.getChunk(cx, cz);
		out.removeIf(k -> Integer.parseInt(k.substring(0, k.indexOf(' '))) >> 4 >= x0 && Integer.parseInt(k.substring(0, k.indexOf(' '))) >> 4 < x1);
		for (int cx = x0; cx < x1; cx++) for (int cz = -42; cz < -36; cz++) {
			var c = l.getChunk(cx, cz);
			for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) for (int y = 55; y < 200; y++) {
				var b = c.getBlockState(pos.set(cx * 16 + x, y, cz * 16 + z));
				if (b.is(net.minecraft.tags.BlockTags.LOGS) || b.is(net.minecraft.tags.BlockTags.LEAVES)) out.add(pos.getX() + " " + y + " " + pos.getZ() + " " + b.getBlock());
			}
		}
	}

	private static void entered(ClientGameTestContext ctx, String what) {
		for (int w = 0; w < 300 && ctx.computeOnClient(mc -> SeedHorizon.readyAfter < 0); w++) ctx.waitTick();
		System.out.printf("LODTEST %s: terrain %.1f s, trees %.1f s after the first frame%n", what, ctx.computeOnClient(mc -> SeedHorizon.filledAfter), ctx.computeOnClient(mc -> SeedHorizon.readyAfter));
	}

	private static final it.unimi.dsi.fastutil.longs.LongArrayList FRAMES = new it.unimi.dsi.fastutil.longs.LongArrayList();

	/** Flies 80 blocks per second and looks at frame times and at how much of the view is missing. */
	private static void fly(ClientGameTestContext ctx, TestSingleplayerContext sp, boolean lods, int x) {
		ctx.runOnClient(mc -> Config.INSTANCE.enabled = lods);
		sp.getServer().runCommand("tp @a " + x + " 200 3000 0 15");
		ctx.waitTicks(100);
		if (FRAMES.isEmpty()) net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents.END_EXTRACTION.register(c -> FRAMES.add(System.nanoTime()));
		ctx.runOnClient(mc -> FRAMES.clear());
		int missing = 0, worst = 0;
		for (int i = 0; i < 160; i++) {
			ctx.runOnClient(mc -> mc.player.setPos(mc.player.getX(), 200, mc.player.getZ() + 4));
			ctx.waitTick();
			int m = ctx.computeOnClient(mc -> lods ? SeedHorizon.lods().missing : 0);
			if (m > 0) missing++;
			worst = Math.max(worst, m);
		}
		long[] t = ctx.computeOnClient(mc -> FRAMES.toLongArray());
		double[] d = new double[t.length - 1];
		for (int i = 0; i < d.length; i++) d[i] = (t[i + 1] - t[i]) / 1e6;
		java.util.Arrays.sort(d);
		System.out.printf("LODTEST fly %s distant terrain: %.0f fps, 99%% of frames under %.1f ms, 99.9%% under %.1f ms; tiles missing in %d of 160 ticks, at most %d%n", lods ? "with" : "without",
			d.length / java.util.Arrays.stream(d).sum() * 1000, d[(int) (d.length * .99)], d[(int) (d.length * .999)], missing, worst);
		ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
	}

	/** Flies like with an elytra, looks down ahead and behind, and counts pixels that show the sky where ground has to be. */
	private static void elytra(ClientGameTestContext ctx, TestSingleplayerContext sp) {
		double pace = Double.parseDouble(System.getProperty("lodtest.wait", "1.7"));
		ctx.runOnClient(mc -> {
			if (ONLY.contains("elytraown")) return; // the settings of the player
			mc.options.renderDistance().set(10);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			Config.INSTANCE.fog = Config.Fog.OFF;
			Config.INSTANCE.curvature = Config.Curvature.OFF;
		});
		String pack = System.getProperty("lodtest.packs", "").split(";")[0];
		if (!pack.isEmpty()) {
			ctx.runOnClient(mc -> Shaders.use(pack));
			ctx.waitTicks(40);
		}
		sp.getServer().runCommand("tp @a 0 170 3000 0 40");
		for (int w = 0; w < 200 && ctx.computeOnClient(mc -> SeedHorizon.readyAfter < 0 || SeedHorizon.lods().queued() > 0); w++) ctx.waitTick();
		if (ONLY.contains("elytraprobe")) {
			// Which part is missing, and because of what?
			for (int v = 0; v < 2; v++) {
				int k = v;
				ctx.runOnClient(mc -> {
					Config.INSTANCE.enabled = k != 1 && k != 3;
					mc.options.chunkSectionFadeInTime().set(k < 2 ? 0.75 : 0.0);
					Config.INSTANCE.fog = k == 4 ? Config.Fog.FOG : Config.Fog.OFF;
					mc.player.setPos(k == 5 ? 5000 : mc.player.getX(), 170, mc.player.getZ() + 40);
				});
				ctx.waitTicks(k == 5 ? 100 : 40);
				ctx.takeScreenshot("lod-probe" + v);
			}
			return;
		}
		if (ONLY.contains("elytrafar")) {
			// Forests from near to far, and what they cost.
			String[] at = {"0 170 3000 0 14", "600 220 600 200 9", "-1400 260 260 90 10", "20000 230 7000 45 9"};
			for (int i = 0; i < at.length; i++) {
				sp.getServer().runCommand("tp @a " + at[i]);
				ctx.waitTicks(20);
				ctx.takeScreenshot("lod-far" + i + "a");
				for (int w = 0; w < 160 && ctx.computeOnClient(mc -> SeedHorizon.lods().queued() > 0); w++) ctx.waitTick();
				ctx.waitTicks(5);
				ctx.takeScreenshot("lod-far" + i + "b");
				System.out.println("LODTEST far " + i + ": " + ctx.computeOnClient(mc -> SeedHorizon.status() + ", " + mc.getFps() + " fps"));
			}
			return;
		}
		double sum = 0, worst = 0;
		for (int shot = 0; shot < 16; shot++) {
			float yaw = shot % 2 == 0 ? 0 : 180;
			for (int i = 0; i < 13; i++) {
				ctx.runOnClient(mc -> {
					mc.player.setPos(mc.player.getX(), 170, mc.player.getZ() + pace);
					mc.player.setYRot(yaw);
					mc.player.setXRot(40);
				});
				ctx.waitTick();
			}
			var file = ctx.takeScreenshot("lod-elytra" + (shot < 10 ? "0" : "") + shot);
			try {
				var img = javax.imageio.ImageIO.read(file.toFile());
				int sky = 0, all = 0;
				for (int y = 0; y < img.getHeight(); y += 2) for (int x = 0; x < img.getWidth(); x += 2) {
					int p = img.getRGB(x, y), r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
					all++;
					if (b > 225 && b - r > 30 && b - r < 140 && g > r && g < b) sky++;
				}
				sum += 100.0 * sky / all;
				worst = Math.max(worst, 100.0 * sky / all);
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		}
		System.out.printf("LODTEST elytra at %.0f blocks/s: sky instead of ground on %.2f%% of the picture on average, %.2f%% at worst%n", pace * 20, sum / 16, worst);
	}

	/** The same places drawn by distant terrain and by real chunks. */
	private static void truth(ClientGameTestContext ctx, TestSingleplayerContext sp) {
		ctx.runOnClient(mc -> {
			var tex = mc.getTextureManager().getTexture(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).textureView().texture();
			System.out.println("LODTEST atlas " + tex.getWidth(0) + "x" + tex.getHeight(0) + " mips " + tex.getMipLevels());
			for (var b : new net.minecraft.world.level.block.Block[]{net.minecraft.world.level.block.Blocks.DIRT, net.minecraft.world.level.block.Blocks.OAK_LEAVES, net.minecraft.world.level.block.Blocks.GRASS_BLOCK, net.minecraft.world.level.block.Blocks.STONE}) {
				var l = dev.seedhorizon.Looks.of(b).side();
				System.out.printf("LODTEST sprite %s at %.3f %.3f to %.3f %.3f, average %06x, log2 %d%n", b, l.u0() * tex.getWidth(0), l.v0() * tex.getHeight(0), l.u1() * tex.getWidth(0), l.v1() * tex.getHeight(0), l.average(), l.log2());
			}
		});
		String[] spots = System.getProperty("lodtest.spots", "600 110 600 200 14;-1400 105 260 90 14").split(";");
		for (int real = 0; real < 2; real++) for (int i = 0; i < spots.length; i++) {
			boolean r = real == 1;
			ctx.runOnClient(mc -> {
				Config.INSTANCE.enabled = !r;
				Config.INSTANCE.curvature = Config.Curvature.OFF;
				mc.options.renderDistance().set(r ? 11 : 2);
			});
			sp.getServer().runCommand(spots[i].startsWith("end ") ? "execute in minecraft:the_end run tp @a " + spots[i].substring(4) : "tp @a " + spots[i]);
			long t = System.nanoTime();
			ctx.waitTicks(20);
			if (r) for (int w = 0; w < 300 && ctx.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount() < 440 || !mc.levelRenderer.hasRenderedAllSections()); w += 10) ctx.waitTicks(10);
			else for (int w = 0; w < 300 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0); w += 5) ctx.waitTicks(5);
			ctx.waitTicks(30);
			System.out.printf("LODTEST %s %d after %.1f s, %d fps, %d chunks%n", r ? "real" : "lod", i, (System.nanoTime() - t) / 1e9, ctx.computeOnClient(mc -> mc.getFps()), ctx.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount()));
			String shot = "lod-truth-" + i + (r ? "-b-real" : "-a-lod");
			// Packs adapt their exposure over many frames, which a picture of another size would start afresh.
			if (SeedHorizon.shadersActive()) ctx.takeScreenshot(shot);
			else ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of(shot).withSize(1600, 900));
		}
		ctx.runOnClient(mc -> {
			Config.INSTANCE.enabled = true;
			mc.options.renderDistance().set(8);
		});
	}

	/** Seconds of processor time by kind of thread, plus what the whole process and garbage collection took. */
	private static java.util.Map<String, Double> workers() {
		var f = java.lang.management.ManagementFactory.getThreadMXBean();
		var out = new java.util.TreeMap<String, Double>();
		for (var i : f.getThreadInfo(f.getAllThreadIds())) if (i != null) {
			out.merge(i.getThreadName().replaceAll("[-#0-9 ]+$", ""), f.getThreadCpuTime(i.getThreadId()) / 1e9, Double::sum);
			if (i.getThreadName().equals("SeedHorizon worker")) out.merge("_worker waiting", i.getWaitedTime() / 1e3, Double::sum);
		}
		f.setThreadContentionMonitoringEnabled(true);
		out.put("_process", ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime() / 1e9);
		for (var g : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) out.put("_gc " + g.getName(), g.getCollectionTime() / 1e3);
		out.put("_jit", java.lang.management.ManagementFactory.getCompilationMXBean().getTotalCompilationTime() / 1e3);
		return out;
	}

	private static void view(ClientGameTestContext ctx, TestSingleplayerContext sp, String name, String tp, Config.Curvature curve) {
		if (!ONLY.isEmpty() && !name.startsWith("pack") && !java.util.List.of(ONLY.split(",")).contains(name)) return;
		ctx.runOnClient(mc -> Config.INSTANCE.curvature = curve);
		var before = workers();
		long t = System.nanoTime();
		if (tp != null) sp.getServer().runCommand("tp @a " + tp);
		ctx.waitTicks(10);
		System.out.printf("LODTEST %s after %.1f s: %s%n", name, (System.nanoTime() - t) / 1e9, ctx.computeOnClient(mc -> SeedHorizon.status()));
		int waited = 0;
		double seen = 0, rough = 0;
		while (waited < LIMIT && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0)) {
			ctx.waitTicks(2);
			waited += 2;
			if (rough == 0 && ctx.computeOnClient(mc -> SeedHorizon.lods() != null && SeedHorizon.lods().missing == 0)) rough = (System.nanoTime() - t) / 1e9;
			if (seen == 0 && ctx.computeOnClient(mc -> SeedHorizon.lods() != null && SeedHorizon.lods().unfinished == 0)) seen = (System.nanoTime() - t) / 1e9;
		}
		double full = (System.nanoTime() - t) / 1e9;
		var after = workers();
		var sum = new StringBuilder();
		after.forEach((k, v) -> { double d = v - before.getOrDefault(k, 0.0); if (d > .3) sum.append("%s %.1f, ".formatted(k, d)); });
		System.out.printf("LODTEST %s seconds in %.1f: %s%n", name, full, sum);
		ctx.waitTicks(45);
		int drafts = ctx.computeOnClient(mc -> (int) SeedHorizon.lods().visible.stream().filter(v -> v.draft).count());
		if (drafts > 0 && waited < LIMIT) throw new AssertionError(drafts + " tiles never got their trees");
		System.out.printf("LODTEST %s terrain after %.1f s, trees on screen after %.1f s, all around after %.1f s (%d ticks): %s, %d fps%n", name, rough, seen, full, waited, ctx.computeOnClient(mc -> SeedHorizon.status()), ctx.computeOnClient(mc -> mc.getFps()));
		System.out.println("LODTEST " + name + " " + ctx.computeOnClient(mc -> "farthest %.0f, far plane %.0f".formatted(
			dev.seedhorizon.LodRenderer.farthest, dev.seedhorizon.LodRenderer.farPlaneInUse)));
		ctx.takeScreenshot("lod-" + name);
		int with = ctx.computeOnClient(mc -> mc.getFps()), hills = ctx.computeOnClient(mc -> dev.seedhorizon.LodRenderer.behindHills);
		ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
		ctx.waitTicks(45);
		System.out.printf("LODTEST %s fps: %d with, %d without distant terrain; %d tiles skipped behind hills%n", name, with, ctx.computeOnClient(mc -> mc.getFps()), hills);
		ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
	}

	/** Things that need no world. */
	private static void checks() {
		// Too slow: detail is cut, and cut again while that helps.
		double a = dev.seedhorizon.Pace.next(1, 30, 60, 0), b = dev.seedhorizon.Pace.next(a, 40, 60, 1);
		// No gain: the cut is undone, and nothing is tried for a while.
		double c = dev.seedhorizon.Pace.next(b, 40, 60, 2), d = dev.seedhorizon.Pace.next(c, 30, 60, 3);
		double e = dev.seedhorizon.Pace.next(d, 200, 60, 40_000_000_000L * 15);
		if (!(a < 1 && b < a && c > b && d == c && e > d)) throw new AssertionError("detail control: " + a + " " + b + " " + c + " " + d + " " + e);
		// A region file of version 0.1.0 with one chunk of stone and a leaf column at every place.
		try {
			dev.seedhorizon.Looks.ensure();
			var dir = java.nio.file.Files.createTempDirectory("seedhorizon");
			try (var o = new java.io.DataOutputStream(new java.util.zip.GZIPOutputStream(java.nio.file.Files.newOutputStream(dir.resolve("r.0.0.bin"))))) {
				o.writeInt(0x53485A31);
				o.writeShort(2);
				o.writeUTF("minecraft:stone");
				o.writeUTF("minecraft:oak_leaves");
				o.writeShort(1);
				o.writeShort(0);
				for (int v : new int[]{70, Short.MIN_VALUE, 78, 75, 0, 1}) for (int i = 0; i < 256; i++) o.writeShort(v);
				for (int v : new int[]{0x7D7D7D, 0x7D7D7D, 0x305020, 0}) for (int i = 0; i < 256; i++) o.writeInt(v);
			}
			var t = new dev.seedhorizon.TileData();
			java.util.Arrays.fill(t.water, dev.seedhorizon.TileData.NONE);
			boolean found = new dev.seedhorizon.Explored(dir).apply(t, 0, 0, 1);
			if (!found || t.ground[dev.seedhorizon.TileData.idx(3, 3)] != 70 || t.trees.size() != 256 * 3) throw new AssertionError("old region file: " + found + " " + t.trees.size());
			System.out.println("LODTEST checks passed");
		} catch (java.io.IOException x) {
			throw new java.io.UncheckedIOException(x);
		}
	}

	/** Share of columns whose surface block and height equal the real chunk. */
	private static void tops(ServerLevel l) {
		var terrain = new SeedTerrain(l);
		for (int[] at : new int[][]{{52, -44}, {48, -44}, {56, -44}, {52, -40}, {52, -48}, {-88, 16}, {120, 70}}) {
			int x0 = at[0] * 16 & ~63, z0 = at[1] * 16 & ~63, same = 0, all = 0, flat = 0;
			long t0 = System.nanoTime();
			var t = terrain.tile(x0, z0, 1, false);
			double ms = (System.nanoTime() - t0) / 1e6;
			short[] base = terrain.placementGround(x0, z0);
			var low = new java.util.TreeMap<String, Integer>();
			var high = new java.util.TreeMap<String, Integer>();
			var ok = new java.util.TreeMap<String, Integer>();
			int shown = 0;
			var wrong = new java.util.TreeMap<String, Integer>();
			var biomes = new java.util.TreeSet<String>();
			var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
			for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
				var c = l.getChunk(x0 + x >> 4, z0 + z >> 4);
				int y = c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
				var s = c.getBlockState(pos.set(x0 + x, y, z0 + z));
				while (y > l.getMinY() && (!s.is(net.minecraft.world.level.block.Blocks.SNOW) || c.getBlockState(pos.below()).is(net.minecraft.tags.BlockTags.LEAVES)) && (s.is(net.minecraft.world.level.block.Blocks.SNOW) || s.is(net.minecraft.tags.BlockTags.LOGS) || s.is(net.minecraft.tags.BlockTags.LEAVES) || s.getCollisionShape(l, pos).isEmpty())) s = c.getBlockState(pos.setY(--y));
				if ((x & 15) == 8 && (z & 15) == 8) biomes.add(l.getBiome(pos).unwrapKey().get().identifier().getPath());
				int i = dev.seedhorizon.TileData.idx(x, z);
				String real = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath(), ours = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(dev.seedhorizon.Looks.get(t.topLook[i]).state().getBlock()).getPath();
				all++;
				int top = y + (real.equals("snow") ? 0 : 1), a = t.ground[i] - top, b = base[z * 64 + x] - top;
				(a < -4 ? low : a > 4 ? high : ok).merge("caves", 1, Integer::sum);
				(b < -4 ? low : b > 4 ? high : ok).merge("solid", 1, Integer::sum);
				if (a < -8 && shown++ < 4) System.out.println("LODTEST low at " + (x0 + x) + " " + (z0 + z) + ": ours " + t.ground[i] + " solid " + base[z * 64 + x] + " real " + top + " " + real);
				if (Math.abs(t.ground[i] - y - (real.equals("snow") ? 0 : 1)) == 0) flat++;
				if (real.equals(ours)) same++;
				else wrong.merge(real + " shown as " + ours, 1, Integer::sum);
			}
			// Coarser tiles sample the same terrain, so they must agree with the fine one where their samples lie.
			for (int step = 2; step <= 8; step *= 2) {
				int off = step < 4 ? step / 2 : step / 2 & ~3, n = 0, big = 0, sameTop = 0;
				double sum = 0;
				var coarse = terrain.tile(x0, z0, step, false);
				for (int z = 0; z < 64 / step; z++) for (int x = 0; x < 64 / step; x++) {
					int i = dev.seedhorizon.TileData.idx(x, z), j = dev.seedhorizon.TileData.idx(x * step + off, z * step + off), e = Math.abs(coarse.ground[i] - t.ground[j]);
					n++;
					sum += e;
					if (e > 4) big++;
					if (coarse.topLook[i] == t.topLook[j]) sameTop++;
				}
				System.out.printf("LODTEST step %d against step 1: mean height error %.2f, over 4 blocks %.1f%%, same block %.1f%%%n", step, sum / n, 100.0 * big / n, 100.0 * sameTop / n);
			}
			var line = new StringBuilder("LODTEST heights ours/real");
			for (int x = 0; x < 64; x += 4) {
				var c = l.getChunk(x0 + x >> 4, z0 + 32 >> 4);
				int y = c.getHeight(Heightmap.Types.OCEAN_FLOOR, x, 0);
				line.append(' ').append(t.ground[dev.seedhorizon.TileData.idx(x, 32)]).append('/').append(y + 1);
			}
			System.out.println(line);
			System.out.println("LODTEST ground ok " + ok + " too low " + low + " too high " + high);
			System.out.printf("LODTEST tops %s: block identical %.1f%%, height identical %.1f%%, %.1f ms, wrong %s%n", biomes, 100.0 * same / all, 100.0 * flat / all, ms, wrong);
		}
		for (int step = 1; step <= 256; step *= 2) {
			terrain.tile(90000 + step * 1000, 5000, step, false);
			long t0 = System.nanoTime();
			for (int i = 0; i < 6; i++) terrain.tile(50000 + step * 64 * i, 90000, step, false);
			System.out.printf("LODTEST step %d: %.1f ms per tile%n", step, (System.nanoTime() - t0) / 6e6);
		}
	}

	/** Where does the preview of a chunk part from what the game does? */
	static void trace(ServerLevel l, int cx, int cz) {
		var real = new java.util.ArrayList<String>();
		var ours = new java.util.ArrayList<String>();
		var looks = java.util.List.of(new java.util.ArrayList<String>(), new java.util.ArrayList<String>());
		dev.seedhorizon.FixedRegion.trace = new dev.seedhorizon.FixedRegion.Trace() {
			@Override public void set(boolean r, int x, int z, net.minecraft.core.BlockPos p, net.minecraft.world.level.block.state.BlockState s) {
				if (x == cx && z == cz) (r ? real : ours).add((p.getX() - cx * 16) + "," + p.getY() + "," + (p.getZ() - cz * 16) + "=" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath());
			}
			@Override public void look(boolean r, int x, int z, String what) { if (x == cx && z == cz) looks.get(r ? 1 : 0).add(what); }
		};
		l.getChunk(cx, cz);
		new SeedTerrain(l).treesOf(cx, cz);
		dev.seedhorizon.FixedRegion.trace = null;
		// The game places much more. Find each of our blocks in its list, in order.
		int at = 0, i = 0;
		for (; i < ours.size(); i++) {
			int k = at;
			while (k < real.size() && !real.get(k).equals(ours.get(i))) k++;
			if (k == real.size()) break;
			at = k + 1;
		}
		System.out.println("LODTEST trace ran " + looks.get(0).stream().filter(e -> e.startsWith("step ")).toList());
		var cover = new StringBuilder("LODTEST trace ground ours/before plants/now");
		var probe = new SeedTerrain(l).tile(Math.floorDiv(cx, 4) * 64, Math.floorDiv(cz, 4) * 64, 1, false);
		for (int z = 1; z < 16; z += 5) for (int x = 0; x < 16; x += 3) {
			var c = l.getChunk(cx, cz);
			int k = dev.seedhorizon.TileData.idx((cx & 3) * 16 + x, (cz & 3) * 16 + z), g = probe.ground[k], y = c.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) + 1;
			cover.append(' ').append(g).append('=').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(dev.seedhorizon.Looks.get(probe.topLook[k]).state().getBlock()).getPath()).append('/').append(y).append('=').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(c.getBlockState(new net.minecraft.core.BlockPos(cx * 16 + x, y - 1, cz * 16 + z)).getBlock()).getPath());
		}
		System.out.println(cover);
		System.out.println("LODTEST trace " + cx + "," + cz + ": real " + real.size() + " ours " + ours.size() + ", same up to " + i);
		for (int k = 0; k < 2; k++) System.out.println("LODTEST trace looks " + (k == 0 ? "ours " : "real ") + looks.get(k).stream().filter(e -> !e.startsWith("OCEAN_FLOOR_WG")).limit(60).toList());
		if (System.getProperty("lodtest.dump") != null) {
			String[] q = System.getProperty("lodtest.dump").split(",");
			var t = new SeedTerrain(l);
			for (int y = Integer.parseInt(q[1]); y > Integer.parseInt(q[1]) - 9; y--) {
				var p = new net.minecraft.core.BlockPos(cx * 16 + Integer.parseInt(q[0]), y, cz * 16 + Integer.parseInt(q[2]));
				System.out.println("LODTEST trace why " + y + " " + l.getBlockState(p) + " " + t.why(p.getX(), y, p.getZ()));
			}
		}
		// In short: what came in which order, up there.
		for (var list : java.util.List.of(ours, real)) {
			var b = new StringBuilder();
			String last = "";
			int n = 0;
			for (String e : list) {
				if (Integer.parseInt(e.split(",")[1]) < l.getChunk(cx, cz).getHeight(Heightmap.Types.OCEAN_FLOOR_WG, 8, 8) - 30) continue;
				String kind = e.substring(e.indexOf('=') + 1);
				if (kind.equals(last)) n++;
				else {
					if (!last.isEmpty()) b.append(" x").append(n);
					b.append(' ').append(e);
					last = kind;
					n = 1;
				}
			}
			System.out.println("LODTEST trace order " + (list == ours ? "ours" : "real") + b);
		}
		System.out.println("LODTEST trace ours " + ours.subList(Math.max(0, i - 12), Math.min(ours.size(), i + 25)));
		System.out.println("LODTEST trace real " + real.subList(Math.max(0, at - 12), Math.min(real.size(), at + 25)));
	}

	/** Trees and the ground they stand on against real chunks. */
	private static void treeRules(ServerLevel l) {
		var terrain = new SeedTerrain(l);
		long[][] sum = new long[1][3];
		long start = System.nanoTime();
		var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
		int areas = 0;
		for (int a = ONLY.contains("treesonly-rules-more") ? 200 : ONLY.contains("treesonly-rules-third") ? 400 : 0, end = a + 200; a < end && areas < 14 && (System.nanoTime() - start) < 45_000_000_000L; a++) {
			int ax = a * 37 % 200 - 100 + a / 200 * 207, az = a * 71 % 200 - 100 + a / 200 * 95;
			if (terrain.trees(ax * 16, az * 16, 32).size() < 500) continue;
			areas++;
			var real = new java.util.HashMap<Integer, net.minecraft.world.level.block.Block>();
			for (int z = 0; z < 32; z++) for (int x = 0; x < 32; x++) {
				var c = l.getChunk(ax + (x >> 4), az + (z >> 4));
				int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
				for (int y = top; y > top - 40 && y > l.getMinY(); y--) {
					var s = c.getBlockState(pos.set(ax * 16 + x, y, az * 16 + z));
					if (s.is(net.minecraft.tags.BlockTags.LOGS) || s.is(net.minecraft.tags.BlockTags.LEAVES)) real.put(dev.seedhorizon.Voxels.pack(x, y, z), s.getBlock());
				}
			}
			{
				short[] h = terrain.placementGround((ax & ~3) * 16, (az & ~3) * 16);
				var hist = new java.util.TreeMap<Integer, Integer>();
				var where = new java.util.TreeMap<String, Integer>();
				var covers = new java.util.TreeMap<String, Integer>();
				for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
					int wx = (ax & ~3) * 16 + x, wz = (az & ~3) * 16 + z;
					var c = l.getChunk(wx >> 4, wz >> 4);
					int y = c.getHeight(Heightmap.Types.OCEAN_FLOOR, x & 15, z & 15);
					for (; y > l.getMinY(); y--) {
						var b = c.getBlockState(pos.set(wx, y, wz));
						if (!b.is(net.minecraft.tags.BlockTags.LOGS) && !b.is(net.minecraft.tags.BlockTags.LEAVES) && !b.getCollisionShape(l, pos).isEmpty()) break;
					}
					int d = h[z * 64 + x] - y - 1;
					var top = c.getBlockState(pos.set(wx, y, wz));
					var mine = terrain.coverAt(wx, wz);
					if (d == 0 && mine != null && mine.getBlock() != top.getBlock()) covers.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mine.getBlock()).getPath() + ">" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(top.getBlock()).getPath() + (y < 62 ? " wet" : ""), 1, Integer::sum);
					hist.merge(Math.clamp(d, -9, 9), 1, Integer::sum);
					if (Math.abs(d) > 2 && hist.values().stream().mapToInt(i -> i).sum() % 5 == 0) System.out.println("LODTEST rules off by " + d + " at " + wx + " " + (y + 1) + " " + wz + ": " + terrain.why(wx, y, wz));
					if (d != 0) where.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(c.getBlockState(pos.set(wx, y, wz)).getBlock()).getPath() + (y < 62 ? " wet" : ""), 1, Integer::sum);
				}
				System.out.println("LODTEST rules ground ours-real " + hist + " " + where + " covers ours>real " + covers);
			}
			var line = new StringBuilder();
			for (int k = 0; k < 1; k++) {
				var v = terrain.trees(ax * 16, az * 16, 32);
				var ours = new java.util.HashMap<Integer, net.minecraft.world.level.block.Block>();
				for (int i = 0; i < v.size(); i++) ours.put(v.pos.getInt(i), dev.seedhorizon.Looks.get(v.looks.getShort(v.kind.getShort(i))).state().getBlock());
				long same = real.entrySet().stream().filter(e -> ours.get(e.getKey()) == e.getValue()).count();
				sum[k][0] += real.size();
				sum[k][1] += ours.size();
				sum[k][2] += same;
				if (k == 0) {
					var odd = new java.util.TreeMap<String, Integer>();
					var name = (java.util.function.Function<net.minecraft.world.level.block.Block, String>) b -> net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
					for (int way = 0; way < 2; way++) {
						var from = way == 0 ? real : ours;
						var to = way == 0 ? ours : real;
						for (var e : from.entrySet()) {
							int p = e.getKey(), px = dev.seedhorizon.Voxels.x(p), py = dev.seedhorizon.Voxels.y(p), pz = dev.seedhorizon.Voxels.z(p);
							if (to.get(p) == e.getValue()) continue;
							boolean root = e.getValue().defaultBlockState().is(net.minecraft.tags.BlockTags.LOGS) && !from.containsKey(dev.seedhorizon.Voxels.pack(px, py - 1, pz));
							if (!root) continue;
							if (odd.size() < 40) {
								var here = l.getChunk(ax * 16 + px >> 4, az * 16 + pz >> 4);
								System.out.println("LODTEST rules tree " + (way == 0 ? "missing " : "extra ") + name.apply(e.getValue()) + " chunk " + here.getPos() + " at " + (px & 15) + "," + py + "," + (pz & 15));
							}
							pos.set(ax * 16 + px, py, az * 16 + pz);
							odd.merge((way == 0 ? "missing " : "extra ") + name.apply(e.getValue()) + " at " + name.apply(l.getBlockState(pos).getBlock()) + " on " + name.apply(l.getBlockState(pos.below()).getBlock()) + " in " + l.getBiome(pos).unwrapKey().get().identifier().getPath(), 1, Integer::sum);
						}
					}
					System.out.println("LODTEST rules odd " + odd);
				}
				line.append(" %s %d of %d right".formatted(k == 0 ? "ours" : "perfect ground", same, ours.size()));
			}
			System.out.println("LODTEST rules " + ax + "," + az + ": real " + real.size() + line);
		}
		for (long[] s : sum) System.out.printf("LODTEST rules total: real %d, ours %d (%+.0f%%), identical %.1f%%, right among ours %.1f%%%n", s[0], s[1], 100.0 * s[1] / s[0] - 100, 100.0 * s[2] / s[0], 100.0 * s[2] / s[1]);
	}

	/** Compares previewed trees with the ones in real chunks, block by block. */
	static void trees(ServerLevel l) {
		var terrain = new SeedTerrain(l);
		for (int[] at : new int[][]{{-4, 2}, {20, 30}, {60, -40}, {-90, 15}, {-30, 40}, {40, 60}, {-60, -60}, {100, 20}}) {
			// The game itself, coming from the other side.
			if ("reverse".equals(System.getProperty("lodtest.time"))) for (int z = 4; z >= -1; z--) for (int x = 4; x >= -1; x--) l.getChunk(at[0] + x, at[1] + z);
			long t0 = System.nanoTime();
			var v = terrain.trees(at[0] * 16, at[1] * 16, 64);
			long t1 = System.nanoTime();
			terrain.trees(at[0] * 16 + 128, at[1] * 16, 256);
			long t2 = System.nanoTime();
			var ours = new java.util.HashMap<Integer, String>();
			for (int i = 0; i < v.size(); i++) ours.put(v.pos.getInt(i), net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(dev.seedhorizon.Looks.get(v.looks.getShort(v.kind.getShort(i))).state().getBlock()).getPath());
			int[] off = new int[4];
			var dump = new StringBuilder();
			short[] h = terrain.placementGround(at[0] * 16, at[1] * 16);
			int real = 0, same = 0, near = 0, realLogs = 0, sameLogs = 0;
			var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
			var biomes = new java.util.TreeSet<String>();
			for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
				int wx = at[0] * 16 + x, wz = at[1] * 16 + z;
				var c = l.getChunk(wx >> 4, wz >> 4);
				int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, wx & 15, wz & 15);
				if ((x & 15) == 8 && (z & 15) == 8) biomes.add(l.getBiome(pos.set(wx, top, wz)).unwrapKey().get().identifier().getPath());
				int real0 = c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx & 15, wz & 15);
				while (real0 > l.getMinY() && (c.getBlockState(pos.set(wx, real0, wz)).is(net.minecraft.tags.BlockTags.LOGS) || c.getBlockState(pos).is(net.minecraft.tags.BlockTags.LEAVES) || c.getBlockState(pos).getCollisionShape(l, pos).isEmpty())) real0--;
				off[Math.min(3, Math.abs(real0 + 1 - h[z * 64 + x]))]++;
				for (int y = top; y > top - 40 && y > l.getMinY(); y--) {
					var s = c.getBlockState(pos.set(wx, y, wz));
					boolean log = s.is(net.minecraft.tags.BlockTags.LOGS);
					if (!log && !s.is(net.minecraft.tags.BlockTags.LEAVES)) continue;
					real++;
					if (log) realLogs++;
					dump.append(x).append(' ').append(y).append(' ').append(z).append(' ').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath()).append('\n');
					String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
					if (name.equals(ours.get(dev.seedhorizon.Voxels.pack(x, y, z)))) { same++; if (log) sameLogs++; }
					else if (name.equals(ours.get(dev.seedhorizon.Voxels.pack(x, y + 1, z))) || name.equals(ours.get(dev.seedhorizon.Voxels.pack(x, y - 1, z)))) near++;
				}
			}
			if (System.getProperty("lodtest.dump") != null) try {
				java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("lodtest.dump") + "." + at[0] + ".txt"), dump);
			} catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
			// Per chunk: which of our trunks, in the order they were placed, exist in the real world?
			for (int cz = 1; cz < 3; cz++) for (int cx = 1; cx < 3; cx++) {
				var c = l.getChunk(at[0] + cx, at[1] + cz);
				var one = terrain.treesOf(at[0] + cx, at[1] + cz);
				var line = new StringBuilder();
				int hit = 0, n = 0;
				for (int i = 0; i < one.size(); i++) {
					var b = dev.seedhorizon.Looks.get(one.looks.getShort(one.kind.getShort(i))).state();
					if (!b.is(net.minecraft.tags.BlockTags.LOGS)) continue;
					int p = one.pos.getInt(i);
					pos.set((at[0] + cx) * 16 + dev.seedhorizon.Voxels.x(p), dev.seedhorizon.Voxels.y(p), (at[1] + cz) * 16 + dev.seedhorizon.Voxels.z(p));
					boolean ok = l.getBlockState(pos).is(b.getBlock());
					n++;
					if (ok) hit++;
					if (!l.getBlockState(pos.below()).is(net.minecraft.tags.BlockTags.LOGS) && !ours.containsKey(dev.seedhorizon.Voxels.pack(pos.getX() - at[0] * 16, pos.getY() - 1, pos.getZ() - at[1] * 16))) line.append(String.format(" %s@%d,%d,%d=%s", net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath().replace("_log", ""), pos.getX() & 15, pos.getY(), pos.getZ() & 15, ok ? "ok" : "NO"));
				}
				var realBases = new StringBuilder();
				for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) for (int y = 60; y < 110; y++) {
					var b = c.getBlockState(pos.set(x, y, z));
					if (b.is(net.minecraft.tags.BlockTags.LOGS) && !c.getBlockState(pos.below()).is(net.minecraft.tags.BlockTags.LOGS)) realBases.append(String.format(" %s@%d,%d,%d", net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath().replace("_log", ""), x, y, z));
				}
				if (n > 0) System.out.println("LODTEST trunk order " + (at[0] + cx) + "," + (at[1] + cz) + ": " + hit + "/" + n + " ours:" + line + " | real:" + realBases);
			}
			System.out.printf("LODTEST trees %s: real %d blocks, ours %d, common share of both %.0f%%, identical %.0f%%, one block off %.0f%%, trunks identical %.0f%%; ground off by 0/1/2/3+: %s; %.1f ms for 4x4 chunks cold, %.1f ms for 16x16%n", biomes, real, v.size(), 100.0 * same / Math.max(1, real + v.size() - same), 100.0 * same / Math.max(1, real), 100.0 * near / Math.max(1, real), 100.0 * sameLogs / Math.max(1, realLogs), java.util.Arrays.toString(off), (t1 - t0) / 1e6, (t2 - t1) / 1e6);
		}
	}

	private static void densityCost(ServerLevel l) {
		var random = l.getChunkSource().randomState();
		var router = ((net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator) l.getChunkSource().getGenerator()).generatorSettings().value().noiseRouter();
		var cheese = l.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.DENSITY_FUNCTION).getOrThrow(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DENSITY_FUNCTION, net.minecraft.resources.Identifier.withDefaultNamespace("overworld/sloped_cheese"))).value();
		for (int round = 0; round < 3; round++) for (var f : java.util.Map.of("final", router.finalDensity(), "cheese", cheese).entrySet()) for (int n : new int[]{9, 18}) {
			long t = System.nanoTime();
			for (int i = 0; i < 8; i++) {
				var v = new net.minecraft.world.level.levelgen.densityfunction.DensityVolume(n, 10, n, 20000 + i * 400, 40, 9000, 4, 8, 4);
				random.getSampler(f.getValue()).sampleVolume(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED, net.minecraft.world.level.levelgen.densityfunction.DensityBuffer.createUnpooled(v.size()), v);
			}
			System.out.printf("LODTEST density %s %dx10x%d: %.2f ms%n", f.getKey(), n, n, (System.nanoTime() - t) / 8e6);
		}
	}

	/** What does a column cost in the End, and does its height matter? */
	private static void endSpeed(ServerLevel l) {
		var terrain = new SeedTerrain(l);
		var random = l.getChunkSource().randomState();
		var density = ((net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator) l.getChunkSource().getGenerator()).generatorSettings().value().noiseRouter().finalDensity();
		for (int round = 0; round < 2; round++) for (int[] c : new int[][]{{1, 8}, {8, 16}, {16, 8}}) {
			long t = System.nanoTime();
			for (int i = 0; i < 3; i++) {
				var v = new net.minecraft.world.level.levelgen.densityfunction.DensityVolume(66, c[0], 66, 5000 + i * 3000, c[0] == 1 ? 56 : 0, 4000, 16, c[1], 16);
				random.getSampler(density).sampleVolume(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED, net.minecraft.world.level.levelgen.densityfunction.DensityBuffer.createUnpooled(v.size()), v);
			}
			System.out.printf("LODTEST end density, %d layers: %.1f ms%n", c[0], (System.nanoTime() - t) / 3e6);
		}
		for (int step : new int[]{1, 4, 16, 128}) {
			long t = System.nanoTime();
			for (int i = 0; i < 2; i++) terrain.tile(5000 + i * 3000, 4000, step, true);
			System.out.printf("LODTEST end tile step %d: %.1f ms%n", step, (System.nanoTime() - t) / 2e6);
		}
	}

	private static void accuracy(ServerLevel l) {
		var terrain = new SeedTerrain(l);
		for (int step : new int[]{1, 2, 4, 16, 128}) {
			long t = System.nanoTime();
			for (int i = 0; i < 4; i++) terrain.heights(20000 + i * 5000, 7000, step, 66, 66);
			long t2 = System.nanoTime();
			for (int i = 0; i < 4; i++) terrain.estimate(20000 + i * 5000, 7000, step, 66, 66);
			long t3 = System.nanoTime();
			for (int i = 0; i < 4; i++) terrain.tile(20000 + i * 5000, 7000, step, true);
			System.out.printf("LODTEST step %d per tile: heights %.1f ms, of that estimate %.1f ms, everything %.1f ms%n", step, (t2 - t) / 4e6, (t3 - t2) / 4e6, (System.nanoTime() - t3) / 4e6);
		}
		double err = 0, est = 0, bias = 0;
		int n = 0, off = 0;
		for (int c = 0; c < 24; c++) {
			int cx = 300 + c * 13, cz = -200 + c * 9;
			var chunk = l.getChunk(cx, cz);
			short[] h = terrain.heights(cx * 16, cz * 16, 1, 16, 16);
			float[] e = terrain.estimate(cx * 16, cz * 16, 1, 16, 16);
			for (int i = 0; i < 256; i++) {
				int real = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, i & 15, i >> 4) + 1, d = Math.abs(h[i] - real);
				err += d;
				est += Math.abs(e[i] - real);
				bias += e[i] - real;
				if (d > 2) off++;
				n++;
			}
		}
		System.out.printf("LODTEST height error: mean %.2f, %.1f%% off by more than 2; estimate mean %.1f bias %.1f%n", err / n, 100.0 * off / n, est / n, bias / n);
		if (err / n > 1.5) throw new AssertionError("Seed terrain does not match real chunks: mean error " + err / n);
	}
}
