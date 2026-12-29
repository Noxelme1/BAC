package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.TileData;
import dev.seedhorizon.Zoom;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** From very high up, like in the pictures of the player: water below, gaps on small planets, and packs. lodtest.spots: km,height,pitch,blocks across;... */
final class UpTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			mc.options.enableVsync().set(false);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.distance = Config.BORDER;
			Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "6"));
		});
		ctx.getInput().resizeWindow(1920, 1080);
		String seed = System.getProperty("lodtest.seed", "1234");
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(seed.startsWith("@") ? read(seed.substring(1)) : seed)).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set noon"}) sp.getServer().runCommand(c);
			ctx.waitTicks(60);
			PortalTest.pack(ctx);
			ctx.waitTicks(20);
			ctx.runOnClient(mc -> mc.options.renderDistance().set(Integer.getInteger("lodtest.part", 2)));
			int n = 0;
			for (String spot : System.getProperty("lodtest.spots", "300,1000000,90,190").split(";")) {
				double[] p = java.util.Arrays.stream(spot.split(",")).mapToDouble(Double::parseDouble).toArray();
				ctx.runOnClient(mc -> {
					Config.INSTANCE.bend((int) (p[0] * 1000));
					SeedHorizon.settingsChanged();
				});
				double x = p.length > 4 ? p[4] : .5, z = p.length > 5 ? p[5] : .5;
				sp.getServer().runCommand("tp @a " + x + " " + (long) p[1] + " " + z + " -45 " + p[2]);
				ctx.waitTicks(30);
				long begun = System.nanoTime();
				settle(ctx);
				double took = 1.5 + (System.nanoTime() - begun) / 1e9;
				double far = (p[1] - 64) / Math.sin(Math.toRadians(p[2])), factor = p[3] <= 0 ? 1 : Math.clamp(2 * far * Math.tan(Math.toRadians(35)) * 16 / 9 / p[3], 1, Zoom.MOST);
				if (factor > 1) {
					ctx.getInput().holdKey(Zoom.key());
					ctx.waitTick();
					ctx.runOnClient(mc -> Zoom.wheel(Math.log(factor / 4) / Math.log(1.35)));
					ctx.waitTicks(20);
					ctx.takeScreenshot("lod-up-" + n + "-early");
					settle(ctx);
				}
				ctx.waitTicks(20);
				String s = spot;
				ctx.runOnClient(mc -> {
					System.out.printf("LODTEST up %s: zoom %.0f, %d quads, %s%n", s, Zoom.factor(), LodRenderer.quads, SeedHorizon.lods().waiting());
					if (p[2] == 90) water((int) p[3] / 2);
				});
				if (System.getProperty("lodtest.cap") != null) {
					double sum = 0;
					ctx.runOnClient(mc -> java.util.Arrays.fill(SeedHorizon.CPU, 0));
					for (int f = 0; f < 5; f++) {
						ctx.waitTicks(22);
						sum += ctx.computeOnClient(mc -> mc.getFps());
					}
					double fps = sum / 5;
					System.out.printf("LODTEST fps %.0f, %.2f ms%n", fps, 1000 / fps);
					ctx.runOnClient(mc -> {
						var c = SeedHorizon.CPU;
						double all = fps * 5.5 * 1e6;
						System.out.printf("LODTEST load sharp after %.1f s, own CPU ms pick %.2f prepare %.2f draw %.2f, %d draws, %d tiles, pixels %.0f, pace %.2f finer %.2f, %s%n", took, c[0] / all, c[1] / all, c[2] / all, LodRenderer.draws(), LodRenderer.drawn, Config.INSTANCE.pixels, dev.seedhorizon.Pace.scale, dev.seedhorizon.Pace.finer, SeedHorizon.lods().shown());
					});
				}
				ctx.takeScreenshot("lod-up-" + n++);
				ctx.getInput().releaseKey(Zoom.key());
				ctx.waitTicks(20);
			}
		}
	}

	static String read(String file) {
		try {
			return Files.readString(Path.of(file)).strip();
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	private static void settle(ClientGameTestContext ctx) {
		for (int i = 0; i < 600 && !ctx.computeOnClient(mc -> SeedHorizon.lods() != null && SeedHorizon.lods().sharp()); i++) ctx.waitTick();
	}

	/** What the tiles around the middle are made of. */
	private static void water(int reach) {
		var mc = net.minecraft.client.Minecraft.getInstance();
		double cx = mc.player.getX(), cz = mc.player.getZ();
		for (var t : SeedHorizon.lods().visible) {
			if (t.x0 > cx + reach || t.z0 > cz + reach || t.x0 + t.size < cx - reach || t.z0 + t.size < cz - reach) continue;
			try {
				var f = t.getClass().getDeclaredField("data");
				f.setAccessible(true);
				var d = (TileData) ((java.lang.ref.SoftReference<?>) f.get(t)).get();
				var r = t.getClass().getDeclaredField("replaced");
				r.setAccessible(true);
				var q = t.getClass().getDeclaredField("rushed");
				q.setAccessible(true);
				var e = t.getClass().getDeclaredField("deep");
				e.setAccessible(true);
				int wet = 0, dry = 0;
				if (d != null) for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
					int i = TileData.idx(x, z);
					if (d.water[i] != TileData.NONE) wet++;
					else if (d.ground[i] < 60) dry++;
				}
				System.out.println("LODTEST up   step " + t.step + " at " + t.x0 + " " + t.z0 + " draft " + t.draft + " rushed " + q.get(t) + " deep " + e.get(t) + " replaced " + Integer.toHexString((int) r.get(t)) + " wet " + (d == null ? "?" : wet + " low and dry " + dry) + " water quads " + (t.water == null ? 0 : t.mesh.waterParts[t.mesh.waterParts.length - 1]));
			} catch (ReflectiveOperationException x) {
				throw new AssertionError(x);
			}
		}
	}
}
