package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodManager;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** What it brings, and whether it can be seen, to leave out detail that is tiny on screen. Each place without and with several limits. */
final class EyeTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			mc.options.bobView().set(false);
			Config.INSTANCE.auto = false;
			Config.INSTANCE.refine = Boolean.getBoolean("lodtest.refine");
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("8675309")).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set 3000"}) sp.getServer().runCommand(c);
			ctx.getInput().resizeWindow(2560, 1440);
			String[] spots = System.getProperty("lodtest.spots", "0 130 0 45 8;0 250 0 200 18;-1312 180 352 0 10").split(";");
			String[] limits = System.getProperty("lodtest.limits", "0,1.25,1.5,2").split(",");
			for (int s = 0; s < spots.length; s++) for (String l : limits) for (int zoom = 1; zoom <= (Boolean.getBoolean("lodtest.zoomed") ? 5 : 1); zoom += 4) {
				double tiny = Double.parseDouble(l);
				sp.getServer().runCommand("tp @a " + spots[s]);
				System.setProperty("lodtest.zoom", "" + zoom);
				ctx.runOnClient(mc -> {
					Config.INSTANCE.thrifty = tiny > 0;
					if (tiny > 0) LodManager.tiny = tiny;
					// Where refining ends, at once.
					if (Boolean.getBoolean("lodtest.end")) Config.INSTANCE.pixels = tiny > 0 ? 2 : 1;
					mc.options.framerateLimit().set(30);
				});
				ctx.waitTicks(30);
				long t = System.nanoTime();
				for (int calm = 0, k = 0; calm < 16 && k < Integer.getInteger("lodtest.most", 900); k++) {
					ctx.waitTicks(5);
					calm = ctx.computeOnClient(mc -> !SeedHorizon.lods().busy() && SeedHorizon.lods().reach >= SeedHorizon.lods().fullReach()) ? calm + 1 : 0;
				}
				long took = System.nanoTime() - t;
				ctx.waitTicks(30);
				String name = "lod-eye-" + s + "-" + l + "-x" + zoom;
				ctx.takeScreenshot(name);
				ctx.runOnClient(mc -> {
					mc.options.framerateLimit().set(90);
					LodRenderer.timer = PxTest::stamp;
				});
				ctx.waitTicks(20);
				ctx.runOnClient(mc -> PxTest.CARD.clear());
				ctx.waitTicks(60);
				ctx.runOnClient(mc -> {
					long[] g = PxTest.CARD.toLongArray();
					java.util.Arrays.sort(g);
					int near = 0;
					var steps = new java.util.TreeMap<Integer, Long>();
					for (var v : SeedHorizon.lods().visible) {
						if (v.step == 1) near++;
						if (v.mesh != null && v.mesh.opaqueParts != null) steps.merge(v.step, (long) v.mesh.opaqueParts[v.mesh.opaqueParts.length - 1], Long::sum);
					}
					System.out.printf("LODTEST eye %s: single blocks to %.0f, %,d quads, %d tiles of %d (%d of single blocks), card ms quarter %.3f middle %.3f, %d MB on the card, calm after %.1f s, refined x%.2f, faces of each step %s%n", name, SeedHorizon.lods().reach, LodRenderer.quads, LodRenderer.drawn, SeedHorizon.lods().visible.size(), near,
						g.length == 0 ? 0 : g[g.length / 4] / 1e6, g.length == 0 ? 0 : g[g.length / 2] / 1e6, LodManager.memory >> 20, took / 1e9, dev.seedhorizon.Pace.finer, steps);
					LodRenderer.timer = null;
				});
			}
			System.setProperty("lodtest.zoom", "1");
		}
	}
}
