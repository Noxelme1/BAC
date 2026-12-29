package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** A meadow with few real chunks: grass beyond them, how far it goes, and what it costs to draw. */
final class PlantsTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(2);
			mc.options.framerateLimit().set(260);
			mc.options.enableVsync().set(false);
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			Config.INSTANCE.auto = false;
			Config.INSTANCE.pixels = 5.33f;
		});
		ctx.getInput().resizeWindow(2560, 1440);
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("time set noon");
			sp.getServer().runCommand("gamerule advance_time false");
			sp.getServer().runCommand("weather clear");
			String pack = System.getProperty("lodtest.packs", "");
			if (!pack.isEmpty()) {
				ctx.runOnClient(mc -> Shaders.use(pack));
				ctx.waitTicks(40);
				System.out.println("LODTEST pack " + ctx.computeOnClient(mc -> Shaders.state()));
			}
			for (String biome : System.getProperty("lodtest.spots", "plains;flower_forest;swamp;taiga").split(";")) {
				var at = sp.getServer().computeOnServer(s -> {
					var l = s.overworld();
					var found = l.findClosestBiome3d(h -> h.unwrapKey().map(k -> k.identifier().getPath().equals(biome)).orElse(false), new net.minecraft.core.BlockPos(20000, 70, 20000), 6400, 32, 64);
					if (found == null) return null;
					int x = found.getFirst().getX() + 40, z = found.getFirst().getZ() + 40;
					return new net.minecraft.core.BlockPos(x, new dev.seedhorizon.SeedTerrain(l).shownGround(x, z), z);
				});
				if (at == null) continue;
				sp.getServer().runCommand("tp @a " + at.getX() + " " + (at.getY() + Integer.getInteger("lodtest.sharp", 22)) + " " + at.getZ() + " " + System.getProperty("lodtest.look", "40 9"));
				ctx.waitTicks(40);
				for (int i = 0; i < 600 && ctx.computeOnClient(mc -> SeedHorizon.lods().unfinished > 0 || SeedHorizon.lods().missing > 0); i++) ctx.waitTick();
				ctx.waitTicks(40);
				var o = net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-plants-" + biome).withSize(2560, 1440);
				ctx.takeScreenshot(o);
				if ("look".equals(System.getProperty("lodtest.part"))) {
					// Ours, zoomed in, and then the same with the real blocks of the game.
					for (String how : new String[]{"zoomed", "real"}) {
						if (how.equals("real")) {
							ctx.runOnClient(mc -> mc.options.renderDistance().set(16));
							ctx.waitTicks(200);
						}
						ctx.getInput().holdKey(dev.seedhorizon.Zoom.key());
						ctx.waitTick();
						ctx.runOnClient(mc -> dev.seedhorizon.Zoom.wheel(Integer.getInteger("lodtest.wheel", 1)));
						ctx.waitTicks(80);
						ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-plants-" + biome + "-" + how).withSize(2560, 1440));
						ctx.getInput().releaseKey(dev.seedhorizon.Zoom.key());
						ctx.waitTicks(20);
					}
					ctx.runOnClient(mc -> mc.options.renderDistance().set(2));
					continue;
				}
				ctx.runOnClient(mc -> {
					Config.INSTANCE.plants = false;
					Config.INSTANCE.leaves = false;
				});
				ctx.waitTicks(10);
				ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-plants-" + biome + "-off").withSize(2560, 1440));
				double[] ms = new double[3];
				int[] quads = new int[3];
				// Neither, plants, plants and open leaves.
				for (int round = 0; round < 18; round++) {
					int how = round % 3;
					ctx.runOnClient(mc -> {
						Config.INSTANCE.plants = how > 0;
						Config.INSTANCE.leaves = how > 1;
					});
					ctx.waitTicks(4);
					long f0 = LodRenderer.frames, t0 = System.nanoTime();
					ctx.waitTicks(20);
					ms[how] += (System.nanoTime() - t0) / 1e6 / Math.max(1, LodRenderer.frames - f0) / 6;
					quads[how] = LodRenderer.quads;
				}
				System.out.printf("LODTEST plants %s: neither %.2f ms, %d quads; plants %.2f ms, %d; and leaves %.2f ms, %d%n", biome, ms[0], quads[0], ms[1], quads[1], ms[2], quads[2]);
				ctx.runOnClient(mc -> Config.INSTANCE.plants = true);
			}
		}
	}
}
