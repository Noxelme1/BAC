package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Veil;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;

/** Frame rate with and without the world border as distance, with and without curvature, from the ground and from high up. -Plodtest.big=true: 2560 x 1440. */
final class MixTest {
	static final LongArrayList FRAMES = new LongArrayList();
	private static final String[] SPOTS = {"ground 600 90 600 180 3", "high 600 220 600 180 8"};

	/** Time on the graphics card for the distant land and its water, from timestamps around them. Results are fetched some frames later. */
	private static com.mojang.renderpearl.api.commands.GpuQueryPool pool;
	private static final int RING = 64;
	private static final long[] ASKED = new long[RING * 4];
	private static long round;
	/** The card counts in steps of 10 ns on Vulkan (AMD), in ns on OpenGL. */
	private static final int TICK = 10;
	private static final LongArrayList CARD = new LongArrayList(), SEA = new LongArrayList();
	private static boolean fly;
	private static final java.util.concurrent.ConcurrentHashMap<String, Integer> STUCK = new java.util.concurrent.ConcurrentHashMap<>();
	private static final long[] GC = new long[2];
	private static volatile long moved;

	static void stamp(com.mojang.renderpearl.api.commands.RenderPass pass, int which) {
		if (pool == null) pool = com.mojang.blaze3d.systems.RenderSystem.getDevice().createTimestampQueryPool(RING * 4);
		if (which == 0) round++;
		int at = (int) (round % RING) * 4 + which;
		// This pair is the oldest one, by now finished.
		if ((which & 1) == 0 && ASKED[at + 1] == round - RING && round > RING) {
			var from = pool.getValue(at);
			var to = pool.getValue(at + 1);
			if (from.isPresent() && to.isPresent()) (which == 0 ? CARD : SEA).add(to.getAsLong() - from.getAsLong());
		}
		ASKED[at] = round;
		pass.writeTimestamp(pool, at);
	}

	private static double median(LongArrayList l) {
		if (l.isEmpty()) return 0;
		long[] a = l.toLongArray();
		java.util.Arrays.sort(a);
		return a[a.length / 2] / 1e6;
	}

	private record Way(String name, int distance, Config.Curvature curve) {}

	static void run(ClientGameTestContext ctx) {
		var own = Config.INSTANCE;
		System.out.println("LODTEST settings as loaded: pixels " + own.pixels + ", curvature " + own.curvature + ", planet " + own.planet() + ", refine " + own.refine + ", auto " + own.auto + ", distance " + own.distance);
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		LevelExtractionEvents.END_EXTRACTION.register(c -> {
			long now = System.nanoTime();
			FRAMES.add(now);
			var p = net.minecraft.client.Minecraft.getInstance().player;
			if (fly && p != null) p.setPos(p.getX(), p.getY(), p.getZ() + 33 * Math.min(.1, (now - moved) / 1e9));
			moved = now;
		});
		ctx.runOnClient(mc -> LodRenderer.timer = MixTest::stamp);
		// Says what the picture is waiting for when it takes long.
		var render = ctx.computeOnClient(mc -> Thread.currentThread());
		var watch = new Thread(() -> {
			while (true) try {
				Thread.sleep(5);
				if (System.nanoTime() - moved < 25_000_000) continue;
				STUCK.merge(java.util.Arrays.stream(render.getStackTrace()).limit(60).map(e -> e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1) + "." + e.getMethodName()).filter(x -> !x.matches("(Unsafe|LockSupport|ForkJoinPool|Phaser.QNode).*")).limit(5).collect(java.util.stream.Collectors.joining(" < ")), 1, Integer::sum);
			} catch (InterruptedException e) { return; }
		});
		watch.setDaemon(true);
		watch.start();
		var ways = new Way[]{
			new Way("border, flat", Config.BORDER, Config.Curvature.OFF), new Way("border, curved", Config.BORDER, Config.Curvature.OWN),
			new Way("border, earth", Config.BORDER, Config.Curvature.OWN), new Way("border, moon", Config.BORDER, Config.Curvature.OWN),
			new Way("1024 chunks, flat", 1024, Config.Curvature.OFF), new Way("1024 chunks, curved", 1024, Config.Curvature.OWN)};
		String only = System.getProperty("lodtest.part", "");
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			PortalTest.pack(ctx);
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("gamerule advance_time false");
			sp.getServer().runCommand("time set noon");
			for (var w : ways) {
				if (!only.isEmpty() && !w.name.replace(" ", "").contains(only)) continue;
				ctx.runOnClient(mc -> {
					Mine.use(mc);
					Config.INSTANCE.pixels = 16.07f / Float.parseFloat(System.getProperty("lodtest.sharpness", "5"));
					Config.INSTANCE.refine = Boolean.getBoolean("lodtest.refine");
					Config.INSTANCE.distance = w.distance;
					Config.INSTANCE.curvature = w.curve;
					if (w.name.endsWith("curved")) Config.INSTANCE.bend(10_000);
					if (w.name.endsWith("earth")) Config.INSTANCE.bend(6_371_000);
					if (w.name.endsWith("moon")) Config.INSTANCE.bend(1_737_000);
					Config.INSTANCE.auto = false;
					SeedHorizon.settingsChanged();
				});
				for (String s : SPOTS) {
					String[] q = s.split(" ", 2);
					sp.getServer().runCommand("tp @a " + q[1]);
					ctx.waitTicks(20);
					long t = System.nanoTime();
					for (int i = 0, done = 0; i < 1600 && done < 10; i++) {
						// The numbers are only counted anew with every choice of tiles.
						done = ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0 || SeedHorizon.lods().extra > 0 || !mc.levelRenderer.hasRenderedAllSections()) ? 0 : done + 1;
						ctx.waitTick();
						if (i % 100 == 99) System.out.println("LODTEST after " + i / 20 + " s: " + ctx.computeOnClient(mc -> SeedHorizon.lods().waiting() + ", sections done " + mc.levelRenderer.hasRenderedAllSections()));
					}
					say(ctx, w.name + ", " + q[0] + ", built after %.0f s".formatted((System.nanoTime() - t) / 1e9), 80);
					for (int i = 1; i <= Integer.getInteger("lodtest.series", 0); i++) {
						say(ctx, "series " + i + " with " + ctx.computeOnClient(mc -> SeedHorizon.lods().queued() + " waiting " + SeedHorizon.lods().inSight() + " in sight"), 100);
						ctx.waitTicks(100);
					}
					if (Boolean.getBoolean("lodtest.card")) {
						for (int i = 0; i < 1200 && ctx.computeOnClient(mc -> SeedHorizon.lods().inSight() > 0); i++) ctx.waitTick();
						ctx.waitTicks(60);
						for (int m : new int[]{0, 1, 2, 0}) {
							ctx.runOnClient(mc -> {
								Veil.off = m == 1;
								LodRenderer.levels = m == 2 ? 0 : -1;
							});
							say(ctx, new String[]{"  as it is", "  hidden drawn too", "  nothing"}[m], 60);
						}
						ctx.runOnClient(mc -> {
							Veil.off = false;
							LodRenderer.levels = -1;
						});
						if (Boolean.getBoolean("lodtest.dump")) for (int l = 0; l < 13; l++) {
							int k = 1 << l;
							ctx.runOnClient(mc -> LodRenderer.levels = k);
							say(ctx, "  only cells of " + k, 40);
						}
						ctx.runOnClient(mc -> LodRenderer.levels = -1);
					}
					if (Boolean.getBoolean("lodtest.dump") && (w.distance == Config.BORDER || only.contains("1024"))) for (int l = 1; l < 13; l++) {
						int k = (1 << l) - 1;
						ctx.runOnClient(mc -> LodRenderer.levels = k);
						say(ctx, "  only cells up to " + (1 << l - 1) + " blocks", 30);
					}
					ctx.runOnClient(mc -> LodRenderer.levels = -1);
					if (Integer.getInteger("lodtest.stay", 0) > 0 && q[0].equals("high")) {
						// As fast as with an elytra and rockets, over land not seen before.
						ctx.runOnClient(mc -> fly = true);
						for (int i = 1; i <= Integer.getInteger("lodtest.stay"); i++) {
							int m = i % 6 == 0 ? 1 : 0;
							boolean off = i % 6 >= 3 && Boolean.getBoolean("lodtest.card");
							ctx.runOnClient(mc -> {
								LodRenderer.levels = m == 1 ? 0 : -1;
								Veil.off = off;
							});
							say(ctx, w.name + ", flying, part " + i + " mode " + m + (off ? " hidden drawn too" : ""), 100);
						}
						ctx.runOnClient(mc -> {
							fly = false;
							Veil.off = false;
						});
					}
					ctx.takeScreenshot("lod-mix-" + w.name.replaceAll("[, ]+", "-") + "-" + q[0]);
				}
			}
			if (!only.isEmpty() && !only.contains("off")) return;
			ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
			for (String s : SPOTS) {
				sp.getServer().runCommand("tp @a " + s.split(" ", 2)[1]);
				ctx.waitTicks(40);
				for (int i = 0; i < 4; i++) say(ctx, "no distant land, " + s.split(" ")[0], 60);
			}
			ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
		}
	}

	static void say(ClientGameTestContext ctx, String name, int ticks) {
		ctx.waitTicks(5);
		ctx.runOnClient(mc -> {
			FRAMES.clear();
			STUCK.clear();
			CARD.clear();
			SEA.clear();
			java.util.Arrays.fill(SeedHorizon.CPU, 0);
		});
		ctx.waitTicks(ticks);
		System.out.println("LODTEST mix " + name + ": " + ctx.computeOnClient(mc -> {
			int n = FRAMES.size() - 1;
			double[] d = new double[n];
			for (int i = 0; i < n; i++) d[i] = (FRAMES.getLong(i + 1) - FRAMES.getLong(i)) / 1e6;
			double all = java.util.Arrays.stream(d).sum();
			var slow = new StringBuilder();
			for (int i = 0; i < n; i++) if (d[i] > 10) slow.append(" %.0f".formatted(d[i]));
			long gcs = 0, gcMs = 0;
			for (var g : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
				gcs += g.getCollectionCount();
				gcMs += g.getCollectionTime();
			}
			System.out.printf("LODTEST long frames in ms:%s; garbage collections since last time %d, %d ms%n", slow, gcs - GC[0], gcMs - GC[1]);
			GC[0] = gcs;
			GC[1] = gcMs;
			STUCK.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(3).forEach(e -> System.out.println("LODTEST stuck " + e.getValue() * 5 + " ms: " + e.getKey()));
			java.util.Arrays.sort(d);
			var c = SeedHorizon.CPU;
			var l = SeedHorizon.lods();
			return "%.0f fps (1%% low %.0f, middle %.2f ms, card %.2f + %.2f ms) at %dx%d, CPU ms: pick %.2f prepare %.2f draw %.2f; %,d quads, %d tiles of %d chosen, %d behind hills, %d + %d parts veiled, %d draws, range %.0f, quads by level %s, %s".formatted(n / all * 1000, 1000 / d[(int) (n * .99)], d[n / 2], median(CARD) * TICK, median(SEA) * TICK,
				mc.gameRenderer.mainRenderTarget().width, mc.gameRenderer.mainRenderTarget().height, c[0] / 1e6 / n, c[1] / 1e6 / n, c[2] / 1e6 / n, LodRenderer.quads, LodRenderer.drawn, l == null ? 0 : l.visible.size(), LodRenderer.behindHills, Veil.tiles, Veil.parts,
				LodRenderer.draws(), l == null ? 0 : l.range, java.util.Arrays.toString(java.util.Arrays.copyOf(LodRenderer.BY_STEP, 20)), l == null ? "" : l.shown());
		}));
	}
}
