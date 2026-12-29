package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.loader.api.FabricLoader;

/** The player's own settings, seed and explored chunks at the places from their screenshots: speed, popping, zoom. */
final class BenchTest {
	private static final LongArrayList FRAMES = new LongArrayList();
	private static Set<Long> last = new HashSet<>();
	private static final HashMap<Long, Long> GONE = new HashMap<>();
	private static int flips;
	private static long picks;

	static void run(ClientGameTestContext ctx) throws Exception {
		Path data = FabricLoader.getInstance().getGameDir().toAbsolutePath().resolve("../../" + System.getProperty("lodtest.dump", "serverdata")).normalize();
		String seed = Files.readString(data.resolve("seeds.txt")).trim().split("\\s+")[0];
		Path to = FabricLoader.getInstance().getGameDir().resolve("seedhorizon/New World/minecraft_overworld");
		Files.createDirectories(to);
		try (var l = Files.list(data)) {
			for (Path p : l.filter(f -> f.toString().endsWith(".bin")).toList()) Files.copy(p, to.resolve(p.getFileName()));
		}
		var mine = new com.google.gson.Gson().fromJson(Files.readString(data.resolve("seedhorizon.json")), Config.class);
		LevelExtractionEvents.END_EXTRACTION.register(c -> frame());
		ctx.runOnClient(mc -> {
			Config.INSTANCE = mine;
			Config.INSTANCE.forceVulkan = false;
			mc.options.renderDistance().set(24);
			mc.options.simulationDistance().set(5);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (TestSingleplayerContext sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(seed)).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("time set " + System.getProperty("lodtest.time", "noon"));
			String view = System.getProperty("lodtest.spots", "");
			if (!view.isEmpty()) {
				ctx.runOnClient(mc -> mc.options.renderDistance().set(4));
				sp.getServer().runCommand("tp @a " + view);
				for (String z : new String[]{"1", "2", "4", "8"}) {
					System.setProperty("lodtest.zoom", z);
					ctx.waitTicks(20);
					settle(ctx, 200);
					ctx.takeScreenshot("lod-view-" + z);
					measure(ctx, "view zoom " + z, 20);
				}
				ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
				ctx.waitTicks(10);
				measure(ctx, "view without LODs", 20);
				return;
			}
			if (System.getProperty("lodtest.part", "").equals("calm")) {
				// What it costs once everything is built.
				sp.getServer().runCommand("tp @a 7300 120 12100 -60 5");
				ctx.waitTicks(20);
				for (int i = 0; i < 700 && ctx.computeOnClient(mc -> SeedHorizon.lods().reach < SeedHorizon.lods().fullReach() || SeedHorizon.lods().extra > 0); i++) ctx.waitTick();
				measure(ctx, "calm still", 60);
				System.out.println("LODTEST bench state " + ctx.computeOnClient(mc -> SeedHorizon.lods().state()));
				ctx.runOnClient(mc -> { FRAMES.clear(); picks = SeedHorizon.lods().picks; });
				for (int i = 0; i < 60; i++) {
					int k = i;
					ctx.runOnClient(mc -> mc.player.setYRot(k * 12));
					ctx.waitTick();
				}
				report(ctx, "calm looking around");
				ctx.runOnClient(mc -> { FRAMES.clear(); picks = SeedHorizon.lods().picks; });
				for (int i = 0; i < 100; i++) {
					ctx.runOnClient(mc -> mc.player.setPos(mc.player.getX() + 1.2, 160, mc.player.getZ() + 1.2));
					ctx.waitTick();
				}
				report(ctx, "calm flight");
				System.out.println("LODTEST bench state " + ctx.computeOnClient(mc -> SeedHorizon.lods().state()));
				ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
				ctx.waitTicks(10);
				measure(ctx, "calm without LODs", 30);
				return;
			}
			String[] at = {"7900 150 11500 120 12", "7300 120 12100 -60 5"};
			for (int i = 0; i < at.length; i++) {
				sp.getServer().runCommand("tp @a " + at[i]);
				long t = System.nanoTime();
				ctx.waitTicks(20);
				settle(ctx, 200);
				System.out.printf("LODTEST bench %d settled after %.1f s, %s%n", i, (System.nanoTime() - t) / 1e9, ctx.computeOnClient(mc -> SeedHorizon.status()));
				measure(ctx, "still " + i, 20);
				ctx.takeScreenshot("lod-bench" + i);
			}
			// The same view from a hair further on must look the same; far land that fights over depth does not.
			for (int i = 0; i < 4; i++) {
				double x = 7300 + i * .02;
				ctx.runOnClient(mc -> mc.player.setPos(x, 120, 12100));
				ctx.waitTicks(3);
				ctx.takeScreenshot("lod-bench-shimmer" + i);
			}
			// Zooms in on far trees.
			sp.getServer().runCommand("tp @a 7300 190 12100 -20 1.5");
			ctx.waitTicks(20);
			settle(ctx, 60);
			System.setProperty("lodtest.zoom", "20");
			long t = System.nanoTime();
			int w = 0;
			double full = -1;
			for (; w < 160; w++) {
				ctx.waitTick();
				if (full < 0 && w > 2 && ctx.computeOnClient(mc -> SeedHorizon.lods().missing == 0)) full = (System.nanoTime() - t) / 1e9;
				if (w > 2 && ctx.computeOnClient(mc -> SeedHorizon.lods().unfinished == 0)) break;
				if (w == 20) ctx.takeScreenshot("lod-bench-zoom-1s");
			}
			System.out.printf("LODTEST zoom all there after %.1f s, sharp after %.1f s, %d tiles unfinished%n", full, (System.nanoTime() - t) / 1e9, ctx.computeOnClient(mc -> SeedHorizon.lods().unfinished));
			ctx.takeScreenshot("lod-bench-zoom");
			measure(ctx, "zoom", 20);
			System.setProperty("lodtest.zoom", "1");
			ctx.waitTicks(20);
			ctx.runOnClient(mc -> { FRAMES.clear(); flips = 0; });
			for (int i = 0; i < 60; i++) {
				int k = i;
				ctx.runOnClient(mc -> mc.player.setYRot(k * 12));
				ctx.waitTick();
			}
			report(ctx, "looking around");
			for (int i = 0; i < 60; i++) {
				if (i % 10 == 0) System.setProperty("lodtest.zoom", i % 20 == 0 ? "8" : "1");
				ctx.waitTick();
			}
			System.setProperty("lodtest.zoom", "1");
			report(ctx, "zooming in and out");
			// Flies and looks around.
			ctx.runOnClient(mc -> { FRAMES.clear(); flips = 0; });
			for (int i = 0; i < 120; i++) {
				int k = i;
				ctx.runOnClient(mc -> {
					mc.player.setPos(mc.player.getX() + 1.2, 160 + Math.sin(k / 12.0) * 60, mc.player.getZ() + 1.2);
					mc.player.setYRot(-60 + (float) Math.sin(k / 25.0) * 90);
				});
				ctx.waitTick();
			}
			report(ctx, "flight");
			// What the automatic detail does when the frame rate drops for a moment.
			for (int i = 0; i < 100; i++) {
				if (i % 25 == 0) {
					double s = i % 50 == 0 ? .8 : 1;
					ctx.runOnClient(mc -> dev.seedhorizon.Pace.scale = s);
				}
				ctx.waitTick();
			}
			report(ctx, "automatic detail");
			ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
			ctx.waitTicks(10);
			measure(ctx, "without LODs", 30);
		}
	}

	private static long id(int level, long x, long z) { return x << 32 | (z & 0xFFFFFF) << 8 | level; }

	private static void settle(ClientGameTestContext ctx, int limit) {
		for (int w = 0; w < limit && ctx.computeOnClient(mc -> SeedHorizon.lods().queued() > 0 || !mc.levelRenderer.hasRenderedAllSections()); w += 2) ctx.waitTicks(2);
	}

	private static void measure(ClientGameTestContext ctx, String name, int ticks) {
		ctx.waitTicks(5);
		ctx.runOnClient(mc -> { FRAMES.clear(); flips = 0; picks = SeedHorizon.lods() == null ? 0 : SeedHorizon.lods().picks; java.util.Arrays.fill(SeedHorizon.CPU, 0); });
		ctx.waitTicks(ticks);
		report(ctx, name);
	}

	private static void report(ClientGameTestContext ctx, String name) {
		System.out.println("LODTEST bench " + name + ": " + ctx.computeOnClient(mc -> {
			int n = FRAMES.size() - 1;
			double[] d = new double[n];
			for (int i = 0; i < n; i++) d[i] = (FRAMES.getLong(i + 1) - FRAMES.getLong(i)) / 1e6;
			double all = java.util.Arrays.stream(d).sum();
			java.util.Arrays.sort(d);
			var c = SeedHorizon.CPU.clone();
			java.util.Arrays.fill(SeedHorizon.CPU, 0);
			return "%.0f fps, 1%% low %.0f fps, own CPU ms per frame: pick %.2f, prepare %.2f, draw %.2f; %,d quads, %d tiles, %d popped back; by level %s, %d draws, picks %d of %d frames".formatted(
				n / all * 1000, 1000 / d[(int) (n * .99)], c[0] / 1e6 / n, c[1] / 1e6 / n, c[2] / 1e6 / n, LodRenderer.quads, LodRenderer.drawn, flips, java.util.Arrays.toString(java.util.Arrays.copyOf(LodRenderer.BY_STEP, 14)), LodRenderer.draws(), SeedHorizon.lods() == null ? 0 : SeedHorizon.lods().picks - picks, n);
		}));
	}

	/** Counts tiles that turn into a coarser one and are back within two seconds: that is what flickers. */
	private static void frame() {
		long now = System.nanoTime();
		FRAMES.add(now);
		if (SeedHorizon.lods() == null) return;
		var set = new HashSet<Long>();
		for (var t : SeedHorizon.lods().visible) set.add(id(Integer.numberOfTrailingZeros(t.step), t.x0 / t.step / 64, t.z0 / t.step / 64));
		for (long k : set) if (!last.contains(k) && now - GONE.getOrDefault(k, 0L) < 2_000_000_000L) flips++;
		for (long k : last) {
			if (set.contains(k)) continue;
			long x = k >> 32, z = (int) k >> 8;
			for (int l = (int) (k & 255) + 1; l < 32; l++) if (set.contains(id(l, x >>= 1, z >>= 1))) {
				GONE.put(k, now);
				break;
			}
		}
		last = set;
	}
}
