package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.SeedTerrain;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;

/** Caves in the distance against the real ones: block by block, in time, and in pictures. */
final class CaveTest {
	private record Spot(int ax, int az, int blocks) {}

	private static List<Spot> find(SeedTerrain t, int from, int n) {
		var spots = new ArrayList<Spot>();
		for (int i = 0; i < n * n; i++) {
			int ax = from + i % n, az = i / n, sum = 0;
			for (int k = 0; k < 16; k++) for (int[] c : t.openBlocks(ax * 4 + k % 4, az * 4 + k / 4)) if (c != null) sum += c.length;
			spots.add(new Spot(ax, az, sum));
		}
		return spots;
	}

	private static void cost(ServerLevel l) {
		// Time: the same tiles with and without, each in its own fresh terrain. The first round warms up.
		for (int round = 0; round < 3; round++) for (boolean on : new boolean[]{false, true}) {
			Config.INSTANCE.caves = on;
			var line = new StringBuilder("LODTEST caves " + (on ? "on: " : "off:"));
			for (int step = 1; step <= 4; step *= 2) {
				var t = new SeedTerrain(l);
				int n = step == 1 ? 24 : step == 2 ? 8 : 2;
				long t0 = System.nanoTime();
				for (int i = 0; i < n; i++) t.tile(100_000 * round + i % 4 * 64 * step, 40_000 + i / 4 * 64 * step, step, true);
				line.append(" step %d %.1f ms per tile".formatted(step, (System.nanoTime() - t0) / 1e6 / n));
			}
			if (round > 0) System.out.println(line);
		}
		Config.INSTANCE.caves = true;
	}

	private static List<String> measure(ServerLevel l) {
		var t = new SeedTerrain(l);
		var all = find(t, 0, 14);
		System.out.println("LODTEST caves: " + all.stream().filter(s -> s.blocks > 0).count() + " of " + all.size() + " areas have openings, " + all.stream().mapToInt(Spot::blocks).sum() + " blocks");
		all.sort((a, b) -> b.blocks - a.blocks);
		int both = 0, onlyOurs = 0, onlyReal = 0, light = 0;
		var extra = new TreeMap<String, Integer>();
		var lost = new TreeMap<Integer, Integer>();
		var views = new ArrayList<String>();
		int shown = 0, shownDark = 0;
		for (int s = 0; s < (System.getProperty("lodtest.only").equals("caves-match") ? 48 : 24); s += 3) {
			var spot = all.get(s);
			short[] ground = t.placementGround(spot.ax * 64, spot.az * 64);
			int[] best = null;
			for (int k = 0; k < 16; k++) {
				int cx = spot.ax * 4 + k % 4, cz = spot.az * 4 + k / 4;
				for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) l.getChunk(cx + dx, cz + dz);
				var chunk = l.getChunk(cx, cz);
				var ours = t.openBlocks(cx, cz);
				dark(l, t, chunk, ground, cx, cz);
				var pos = new BlockPos.MutableBlockPos();
				for (int i = 0; i < 256; i++) {
					int x = cx * 16 + i % 16, z = cz * 16 + i / 16, g = ground[(z & 63) * 64 + (x & 63)], at = 0;
					int[] c = ours[i] == null ? new int[0] : ours[i];
					for (int y = l.getMinY(); y < g; y++) {
						boolean mine = at < c.length && (c[at] >>> 20) - 2048 == y;
						int li = mine ? c[at++] >> 16 & 15 : 0;
						var state = chunk.getBlockState(pos.set(x, y, z));
						int sky = l.getBrightness(LightLayer.SKY, pos);
						boolean real = !state.canOcclude() && state.getFluidState().isEmpty() && sky > 0;
						if (mine && li >= 12 && (best == null || li > best[3])) best = new int[]{x, y, z, li};
						if (mine && real) {
							both++;
							light += Math.abs(sky - li);
						} else if (mine) {
							onlyOurs++;
							if (sky == 0 && !state.canOcclude() && li >= 13 && (shownDark++ & 63) == 0 && shownDark < 800) System.out.println("LODTEST caves dark at " + x + " " + y + " " + z + " ground " + g + " light " + li + " real top " + l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) + " around " + around(l, ground, x, y, z));
							extra.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath() + (sky == 0 && !state.canOcclude() ? " dark" : ""), 1, Integer::sum);
						} else if (real) {
							onlyReal++;
							lost.merge(sky, 1, Integer::sum);
							if (sky > 10 && (shown++ & 63) == 0 && shown < 700) System.out.println("LODTEST caves missing at " + x + " " + y + " " + z + " " + t.why(x, y, z) + " next " + t.why(x + 1, y, z) + " light " + sky + " " + BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath() + " around " + around(l, ground, x, y, z));
						}
					}
				}
			}
			if (best != null && views.size() < 3) {
				System.out.println("LODTEST caves view of " + java.util.Arrays.toString(best));
				// Stand in the open, looking into the opening.
				double[] far = {0, 0, 1};
				for (int a = 0; a < 16; a++) {
					double dx = Math.cos(a * Math.PI / 8), dz = Math.sin(a * Math.PI / 8);
					int d = 2;
					while (d < 70 && l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, (int) (best[0] + dx * d), (int) (best[2] + dz * d)) < best[1] + d / 4 + 2) d++;
					if (d > far[2]) far = new double[]{dx, dz, d};
				}
				double d = far[2] - 2;
				if (d < 25) continue;
				views.add(String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f %.1f %.1f", best[0] + far[0] * d, best[1] + d / 4, best[2] + far[1] * d, Math.toDegrees(Math.atan2(far[0], -far[1])) , 14.0));
			}
		}
		System.out.printf("LODTEST caves: %.1f %% of the real ones are there (%d), %d too many, %d missing, light off by %.2f on average%n", 100.0 * both / (both + onlyReal), both, onlyOurs, onlyReal, (double) light / Math.max(1, both));
		System.out.printf("LODTEST tunnels without daylight: %.1f %% of the real air below ground is there (%d), %d too many, %d missing, %.1f ms per 64 x 64 blocks; wrong %s%n", 100.0 * tunnel[0] / (tunnel[0] + tunnel[2]), tunnel[0], tunnel[1], tunnel[2], tunnel[3] / 1e6 / tunnel[4], WRONG);
		AREAS.forEach((k, a) -> System.out.printf("LODTEST tunnels area %s: %d there, %d missing, %d sculk; structures %s%n", k, a[0], a[1], a[2], l.getChunk(Integer.parseInt(k.split("/")[0]) * 4 + 1, Integer.parseInt(k.split("/")[1]) * 4 + 1).getAllReferences().keySet().stream().map(q -> String.valueOf(l.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).getKey(q))).toList()));
		System.out.println("LODTEST caves too many: " + extra);
		System.out.println("LODTEST caves missing by light: " + lost);
		return views;
	}

	private static final long[] tunnel = new long[5];
	private static final TreeMap<String, Integer> WRONG = new TreeMap<>();
	/** Per area: found, missing, missing blocks of an ancient city. */
	private static final TreeMap<String, int[]> AREAS = new TreeMap<>();

	/** The same for all air below the ground. */
	private static void dark(ServerLevel l, SeedTerrain t, net.minecraft.world.level.chunk.ChunkAccess chunk, short[] ground, int cx, int cz) {
		long t0 = System.nanoTime();
		var ours = t.openBlocks(cx, cz, true);
		if ((cx & 3) == 0 && (cz & 3) == 0) {
			tunnel[3] += System.nanoTime() - t0;
			tunnel[4]++;
		}
		var pos = new BlockPos.MutableBlockPos();
		for (int i = 0; i < 256; i++) {
			int x = cx * 16 + i % 16, z = cz * 16 + i / 16, g = ground[(z & 63) * 64 + (x & 63)], at = 0;
			int[] c = ours[i] == null ? new int[0] : ours[i];
			for (int y = l.getMinY(); y < g; y++) {
				boolean mine = at < c.length && (c[at] >>> 20) - 2048 == y;
				if (mine) at++;
				var s = chunk.getBlockState(pos.set(x, y, z));
				boolean real = !s.canOcclude() && s.getFluidState().isEmpty();
				if (mine || real) tunnel[mine && real ? 0 : mine ? 1 : 2]++;
				if (real) AREAS.computeIfAbsent((cx >> 2) + "/" + (cz >> 2), k -> new int[3])[mine ? 0 : 1]++;
				if (real && !mine && BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath().contains("sculk_vein")) AREAS.get((cx >> 2) + "/" + (cz >> 2))[2]++;
				if (mine != real) WRONG.merge((mine ? "+" : "-") + BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath(), 1, Integer::sum);
			}
		}
	}

	private static String around(ServerLevel l, short[] ground, int x, int y, int z) {
		var b = new StringBuilder();
		for (int[] d : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) {
			int nx = x + d[0], nz = z + d[1];
			b.append(nx >> 6 == x >> 6 && nz >> 6 == z >> 6 ? ground[(nz & 63) * 64 + (nx & 63)] : "?").append('/').append(l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, nx, nz)).append(' ').append(l.getBlockState(new BlockPos(nx, y, nz)).getBlock()).append(" light ").append(l.getBrightness(LightLayer.SKY, new BlockPos(nx, y, nz))).append(" top ").append(l.getBlockState(new BlockPos(nx, l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, nx, nz) - 1, nz)).getBlock()).append(", ");
		}
		return b.toString();
	}

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (TestSingleplayerContext sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			server.runCommand("gamemode spectator @a");
			server.runCommand("time set noon");
			if (System.getProperty("lodtest.only").equals("caves-cost")) {
				server.runOnServer(s -> cost(s.overworld()));
				return;
			}
			var views = server.computeOnServer(s -> measure(s.overworld()));
			if (System.getProperty("lodtest.only").equals("caves-match")) return;
			String pack = System.getProperty("lodtest.packs", "");
			if (!pack.isEmpty()) {
				ctx.runOnClient(mc -> Shaders.use(pack));
				ctx.waitTicks(40);
				System.out.println("LODTEST pack " + ctx.computeOnClient(mc -> Shaders.state()));
			}
			for (int real = 0; real < 2; real++) for (int i = 0; i < views.size(); i++) {
				boolean r = real == 1;
				ctx.runOnClient(mc -> mc.options.renderDistance().set(r ? 8 : 2));
				server.runCommand("tp @a " + views.get(i));
				ctx.waitTicks(10);
				for (int w = 0; w < 100 && ctx.computeOnClient(mc -> r ? !mc.levelRenderer.hasRenderedAllSections() : SeedHorizon.lods() == null || SeedHorizon.lods().unfinished > 0); w += 5) ctx.waitTicks(5);
				if (!r) {
					long t0 = System.nanoTime();
					ctx.takeScreenshot("lod-first-" + i);
					for (int w = 0; w < 400 && ctx.computeOnClient(mc -> SeedHorizon.lods().queued() > 0); w += 2) ctx.waitTicks(2);
					System.out.printf("LODTEST caves view %d: complete %.1f s after everything was sharp, left %d%n", i, (System.nanoTime() - t0) / 1e9, ctx.computeOnClient(mc -> SeedHorizon.lods().queued()));
				}
				ctx.waitTicks(r ? 40 : 4);
				String shot = "lod-cave-" + i + (r ? "-b-real" : "-a-lod");
				if (pack.isEmpty()) ctx.takeScreenshot(TestScreenshotOptions.of(shot).withSize(1200, 675));
				else ctx.takeScreenshot(shot);
			}
		}
	}
}
