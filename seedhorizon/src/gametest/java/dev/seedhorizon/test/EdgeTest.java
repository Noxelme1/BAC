package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** From high above straight down, with every zoom: land has to reach all edges of the picture, and trees stay where they are. */
final class EdgeTest {
	static void run(ClientGameTestContext ctx) {
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			ctx.runOnClient(mc -> {
				Mine.use(mc);
				mc.options.renderDistance().set(5);
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				Config.INSTANCE.refine = false;
				SeedHorizon.settingsChanged();
			});
			PortalTest.pack(ctx);
			sp.getServer().runCommand("gamemode spectator @a");
			int bad = 0;
			if (System.getProperty("lodtest.dump") != null) {
				lost(ctx, sp);
				return;
			}
			for (String radius : System.getProperty("lodtest.part", "10000,0").split(",")) {
				ctx.runOnClient(mc -> {
					Config.INSTANCE.bend(Integer.parseInt(radius));
					SeedHorizon.settingsChanged();
				});
				sp.getServer().runCommand("time set noon");
				sp.getServer().runCommand("tp @a " + System.getProperty("lodtest.spots", "600 1100 600") + " 12 90");
				for (double notches : new double[]{-4.6, -2.3, 0, 3}) {
					ctx.getInput().holdKey(Zoom.key());
					ctx.waitTicks(10);
					ctx.runOnClient(mc -> Zoom.wheel(notches));
					ctx.waitTicks(30);
					long t0 = System.nanoTime();
					for (int i = 0; i < 1600 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().busy()); i++) ctx.waitTick();
					ctx.waitTicks(10);
					double seconds = (System.nanoTime() - t0) / 1e9, factor = ctx.computeOnClient(mc -> Zoom.factor());
					var file = ctx.takeScreenshot("lod-edge-%s-%.1f".formatted(radius, factor));
					double sky = sky(file);
					if (sky > .001) bad++;
					System.out.printf("LODTEST edge radius %s zoom %.1f: %.2f%% of the outermost pixels show the sky, real trees after %.1f s, %s%n", radius, factor, sky * 100, seconds, ctx.computeOnClient(mc -> SeedHorizon.status()));
					ctx.getInput().releaseKey(Zoom.key());
					ctx.waitTicks(20);
				}
			}
			if (bad > 0) throw new AssertionError(bad + " pictures without land at the edge");
			System.out.println("LODTEST checks passed");
		}
	}

	/** Looks at many places with many zooms, once with and once without leaving anything out. */
	private static void lost(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp) {
		var dice = new java.util.Random(7);
		int bad = 0, all = 0;
		sp.getServer().runCommand("gamerule advance_time false");
		for (int radius : java.util.Arrays.stream(System.getProperty("lodtest.part", "10000,2000,0,6371000").split(",")).mapToInt(Integer::parseInt).toArray()) {
			ctx.runOnClient(mc -> {
				Config.INSTANCE.bend(radius);
				SeedHorizon.settingsChanged();
			});
			for (int at = Integer.getInteger("lodtest.stay", 0); at < 3; at++) {
				int height = new int[]{130, 260, 900}[at];
				sp.getServer().runCommand("time set noon");
				sp.getServer().runCommand("tp @a 600 " + height + " 600 0 20");
				ctx.waitTicks(20);
				for (int i = 0; i < 700 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > SeedHorizon.lods().unpolished()); i++) ctx.waitTick();
				for (double notches : new double[]{-4.6, 0, 3, 7, 12}) {
					float yaw = dice.nextInt(360), pitch = height == 900 ? 25 + dice.nextInt(60) : 2 + dice.nextInt(notches > 6 ? 6 : 25);
					ctx.runOnClient(mc -> {
						mc.player.setYRot(yaw);
						mc.player.setXRot(pitch);
					});
					ctx.getInput().holdKey(Zoom.key());
					ctx.waitTicks(5);
					ctx.runOnClient(mc -> Zoom.wheel(notches));
					double gone = 0;
					// While it is still being built, and when it is ready.
					for (int round = 0; round < 2; round++) {
						ctx.waitTicks(round == 0 ? 25 : 80);
						var a = ctx.takeScreenshot("lod-lost-a");
						ctx.runOnClient(mc -> LodRenderer.everything = true);
						ctx.waitTick();
						var b = ctx.takeScreenshot("lod-lost-b");
						ctx.runOnClient(mc -> LodRenderer.everything = false);
						ctx.waitTick();
						var c = ctx.takeScreenshot("lod-lost-c");
						// What changes by itself, like leaves being drawn better, does not count.
						double g = differs(a, b, c);
						// Finer land that is just fading in changes the picture a little.
						gone = Math.max(gone, round == 0 && g < .01 ? 0 : g);
					}
					all++;
					double seen = gone * 100, factor = Zoom.factor();
					if (seen > .05) bad++;
					System.out.printf("LODTEST lost radius %d height %d yaw %.0f pitch %.0f zoom %.1f: %.3f%% of the picture is missing%n", radius, height, yaw, pitch, factor, seen);
					ctx.getInput().releaseKey(Zoom.key());
					ctx.waitTicks(15);
				}
			}
		}
		System.out.println("LODTEST lost: " + bad + " of " + all + " pictures with something missing");
		if (bad > 0) throw new AssertionError("land that should be seen is missing");
		System.out.println("LODTEST checks passed");
	}

	/** Pixels that a and c have in common, but not with b. */
	static double differs(java.nio.file.Path a, java.nio.file.Path b, java.nio.file.Path c) {
		try {
			var p = javax.imageio.ImageIO.read(a.toFile());
			var q = javax.imageio.ImageIO.read(b.toFile());
			var r = javax.imageio.ImageIO.read(c.toFile());
			int n = 0;
			for (int y = 0; y < p.getHeight(); y++) for (int x = 0; x < p.getWidth(); x++) if (far(p.getRGB(x, y), r.getRGB(x, y)) < 6 && far(p.getRGB(x, y), q.getRGB(x, y)) > 24) n++;
			return n / (double) (p.getWidth() * p.getHeight());
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	private static int far(int a, int b) { return Math.abs((a >> 16 & 255) - (b >> 16 & 255)) + Math.abs((a >> 8 & 255) - (b >> 8 & 255)) + Math.abs((a & 255) - (b & 255)); }

	/** Which part of the frame around the picture has the light blue of the sky. */
	private static double sky(java.nio.file.Path file) {
		try {
			var p = javax.imageio.ImageIO.read(file.toFile());
			int w = p.getWidth(), h = p.getHeight(), n = 0, all = 0;
			for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
				if (x > 40 && y > 40 && x < w - 40 && y < h - 40) continue;
				int c = p.getRGB(x, y), r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
				all++;
				if (b > 235 && g > 180 && r > 140 && b - r > 25) n++;
			}
			return n / (double) all;
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}
}
