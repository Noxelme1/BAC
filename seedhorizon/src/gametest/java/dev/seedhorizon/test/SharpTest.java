package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.Cost;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** How long it takes until what one zooms in on has all of its detail. lodtest.spots: height,pitch;... lodtest.dump: show the way there. */
final class SharpTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(Integer.getInteger("lodtest.cap", 260));
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "2"));
			Config.INSTANCE.auto = Config.INSTANCE.refine = false;
			Config.INSTANCE.bend(1_737_000);
			Config.INSTANCE.distance = Config.BORDER;
		});
		ctx.getInput().resizeWindow(2560, 1440);
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set noon"}) sp.getServer().runCommand(c);
			PortalTest.pack(ctx);
			ctx.getInput().resizeWindow(2560, 1440);
			int n = 0;
			double all = 0, first = 0;
			for (String spot : System.getProperty("lodtest.spots", "170,3;400,12;1500,45").split(";")) {
				double[] p = java.util.Arrays.stream(spot.split(",")).mapToDouble(Double::parseDouble).toArray();
				sp.getServer().runCommand("tp @a " + (600 + n * 40_000) + " " + (long) p[0] + " 600 -45 " + p[1]);
				ctx.waitTicks(40);
				for (int i = 0; i < 1200 && ctx.computeOnClient(mc -> SeedHorizon.lods().busy()); i++) ctx.waitTick();
				ctx.waitTicks(20 * Integer.getInteger("lodtest.stay", 0));
				ctx.getInput().holdKey(Zoom.key());
				double[] r = wait(ctx, spot + " 4 times", n + "-4");
				first += r[0];
				all += r[1];
				for (int more : new int[]{6, 7}) {
					ctx.runOnClient(mc -> Zoom.wheel(more));
					r = wait(ctx, spot + " " + (more == 6 ? "24" : "200") + " times", n + (more == 6 ? "-24" : "-200"));
					first += r[0];
					all += r[1];
				}
				ctx.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + .25f));
				r = wait(ctx, spot + " turned", n + "-turned");
				first += r[0];
				all += r[1];
				ctx.getInput().releaseKey(Zoom.key());
				ctx.waitTicks(30);
				n++;
			}
			System.out.printf("LODTEST sharp in all: as fine as asked for %.1f s, as good as it gets %.1f s%n", first, all);
		}
	}

	/** Seconds until the picture is as fine as the setting asks for, and until nothing gets better any more. */
	private static double[] wait(ClientGameTestContext ctx, String name, String file) {
		Cost.reset();
		long t = System.nanoTime();
		double first = -1, full = -1, said = 0, half = -1, most = -1;
		var way = new StringBuilder();
		int calm = 0;
		double near = 1440 / (2 * .7002);
		while (calm < 6 && (System.nanoTime() - t) / 1e9 < Integer.getInteger("lodtest.wait", 60)) {
			ctx.waitTick();
			double s = (System.nanoTime() - t) / 1e9;
			boolean[] is = ctx.computeOnClient(mc -> new boolean[]{SeedHorizon.lods().missing == 0 && SeedHorizon.lods().unfinished == 0 && SeedHorizon.lods().improving() == 0, SeedHorizon.lods().sharp() && SeedHorizon.lods().improving() == 0});
			// The zoom itself takes a third of a second.
			if (s < .4) continue;
			double left = ctx.computeOnClient(mc -> (double) (SeedHorizon.lods().missing + SeedHorizon.lods().improving()) / Math.max(1, SeedHorizon.lods().inPicture()));
			if (left < .5 && half < 0) half = s;
			if (left < .1 && most < 0) most = s;
			if (is[0] && first < 0) first = s;
			if (is[1]) {
				if (calm++ == 0) full = s;
			} else calm = 0;
			if (Boolean.getBoolean("lodtest.dump") && s > said + (s < 2 ? .2 : 1)) {
				said = s;
				way.append((String) ctx.computeOnClient(mc -> "%n    %.1f s: %d missing, %d unfinished, strip %.2f, %d fps, %s".formatted(s, SeedHorizon.lods().missing, SeedHorizon.lods().unfinished, SeedHorizon.lods().strip(), mc.getFps(), SeedHorizon.lods().cells(near * Zoom.factor(), mc.player.getY() - 64))));
			}
		}
		var cost = new StringBuilder();
		for (var c : Cost.values()) if (c.times.sum() > 0) cost.append(", %s %d x %.1f ms".formatted(c.name().toLowerCase(), c.times.sum(), c.nanos.sum() / 1e6 / c.times.sum()));
		for (int i = 0; i < Cost.LEVEL_TIMES.length; i++) if (Cost.LEVEL_TIMES[i].sum() > 0) cost.append(", %s%d: %d x %.1f".formatted(i % 2 == 0 ? "draft " : "step ", 1 << i / 2, Cost.LEVEL_TIMES[i].sum(), Cost.LEVEL_NANOS[i].sum() / 1e6 / Cost.LEVEL_TIMES[i].sum()));
		double a = first < 0 ? 60 : first, b = full < 0 ? 60 : full;
		System.out.println("LODTEST sharp %s: half in %.1f s, 90 in %.1f s, all as asked in %.1f s, best in %.1f s, ".formatted(name, half, most, a, b) + ctx.computeOnClient(mc -> "%,d quads, %s, %d fps".formatted(LodRenderer.quads, SeedHorizon.lods().cells(near * Zoom.factor(), mc.player.getY() - 64), mc.getFps())) + cost + way.toString().replace("\n", "\nLODTEST"));
		ctx.takeScreenshot("lod-sharp-" + file);
		return new double[]{a, b};
	}
}
