package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.Mesher;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Veil;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;

/** What columns of one pixel cost, once all of them are there. lodtest.spots: height,pitch;... lodtest.part=split: by kind of face and level. */
final class PxTest {
	private static boolean turning;
	private static volatile long moved;
	private static final java.util.concurrent.ConcurrentHashMap<String, Integer> STUCK = new java.util.concurrent.ConcurrentHashMap<>();

	/** Says what the picture is waiting for when it takes long. */
	private static void watch(Thread render) {
		var watch = new Thread(() -> {
			while (true) try {
				Thread.sleep(3);
				if (System.nanoTime() - moved < Integer.getInteger("lodtest.stuck", 16) * 1_000_000L) continue;
				STUCK.merge(java.util.Arrays.stream(render.getStackTrace()).limit(60).map(e -> e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1) + "." + e.getMethodName() + (e.getClassName().startsWith("dev.seedhorizon") ? ":" + e.getLineNumber() : "")).filter(x -> !x.matches("(Unsafe|LockSupport|ForkJoinPool|Phaser.QNode|JNI).*")).limit(3).collect(java.util.stream.Collectors.joining(" < ")), 1, Integer::sum);
			} catch (InterruptedException e) { return; }
		});
		watch.setDaemon(true);
		watch.start();
	}

	/** Time on the graphics card: up to 5 kinds of draws per picture, each with a stamp before and after. */
	private static com.mojang.renderpearl.api.commands.GpuQueryPool pool;
	private static final int RING = 32;
	private static final long[] ASKED = new long[RING * 40];
	private static long picture;
	private static int kind;
	static final it.unimi.dsi.fastutil.longs.LongArrayList CARD = new it.unimi.dsi.fastutil.longs.LongArrayList();

	static void stamp(com.mojang.renderpearl.api.commands.RenderPass pass, int which) {
		if (pool == null) pool = com.mojang.blaze3d.systems.RenderSystem.getDevice().createTimestampQueryPool(RING * 40);
		if (LodRenderer.frames != picture) {
			picture = LodRenderer.frames;
			kind = 0;
			int from = (int) (picture % RING) * 40;
			long first = Long.MAX_VALUE, last = 0;
			for (int k = 0; k < 40; k++) if (ASKED[from + k] == picture - RING) {
				var v = pool.getValue(from + k);
				if (v.isEmpty()) continue;
				first = Math.min(first, v.getAsLong());
				last = Math.max(last, v.getAsLong());
			}
			if (last > 0) CARD.add(last - first);
		}
		if (kind > 39) return;
		int at = (int) (picture % RING) * 40 + kind++;
		ASKED[at] = picture;
		pass.writeTimestamp(pool, at);
	}

	private static long cpu;
	private static final com.sun.management.ThreadMXBean THREADS = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();

	private static void say(ClientGameTestContext ctx, String name, int ticks) {
		ctx.waitTicks(5);
		ctx.runOnClient(mc -> {
			MixTest.FRAMES.clear();
			CARD.clear();
			STUCK.clear();
			LodRenderer.calls = 0;
			java.util.Arrays.fill(SeedHorizon.CPU, 0);
			cpu = THREADS.getCurrentThreadCpuTime();
		});
		ctx.waitTicks(ticks);
		System.out.println("LODTEST busy " + name + ": render thread " + ctx.computeOnClient(mc -> "%.2f ms a picture".formatted((THREADS.getCurrentThreadCpuTime() - cpu) / 1e6 / (MixTest.FRAMES.size() - 1))));
		STUCK.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(16).forEach(e -> System.out.println("LODTEST stuck " + e.getValue() + " times: " + e.getKey()));
		System.out.println("LODTEST px " + name + ": " + ctx.computeOnClient(mc -> {
			int n = MixTest.FRAMES.size() - 1;
			double[] d = new double[n];
			for (int i = 0; i < n; i++) d[i] = (MixTest.FRAMES.getLong(i + 1) - MixTest.FRAMES.getLong(i)) / 1e6;
			java.util.Arrays.sort(d);
			long[] g = CARD.toLongArray();
			java.util.Arrays.sort(g);
			var c = SeedHorizon.CPU;
			// The card also works for other programs, so the quarter of pictures that was disturbed least says most.
			return "%.0f fps, frame ms quarter %.2f middle %.2f worst hundredth %.1f, card ms quarter %.2f middle %.2f, own CPU ms pick %.2f prepare %.2f draw %.2f; %,d quads, %d tiles of %d, veiled %d + %d (answers after %d ms), %d draws in %d calls, %d MB on the card, %d MB free".formatted(1000 / d[n / 2], d[n / 4], d[n / 2], d[(int) (n * .99)],
				g.length == 0 ? 0 : g[g.length / 4] / 1e5, g.length == 0 ? 0 : g[g.length / 2] / 1e5, c[0] / 1e6 / n, c[1] / 1e6 / n, c[2] / 1e6 / n, LodRenderer.quads, LodRenderer.drawn, SeedHorizon.lods().visible.size(), Veil.tiles, Veil.parts, Veil.took / 1_000_000, LodRenderer.draws(), LodRenderer.calls / Math.max(1, n), dev.seedhorizon.LodManager.memory >> 20, SeedHorizon.lods().freeOnCard() >> 20);
		}));
	}

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(Integer.getInteger("lodtest.near", 8));
			if (Boolean.getBoolean("lodtest.fullleaves")) mc.options.cutoutLeaves().set(false);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(260);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "1"));
			Config.INSTANCE.auto = Config.INSTANCE.refine = false;
			LodRenderer.timer = PxTest::stamp;
		});
		LevelExtractionEvents.END_EXTRACTION.register(c -> {
			MixTest.FRAMES.add(moved = System.nanoTime());
			var p = net.minecraft.client.Minecraft.getInstance().player;
			if (turning && p != null) p.setYRot(p.getYRot() + .3f);
		});
		watch(ctx.computeOnClient(mc -> Thread.currentThread()));
		ctx.getInput().resizeWindow(Integer.getInteger("lodtest.wide", 2560), Integer.getInteger("lodtest.wide", 2560) * 9 / 16);
		String seed = System.getProperty("lodtest.seed", "1234");
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(seed.startsWith("@") ? UpTest.read(seed.substring(1)) : seed)).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set noon"}) sp.getServer().runCommand(c);
			ctx.waitTicks(40);
			PortalTest.pack(ctx);
			ctx.getInput().resizeWindow(Integer.getInteger("lodtest.wide", 2560), Integer.getInteger("lodtest.wide", 2560) * 9 / 16);
			ctx.runOnClient(mc -> {
				if (System.getProperty("lodtest.curve", "").equals("OFF")) Config.INSTANCE.curvature = Config.Curvature.OFF;
				else Config.INSTANCE.bend(1_737_000);
				Config.INSTANCE.distance = Config.BORDER;
				SeedHorizon.settingsChanged();
			});
			int n = 0;
			for (String spot : System.getProperty("lodtest.spots", "90,3;300,20;3000,40").split(";")) {
				double[] p = java.util.Arrays.stream(spot.split(",")).mapToDouble(Double::parseDouble).toArray();
				sp.getServer().runCommand("tp @a 600 " + (long) p[0] + " 600 " + (p.length > 2 ? p[2] : -45) + " " + p[1]);
				if (p.length > 3) sp.getServer().runCommand("time set " + (long) p[3]);
				if (p.length > 5) ctx.waitTicks(60);
				if (p.length > 5) mobs(sp.getServer(), (long) p[0], p[5] > 1);
				if (p.length > 4 && p[4] > 0) for (String c : new String[]{"setblock 600 " + ((long) p[0] - 1) + " 600 barrier", "gamemode creative @a", "item replace entity @a weapon.mainhand with diamond_sword"}) sp.getServer().runCommand(c);
				ctx.waitTicks(20);
				long t = System.nanoTime();
				double seen = 0;
				int most = Integer.getInteger("lodtest.wait", 120) * 20, calm = 0;
				for (int i = 0; i < most && calm < 10; i++) {
					if (seen == 0 && ctx.computeOnClient(mc -> SeedHorizon.lods().sharp())) seen = 1 + (System.nanoTime() - t) / 1e9;
					calm = ctx.computeOnClient(mc -> SeedHorizon.lods().busy()) ? 0 : calm + 1;
					ctx.waitTick();
				}
				System.out.printf("LODTEST px spot %s: sharp after %.1f s, everything after %.1f s, %s%n", spot, seen, 1 + (System.nanoTime() - t) / 1e9, ctx.computeOnClient(mc -> SeedHorizon.lods().waiting()));
				say(ctx, spot + " as it is", 80);
				ctx.takeScreenshot("lod-px-" + n++);
				if (System.getProperty("lodtest.part", "").equals("ab")) for (int i = 0; i < 3; i++) {
					ctx.runOnClient(mc -> LodRenderer.solid = true);
					say(ctx, spot + " before", 50);
					if (i == 1) ctx.takeScreenshot("ab-" + (n - 1) + "b");
					ctx.runOnClient(mc -> LodRenderer.solid = false);
					say(ctx, spot + " after", 50);
					if (i == 1) ctx.takeScreenshot("ab-" + (n - 1) + "a");
				}
				if (System.getProperty("lodtest.part", "").equals("veil")) for (int i = 0; i < 3; i++) {
					ctx.runOnClient(mc -> Veil.off = true);
					say(ctx, spot + " all of it", 50);
					if (i == 1) ctx.takeScreenshot("lod-px-all-" + (n - 1));
					ctx.runOnClient(mc -> Veil.off = false);
					say(ctx, spot + " without hidden", 50);
					if (i == 1) ctx.takeScreenshot("lod-px-some-" + (n - 1));
				}
				if (System.getProperty("lodtest.part", "").startsWith("hold")) {
					System.out.println("LODTEST px holds " + ctx.computeOnClient(mc -> SeedHorizon.lods().memoryUse() + "; card" + dev.seedhorizon.CardMemory.all()));
					boolean go = System.getProperty("lodtest.part").equals("holdgo");
					ctx.waitTicks(go ? 100 : 500);
					System.out.println("LODTEST px rested " + ctx.computeOnClient(mc -> SeedHorizon.lods().memoryUse() + "; card" + dev.seedhorizon.CardMemory.all()));
					if (Boolean.getBoolean("org.lwjgl.util.DebugAllocator")) System.out.println(LeakTest.everything());
					if (!go) ctx.waitTicks(700);
					for (int far : new int[]{100, 100, 100, 300, 300, 1000, 1000}) {
						sp.getServer().runCommand("tp @a ~" + far + " ~ ~");
						ctx.waitTicks(4);
						long from = System.nanoTime();
						double sharp = 0;
						for (int i = 0, quiet = 0; (sharp == 0 || i < 160) && i < 1200 && quiet < 6; i++) {
							if (sharp == 0 && ctx.computeOnClient(mc -> SeedHorizon.lods().sharp())) sharp = .2 + (System.nanoTime() - from) / 1e9;
							quiet = ctx.computeOnClient(mc -> SeedHorizon.lods().busy()) ? 0 : quiet + 1;
							ctx.waitTick();
						}
						System.out.printf("LODTEST px went %d on: sharp after %.1f s, everything after %.1f s%n", far, sharp, .2 + (System.nanoTime() - from) / 1e9);
					}
				}
				// A block of leaves right in front, where every hidden face counts. Only with -Dlodtest.part=foliagecube.
				if (System.getProperty("lodtest.part", "").equals("foliagecube")) {
					for (String c : new String[]{"fill 590 80 570 610 105 605 air", "fill 597 90 588 603 96 594 spruce_leaves[persistent=true]", "tp @a 601.5 92 597 160 -5"}) sp.getServer().runCommand(c);
					ctx.waitTicks(40);
				}
				if (System.getProperty("lodtest.part", "").startsWith("foliage")) for (int i = 0; i < 4; i++) {
					int way = i % 3;
					ctx.runOnClient(mc -> {
						Config.INSTANCE.foliage = dev.seedhorizon.Foliage.Way.values()[way];
						dev.seedhorizon.Foliage.counting = true;
						dev.seedhorizon.Foliage.FACES.reset();
						dev.seedhorizon.Foliage.ASKED.reset();
						dev.seedhorizon.Foliage.LEFT.reset();
						LodRenderer.levels = 0;
						mc.levelExtractor.allChanged();
					});
					ctx.waitTicks(200);
					say(ctx, spot + " foliage " + way, 60);
					System.out.printf("LODTEST foliage way %d: %,d asked, %,d left out, %,d faces in all%n", way, dev.seedhorizon.Foliage.ASKED.sum(), dev.seedhorizon.Foliage.LEFT.sum(), dev.seedhorizon.Foliage.FACES.sum());
					ctx.takeScreenshot("foliage-" + (n - 1) + "-" + i);
				}
				if (System.getProperty("lodtest.part", "").equals("near")) for (int land = 0; land < 2; land++) {
					int levels = land == 0 ? 0 : -1;
					ctx.runOnClient(mc -> LodRenderer.levels = levels);
					for (int i = 0; i < 6; i++) {
						boolean game = i % 2 == 0;
						ctx.runOnClient(mc -> dev.seedhorizon.Nearby.off = game);
						say(ctx, spot + (land == 0 ? " only real chunks," : " everything,") + (game ? " the game's way" : " our way"), 40);
						if (i > 3) ctx.takeScreenshot("near-" + (n - 1) + "-" + land + (game ? "a" : "b"));
					}
					turning = true;
					for (int i = 0; i < 4; i++) {
						boolean game = i % 2 == 0;
						ctx.runOnClient(mc -> dev.seedhorizon.Nearby.off = game);
						say(ctx, spot + (land == 0 ? " only real chunks," : " everything,") + " turning," + (game ? " the game's way" : " our way"), 60);
					}
					turning = false;
				}
				if (System.getProperty("lodtest.part", "").equals("switch")) for (int i = 0; i < 4; i++) {
					boolean on = i % 2 == 1;
					ctx.runOnClient(mc -> net.irisshaders.iris.api.v0.IrisApi.getInstance().getConfig().setShadersEnabledAndApply(on));
					ctx.waitTicks(20);
					ctx.waitFor(mc -> !SeedHorizon.lods().busy(), 1200);
					ctx.waitTicks(40);
					say(ctx, spot + (on ? " pack on" : " pack off"), 40);
					ctx.takeScreenshot("lod-px-switch-" + i);
				}
				ctx.waitTicks(100);
				say(ctx, spot + " later", 100);
				turning = true;
				say(ctx, spot + " turning", 80);
				turning = false;
				if (!System.getProperty("lodtest.part", "").equals("split")) continue;
				ctx.runOnClient(mc -> LodRenderer.levels = 0);
				say(ctx, spot + " nothing", 40);
				ctx.runOnClient(mc -> LodRenderer.levels = -1);
				var fog = Config.INSTANCE.fog;
				ctx.runOnClient(mc -> Config.INSTANCE.fog = Config.Fog.FOG);
				say(ctx, spot + " solid", 60);
				ctx.runOnClient(mc -> Config.INSTANCE.fog = fog);
				ctx.runOnClient(mc -> kinds());
				ctx.waitTicks(20);
			}
		}
	}

	private static int level(int step) { return Integer.numberOfTrailingZeros(step); }

	/** Faces per level: up, sides, plants, inside; and what of it nobody needs. */
	private static void kinds() {
		int[][] all = new int[16][Mesher.GROUPS];
		int[] tiles = new int[16];
		for (var t : SeedHorizon.lods().visible) {
			if (t.mesh == null || t.mesh.opaqueParts == null) continue;
			tiles[level(t.step)]++;
			for (int g = 0; g < Mesher.GROUPS; g++) all[level(t.step)][g] += t.mesh.opaqueParts[(g + 1) * Mesher.PARTS2] - t.mesh.opaqueParts[g * Mesher.PARTS2];
		}
		for (int l = 0; l < 16; l++) if (tiles[l] > 0) System.out.printf("LODTEST kinds step %d: %d tiles, faces per cell: up %.2f, sides %.2f, down %.2f, plants %.2f, inside %.2f%n", 1 << l, tiles[l], all[l][2] / 4096. / tiles[l], (all[l][0] + all[l][1] + all[l][3] + all[l][4]) / 4096. / tiles[l], all[l][5] / 4096. / tiles[l], all[l][6] / 4096. / tiles[l], all[l][7] / 4096. / tiles[l]);
	}

	/** A stage with a mob of many kinds each, looking at the camera to the east of which they stand; or many that walk about. */
	private static void mobs(net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server, long y, boolean many) {
		String[] kinds = "zombie cow creeper enderman spider chicken villager iron_golem wolf slime horse warden sheep pig bee skeleton".split(" ");
		server.runCommand("difficulty easy");
		server.runCommand("fill 603 " + (y - 3) + " 588 635 " + (y - 3) + " 612 smooth_stone");
		if (many) for (int i = 0; i < 300; i++) server.runCommand("summon cow " + (606 + i % 25) + " " + (y - 2) + " " + (590 + i / 25 * 1.7));
		else {
			for (int i = 0; i < kinds.length; i++) server.runCommand("summon " + kinds[i] + " " + (606 + i / 8 * 5) + " " + (y - 2) + " " + (591 + i % 8 * 2.6) + " {NoAI:1b,Rotation:[90f,0f],PersistenceRequired:1b}");
			server.runCommand("summon armor_stand 604.5 " + (y - 2) + " 600 {Rotation:[90f,0f]}");
			server.runCommand("summon ender_dragon 634 " + (y + 4) + " 600 {NoAI:1b,Rotation:[-90f,0f]}");
		}
	}
}
