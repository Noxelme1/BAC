package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.Cost;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** All the land up to the end of the world from very high up: how long it takes to be there. lodtest.spots: height,pitch,planet;... planet 0: flat. */
final class FarTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(Integer.getInteger("lodtest.cap", 260));
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "2"));
			Config.INSTANCE.auto = false;
			Config.INSTANCE.refine = Boolean.getBoolean("lodtest.refine");
			Config.INSTANCE.distance = Config.BORDER;
		});
		ctx.getInput().resizeWindow(2560, 1440);
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set noon"}) sp.getServer().runCommand(c);
			PortalTest.pack(ctx);
			ctx.getInput().resizeWindow(2560, 1440);
			int n = 0;
			double all = 0;
			for (String spot : System.getProperty("lodtest.spots", "104256,0.6,0;104256,14,1737000;1000000,40,0").split(";")) {
				double[] p = java.util.Arrays.stream(spot.split(",")).mapToDouble(Double::parseDouble).toArray();
				ctx.runOnClient(mc -> {
					if (p[2] == 0) Config.INSTANCE.curvature = Config.Curvature.OFF;
					else Config.INSTANCE.bend((int) p[2]);
				});
				// Land nobody has seen yet, for each of them.
				int at = 600 + n * 3_000_000;
				sp.getServer().runCommand("tp @a " + at + " 120 600 180 5");
				ctx.waitTicks(40);
				for (int i = 0; i < 600 && ctx.computeOnClient(mc -> SeedHorizon.lods().busy()); i++) ctx.waitTick();
				Cost.reset();
				sp.getServer().runCommand("tp @a " + at + " " + (long) p[0] + " 600 180 " + p[1]);
				all += wait(ctx, spot + " there", n + "-a", true);
				if (Boolean.getBoolean("lodtest.holes")) {
					holes(ctx, spot, n++, p[0]);
					continue;
				}
				if (System.getProperty("lodtest.fly") != null) {
					fly(ctx, spot, n + "-f", Double.parseDouble(System.getProperty("lodtest.fly")) * p[0]);
					n++;
					continue;
				}
				ctx.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 120));
				all += wait(ctx, spot + " turned", n + "-b", false);
				ctx.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() - 120));
				ctx.waitTicks(10);
				ctx.getInput().holdKey(Zoom.key());
				all += wait(ctx, spot + " zoomed", n + "-c", false);
				ctx.getInput().releaseKey(Zoom.key());
				ctx.waitTicks(20);
				sp.getServer().runCommand("tp @a " + at + " " + (long) (p[0] * 1.4) + " 600 180 " + p[1]);
				all += wait(ctx, spot + " higher", n + "-d", false);
				n++;
			}
			System.out.printf("LODTEST far in all %.1f s%n", all);
		}
	}

	private interface Move { void go(net.minecraft.client.player.LocalPlayer player, int tick); }

	/** Looks at the ground only, moves in every way there is, and counts pixels with the colour of the sky. */
	private static void holes(ClientGameTestContext ctx, String name, int n, double height) {
		ctx.getInput().resizeWindow(1280, 720);
		ctx.runOnClient(mc -> {
			Config.INSTANCE.auto = Config.INSTANCE.refine = true;
			Config.INSTANCE.enabled = false;
			mc.player.setXRot(-20);
		});
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
		ctx.waitTicks(100);
		double speed = Math.max(33, height * .3) / 20;
		dev.seedhorizon.Veil.off = Boolean.getBoolean("lodtest.big");
		dev.seedhorizon.LodRenderer.everything = Boolean.getBoolean("lodtest.fullleaves");
		var moves = new java.util.LinkedHashMap<String, Move>();
		moves.put("still", (p, i) -> {});
		moves.put("ahead", (p, i) -> p.setPos(p.getX(), p.getY(), p.getZ() - speed));
		moves.put("quick", (p, i) -> p.setPos(p.getX(), p.getY(), p.getZ() - speed * 6));
		moves.put("up", (p, i) -> p.setPos(p.getX(), p.getY() * 1.02, p.getZ()));
		moves.put("down", (p, i) -> p.setPos(p.getX(), Math.max(200, p.getY() / 1.02), p.getZ()));
		moves.put("turn", (p, i) -> p.setYRot(p.getYRot() + 6));
		moves.put("turned", (p, i) -> p.setYRot(p.getYRot() + 6));
		moves.put("zoom", (p, i) -> {});
		moves.put("unzoom", (p, i) -> {});
		moves.put("ahead zoomed", (p, i) -> p.setPos(p.getX(), p.getY(), p.getZ() - speed));
		moves.put("turn zoomed", (p, i) -> p.setYRot(p.getYRot() + (float) (6 / Zoom.factor())));
		moves.put("sweep zoomed", (p, i) -> { p.setYRot(p.getYRot() + (float) ((i / 15 % 2 == 0 ? 16 : -16) / Zoom.factor())); p.setXRot(p.getXRot() + (float) ((i / 10 % 2 == 0 ? .8f : -.8f) / Zoom.factor())); });
		String only = System.getProperty("lodtest.part");
		if (only != null) moves.keySet().removeIf(k -> !k.contains(only));
		var out = new StringBuilder();
		int[] said = {0};
		for (float pitch : only == null ? new float[]{90, 62} : new float[]{Float.parseFloat(System.getProperty("lodtest.look", "4"))}) {
			for (var m : moves.entrySet()) {
				ctx.runOnClient(mc -> mc.player.setXRot(pitch));
				if (m.getKey().equals("zoom") || m.getKey().endsWith(" zoomed")) ctx.getInput().holdKey(Zoom.key());
				// Far away along the ground: 1.35 times more with each click.
				if (only != null) {
					ctx.waitTicks(4);
					ctx.runOnClient(mc -> Zoom.wheel(Integer.getInteger("lodtest.wheel", 5)));
					// The zoom itself, and what is in the middle of the picture then.
					ctx.waitTicks(60);
				}
				if (m.getKey().equals("unzoom")) ctx.getInput().releaseKey(Zoom.key());
				// The same once more when everything is there.
				if (m.getKey().equals("turned")) for (int i = 0; i < 1200 && ctx.computeOnClient(mc -> SeedHorizon.lods().busy() || SeedHorizon.lods().improving() > 0 || SeedHorizon.lods().queued() > 0); i++) ctx.waitTick();
				int most = 0, when = 0, shots = 0, counted = 0;
				for (int i = 0; i < 60; i++) {
					int at = i;
					ctx.runOnClient(mc -> m.getValue().go(mc.player, at));
					ctx.waitTick();
					counted = Math.max(counted, ctx.computeOnClient(mc -> SeedHorizon.lods().seeThrough()));
					if (i % 4 != 3) continue;
					String file = "lod-hole-%d-%.0f-%s-%d".formatted(n, pitch, m.getKey().replace(' ', '-'), i);
					var path = ctx.takeScreenshot(file);
					int sky = 0;
					try {
						var pic = javax.imageio.ImageIO.read(path.toFile());
						for (int y = 0; y < pic.getHeight(); y++) for (int x = 0; x < pic.getWidth(); x++) {
							int c = pic.getRGB(x, y), r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
							if (b >= 250 && Math.abs(g - 216) < 6 && Math.abs(r - 192) < 8) sky++;
						}
						if (sky >= 40 && (height < 1000 || only != null) && said[0]++ < 12) {
							// The middle of the biggest patch, and what lies along the line of sight there.
							int bx = 0, by = 0, best = -1;
							for (int y = only == null ? 12 : pic.getHeight() / 5; y < pic.getHeight() - 12; y += 4) for (int x = 12; x < pic.getWidth() - 12; x += 4) {
								int s = 0;
								for (int v = -10; v <= 10; v += 2) for (int u = -10; u <= 10; u += 2) if ((pic.getRGB(x + u, y + v) & 255) > 185 && (pic.getRGB(x + u, y + v) >> 16 & 255) > 120) s++;
								if (s > best) { best = s; bx = x; by = y; }
							}
							int fx = bx, fy = by, w = pic.getWidth(), h = pic.getHeight();
							System.out.println("LODTEST far hole " + file + " at pixel " + bx + "," + by + " size " + best + ctx.computeOnClient(mc -> {
								var eye = mc.player.getEyePosition();
								double k = Math.tan(Math.toRadians(35)) / (h / 2.0) / Zoom.factor();
								var look = net.minecraft.world.phys.Vec3.directionFromRotation(mc.player.getXRot(), mc.player.getYRot());
								var right = look.cross(new net.minecraft.world.phys.Vec3(0, 1, 0)).normalize();
								var dir = look.add(right.scale((fx - w / 2.0) * k)).add(right.cross(look).scale((h / 2.0 - fy) * k));
								var s = new StringBuilder(" from " + eye + " yaw " + mc.player.getYRot() + " pitch " + mc.player.getXRot());
								String last = "";
								for (int y = 200; y > -64; y -= only == null ? 4 : 60) {
									double f = (y - eye.y) / dir.y, x = eye.x + dir.x * f, z = eye.z + dir.z * f;
									if (f < 0) continue;
									String now = SeedHorizon.lods().shownAt(x, z);
									if (!now.equals(last)) s.append("%n    y %d, %.1f %.1f: ".formatted(y, x, z)).append(now);
									last = now;
								}
								return s.toString();
							}));
						}
						if (only == null && sky < 40 && !(pitch < 90 && m.getKey().startsWith("turn") && height < 1000)) java.nio.file.Files.delete(path);
					} catch (java.io.IOException e) {
						throw new java.io.UncheckedIOException(e);
					}
					shots++;
					if (sky >= 40) when++;
					most = Math.max(most, sky);
				}
				if (m.getKey().endsWith(" zoomed")) ctx.getInput().releaseKey(Zoom.key());
				out.append("%n    far %.0f degrees, %s: sky in %d of %d pictures, at most %d pixels, half appeared %d".formatted(pitch, m.getKey(), when, shots, most, counted));
			}
		}
		System.out.println("LODTEST far holes " + name + out);
		ctx.getInput().resizeWindow(2560, 1440);
	}

	/** speed: blocks a second, straight ahead. */
	private static void fly(ClientGameTestContext ctx, String name, String file, double speed) {
		ctx.waitTicks(100);
		var way = new StringBuilder();
		double coarse = 0, late = 0;
		int n = 0;
		long shown = 0, soft = 0, holes = 0, when = 0;
		for (int i = 0; i < 160; i++) {
			ctx.runOnClient(mc -> mc.player.setPos(mc.player.getX(), mc.player.getY(), mc.player.getZ() - speed / 20));
			ctx.waitTick();
			int at = i;
			String s = ctx.computeOnClient(mc -> SeedHorizon.lods().missing + " " + (SeedHorizon.lods().unfinished + SeedHorizon.lods().improving()) + " " + SeedHorizon.lods().cells(1440 / (2 * .7002), mc.player.getY()).split("mean ")[1].split(" ")[0] + " " + mc.getFps() + " " + SeedHorizon.lods().visible.size() + " " + SeedHorizon.lods().seeThrough() + " " + SeedHorizon.lods().appearing());
			String[] v = s.split(" ");
			late += Integer.parseInt(v[1]);
			coarse += Double.parseDouble(v[2]);
			shown += Integer.parseInt(v[4]);
			n++;
			holes += Integer.parseInt(v[5]);
			soft += Integer.parseInt(v[6]);
			if (v[5].charAt(0) != '0') when++;
			if (at % 20 == 0) way.append("%n    %d: %s".formatted(at, s));
			if (at == 80 || at == 81) ctx.takeScreenshot("lod-far-" + file + "-" + at);
		}
		System.out.println("LODTEST far fly %s at %.0f blocks a second: cells %.2f px on average, %.0f late, %d tiles, %d soft, HOLES %d in %d of 160 ticks".formatted(name, speed, coarse / n, late / n, shown / n, soft, holes, when) + way);
		ctx.takeScreenshot("lod-far-" + file + "-end");
	}

	private static double wait(ClientGameTestContext ctx, String name, String file, boolean shots) {
		long t = System.nanoTime();
		var way = new StringBuilder();
		double said = 0, done = -1, whole = -1, half = -1, most = -1;
		int calm = 0, shot = 0;
		double[] when = {.5, 1, 2, 4, 8};
		ctx.waitTicks(3);
		while (calm < 6 && (System.nanoTime() - t) / 1e9 < 60) {
			ctx.waitTick();
			double s = (System.nanoTime() - t) / 1e9;
			int[] l = ctx.computeOnClient(mc -> new int[]{SeedHorizon.lods().missing, SeedHorizon.lods().unfinished, SeedHorizon.lods().improving(), SeedHorizon.lods().visible.size(), SeedHorizon.lods().queued()});
			double left = (double) (l[0] + l[2]) / Math.max(1, l[3]);
			if (left < .5 && half < 0) half = s;
			if (left < .1 && most < 0) most = s;
			if (l[0] == 0 && whole < 0) whole = s;
			if (l[0] + l[1] + l[2] == 0) {
				if (calm++ == 0) done = s;
			} else calm = 0;
			if (s > said + (s < 2 ? .25 : 1)) {
				said = s;
				way.append("%n    %.1f s: %d missing, %d unfinished, %d improving of %d, %d queued, %d fps".formatted(s, l[0], l[1], l[2], l[3], l[4], ctx.<Integer, RuntimeException>computeOnClient(mc -> mc.getFps())));
			}
			if (shots && shot < when.length && s > when[shot] && Boolean.getBoolean("lodtest.shots")) ctx.takeScreenshot("lod-far-" + file + "-at" + when[shot++]);
		}
		var cost = new StringBuilder();
		for (var c : Cost.values()) if (c.times.sum() > 0) cost.append(", %s %d x %.2f ms".formatted(c.name().toLowerCase(), c.times.sum(), c.nanos.sum() / 1e6 / c.times.sum()));
		for (int i = 0; i < Cost.LEVEL_TIMES.length; i++) if (Cost.LEVEL_TIMES[i].sum() > 0) cost.append(", %s%d: %d x %.1f".formatted(i % 2 == 0 ? "draft " : "step ", 1 << i / 2, Cost.LEVEL_TIMES[i].sum(), Cost.LEVEL_NANOS[i].sum() / 1e6 / Cost.LEVEL_TIMES[i].sum()));
		Cost.reset();
		System.out.println("LODTEST far %s: half %.1f s, 90 %.1f s, nothing missing %.1f s, done %.1f s, ".formatted(name, half, most, whole, done) + ctx.computeOnClient(mc -> "%,d quads, %d tiles, %d fps".formatted(LodRenderer.quads, LodRenderer.drawn, mc.getFps())) + cost + (Boolean.getBoolean("lodtest.dump") ? way : ""));
		ctx.takeScreenshot("lod-far-" + file);
		return done < 0 ? 60 : done;
	}
}
