package dev.seedhorizon.test;

import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedTerrain;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;

/** Flies over a deep sea and counts chunks where neither the real nor the distant ground is drawn. */
final class SeaTest {
	private static final boolean SHOTS = System.getProperty("lodtest.part") != null;
	private static final int PACE = Integer.getInteger("lodtest.part", 2);

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(12);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		int all = 0, frames = 0, still = 0;
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			server.runCommand("gamemode spectator @a");
			server.runCommand("time set noon");
			var sea = server.computeOnServer(s -> {
				var t = new SeedTerrain(s.overworld());
				for (int i = 0; i < 4000; i++) {
					int x = i % 64 * 256, z = i / 64 * 256;
					if (t.placementGround(x, z)[0] < 36 && t.placementGround(x + 192, z)[0] < 40) return new BlockPos(x, 0, z);
				}
				return BlockPos.ZERO;
			});
			if (System.getProperty("lodtest.dump") != null) {
				server.runOnServer(s -> kinds(s.overworld(), sea.getX() + 256, sea.getZ() - 128));
				return;
			}
			for (int height : new int[]{90, 150, 220}) {
				server.runCommand("tp @a " + (sea.getX() - 100) + " " + height + " " + sea.getZ() + " -90 50");
				int sum = 0, worst = 0;
				for (int i = 0; i < 160; i++) {
					// First standing, then flying, then standing again.
					if (i >= 40 && i < 120) ctx.runOnClient(mc -> mc.player.setPos(mc.player.getX() + PACE, height, mc.player.getZ()));
					ctx.waitTick();
					int n = ctx.computeOnClient(mc -> LodRenderer.bare(mc.level));
					if (i < 3) continue; // Right after being moved, the test is ahead of the picture.
					if (n > 0) System.out.println("LODTEST sea bare " + n + " in tick " + i + " from " + height + ", " + ctx.computeOnClient(mc -> LodRenderer.fading() + " fading, missing " + dev.seedhorizon.SeedHorizon.lods().missing + ", " + dev.seedhorizon.SeedHorizon.lods()));
					if (n > worst) {
						worst = n;
						if (n > 2) ctx.takeScreenshot("lod-sea-" + height);
					}
					sum += n;
					if (SHOTS && height == 150 && i % 10 == 5) {
						int k = i;
						ctx.runOnClient(mc -> shown(k, sea.getX() + 456, sea.getZ() - 36));
					}
					if (SHOTS && i > 60 && i % 6 == 5) ctx.takeScreenshot("lod-sea-" + height + "-" + (i < 100 ? "0" : "") + i);
				}
				int last = ctx.computeOnClient(mc -> LodRenderer.bare(mc.level));
				if (SHOTS && height == 150) server.runOnServer(s -> inside(s.overworld(), sea.getX() + 392, sea.getZ() - 60));
				if (SHOTS && height == 220) server.runOnServer(s -> compare(s.overworld(), sea.getX() - 64, sea.getZ() - 192, 6, explored()));
				System.out.printf("LODTEST sea from %d at %d %d: %.2f chunks without ground on average, %d at worst, %d at the end%n", height, sea.getX(), sea.getZ(), sum / 160.0, worst, last);
				all += sum;
				still += last;
			}
		}
		if (all > 0) throw new AssertionError(all + " times a chunk without ground");
		System.out.println("LODTEST checks passed");
	}

	/** The sea as the seed gives it against the real one, for n x n tiles of 64 blocks. Returns how many columns have water at another height. */
	static int compare(net.minecraft.server.level.ServerLevel level, int x0, int z0, int n, dev.seedhorizon.Explored seen) {
		var t = new SeedTerrain(level);
		int wet = 0, floor = 0, all = 0;
		var chunks = new java.util.TreeMap<String, Integer>();
		for (int tile = 0; tile < n * n; tile++) {
			int ox = Math.floorDiv(x0, 64) * 64 + tile % n * 64, oz = Math.floorDiv(z0, 64) * 64 + tile / n * 64;
			var d = t.tile(ox, oz, 1, false);
			if (seen != null) seen.apply(d, ox, oz, 1);
			for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
				int i = dev.seedhorizon.TileData.idx(x, z), wx = ox + x, wz = oz + z;
				var chunk = level.getChunk(wx >> 4, wz >> 4);
				int top = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, wx, wz), water = dev.seedhorizon.TileData.NONE, y = top;
				var pos = new BlockPos.MutableBlockPos();
				while (y > -64 && !chunk.getFluidState(pos.set(wx, y, wz)).isEmpty()) y--;
				if (y < top) water = top + 1;
				all++;
				if (Math.abs(y + 1 - d.ground[i]) > 1) floor++;
				if (water == d.water[i]) continue;
				wet++;
				chunks.merge((wx >> 4) + " " + (wz >> 4) + " real water " + water + " ours " + d.water[i], 1, Integer::sum);
				if (chunks.size() < 12 && (x & 7) == 4 && (z & 7) == 4) System.out.println("LODTEST column " + wx + " " + wz + " real ground " + (y + 1) + " water " + water + ", ours " + d.ground[i] + " " + d.water[i]);
			}
		}
		System.out.println("LODTEST sea compare: water differs in " + wet + ", ground by more than one in " + floor + " of " + all);
		chunks.forEach((k, v) -> { if (v > 10) System.out.println("LODTEST chunk " + k + " x" + v); });
		return wet;
	}

	/** What is saved about 96 x 80 blocks, next to what the seed gives. */
	private static void inside(net.minecraft.server.level.ServerLevel level, int x0, int z0) {
		var t = new SeedTerrain(level);
		for (int z = z0; z < z0 + 80; z += 4) {
			var b = new StringBuilder("LODTEST row " + z + ":");
			for (int x = x0; x < x0 + 96; x += 4) {
				int ox = Math.floorDiv(x, 64) * 64, oz = Math.floorDiv(z, 64) * 64, i = dev.seedhorizon.TileData.idx(x - ox, z - oz);
				var d = t.tile(ox, oz, 1, false);
				int g = d.ground[i], w = d.water[i];
				boolean any = explored().apply(d, ox, oz, 1);
				b.append(' ').append(any ? d.ground[i] : -99).append(d.ground[i] == g ? "" : "!" + g).append(d.water[i] == w ? "" : "w" + d.water[i]).append(d.light == null ? "" : "/" + Integer.toHexString(d.light[i] & 255)).append(d.hollow != null && d.hollow[i] != null ? "h" : "");
			}
			System.out.println(b);
		}
	}

	/** Every kind of tile over 512 x 256 blocks of open sea: all of it has to be wet up to the same height. */
	private static void kinds(net.minecraft.server.level.ServerLevel level, int x0, int z0) {
		for (int kind = 0; kind < 5; kind++) for (int step = 1; step <= 8; step *= 2) for (int trees = 0; trees < 2; trees++) {
			var t = new SeedTerrain(level);
			int bad = 0, all = 0, low = 0;
			String first = "";
			int size = 64 * step;
			for (int z = Math.floorDiv(z0, size) * size; z < z0 + 256; z += size) for (int x = Math.floorDiv(x0, size) * size; x < x0 + 512; x += size) {
				if (kind == 4) t.tile(x, z, step, true, true, false, false);
				var d = t.tile(x, z, step, trees == 1, kind == 1, kind == 2, kind == 3);
				for (int i = 0; i < d.water.length; i++) {
					all++;
					if (d.ground[i] < 62) low++;
					if (d.ground[i] >= 62 || d.water[i] == 63) continue;
					if (bad++ < 3) first += " (" + (x + (i % 66 - 1) * step) + " " + (z + (i / 66 - 1) * step) + ": " + d.ground[i] + " w" + d.water[i] + ")";
				}
			}
			if (trees == 0 && kind < 3) looks(t, new String[]{"full", "draft", "rushed"}[kind], step, x0, z0, kind);
			if (System.getProperty("lodtest.spots") == null) System.out.println("LODTEST kind " + new String[]{"full", "draft", "rushed", "deep", "after draft"}[kind] + " step " + step + " trees " + trees + ": " + bad + " of " + low + " dry" + first);
		}
	}

	private static void looks(SeedTerrain t, String kind, int step, int x0, int z0, int k) {
		var found = new java.util.TreeMap<String, int[]>();
		int size = 64 * step;
		for (int z = Math.floorDiv(z0, size) * size; z < z0 + 256; z += size) for (int x = Math.floorDiv(x0, size) * size; x < x0 + 512; x += size) {
			var d = t.tile(x, z, step, false, k == 1, k == 2, false);
			for (int i = 0; i < d.water.length; i++) {
				if (d.water[i] == dev.seedhorizon.TileData.NONE) continue;
				var look = dev.seedhorizon.Looks.get(d.topLook[i]);
				int h = d.hollow == null || d.hollow[i] == null ? 0 : 1;
				int[] at = {0, x + (i % 66 - 1) * step, z + (i / 66 - 1) * step, d.ground[i]};
				found.computeIfAbsent(look.state().getBlock().getName().getString() + (h == 1 ? " over a cave" : "") + " color " + Integer.toHexString(d.topColor[i]) + (d.light == null ? "" : " light " + (d.light[i] & 255)), q -> at)[0]++;
			}
		}
		var b = new StringBuilder("LODTEST looks " + kind + " " + step + ":");
		found.forEach((n, c) -> b.append(" | ").append(n).append(" x").append(c[0]).append(" at ").append(c[1]).append(' ').append(c[3]).append(' ').append(c[2]));
		System.out.println(b);
	}

	/** The tiles on screen at one place, and what they were made of. */
	private static void shown(int when, int x, int z) {
		var lods = dev.seedhorizon.SeedHorizon.lods();
		for (var t : lods.visible) {
			if (x < t.x0 || z < t.z0 || x >= t.x0 + t.size || z >= t.z0 + t.size) continue;
			try {
				var f = t.getClass().getDeclaredField("data");
				f.setAccessible(true);
				var d = (dev.seedhorizon.TileData) ((java.lang.ref.SoftReference<?>) f.get(t)).get();
				var g = t.getClass().getDeclaredField("rushed");
				g.setAccessible(true);
				var r = t.getClass().getDeclaredField("replaced");
				r.setAccessible(true);
				var b = new StringBuilder("LODTEST shown " + when + " step " + t.step + " at " + t.x0 + " " + t.z0 + " draft " + t.draft + " rushed " + g.get(t) + " replaced " + Integer.toHexString((int) r.get(t)) + " solid " + (t.opaque != null) + " water " + (t.water != null) + " data " + (d != null) + ":");
				if (d != null) for (int q = -32; q < 32; q += 4) {
					int cx = (x + q - t.x0) / t.step, cz = (z - t.z0) / t.step;
					if (cx < 0 || cx > 63) continue;
					int i = dev.seedhorizon.TileData.idx(cx, cz);
					b.append(' ').append(d.ground[i]).append('w').append(d.water[i]).append(d.light == null ? "" : "/" + Integer.toHexString(d.light[i] & 255)).append(d.hollow != null && d.hollow[i] != null ? "h" + d.hollow[i].length : "").append(':').append(dev.seedhorizon.Looks.get(d.topLook[i]).state().getBlock().getName().getString()).append(Integer.toHexString(d.topColor[i]));
				}
				System.out.println(b);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		}
	}

	private static dev.seedhorizon.Explored explored() {
		try {
			var f = dev.seedhorizon.SeedHorizon.class.getDeclaredField("explored");
			f.setAccessible(true);
			return (dev.seedhorizon.Explored) f.get(null);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}
}
