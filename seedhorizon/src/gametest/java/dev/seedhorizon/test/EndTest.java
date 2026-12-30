package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.level.levelgen.Heightmap;

/** The End: zooming in must not make anything vanish, and blocks taken away must be gone, although most of its columns have no ground. */
final class EndTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(Integer.getInteger("lodtest.near", 12));
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(Integer.getInteger("lodtest.cap", 60));
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.distance = Config.BORDER;
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			Config.INSTANCE.pixels = 8;
		});
		ctx.getInput().resizeWindow(1600, 900);
		String seed = System.getProperty("lodtest.seed", "1234");
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(seed.startsWith("@") ? UpTest.read(seed.substring(1)) : seed)).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule spawn_mobs false"}) sp.getServer().runCommand(c);
			PortalTest.pack(ctx);
			ctx.getInput().resizeWindow(1600, 900);
			exact();
			int n = 0;
			for (String at : System.getProperty("lodtest.spots", "0 90 0 30 5;1500 110 0 30 5;5000 300 50000 30 12;5000 1000 50000 30 25").split(";")) {
				boolean ground = at.startsWith("g ");
				String to = ground ? at.substring(2) : at;
				sp.getServer().runCommand("execute in minecraft:the_end run tp @a " + to);
				ctx.waitTicks(40);
				// Standing on the island below.
				if (ground) {
					wait(ctx, 30);
					String[] p = to.split(" ");
					int y = ctx.computeOnClient(mc -> mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, mc.player.blockPosition().getX(), mc.player.blockPosition().getZ()));
					System.out.println("LODTEST end ground at " + y);
					sp.getServer().runCommand("execute in minecraft:the_end run tp @a " + p[0] + " " + (y + 1) + " " + p[2] + " " + p[3] + " " + p[4]);
					ctx.waitTicks(20);
				}
				wait(ctx, 60);
				say(ctx, at + " as it is");
				ctx.takeScreenshot("lod-end-" + n + "-0");
				for (double factor : new double[]{4, 30}) {
					ctx.getInput().holdKey(Zoom.key());
					ctx.waitTick();
					ctx.runOnClient(mc -> Zoom.wheel(Math.log(factor / 4) / Math.log(1.35)));
					for (int ticks : new int[]{10, 30, 200}) {
						ctx.waitTicks(ticks);
						say(ctx, at + " zoom " + (int) factor + " after " + ticks);
						ctx.takeScreenshot("lod-end-" + n + "-z" + (int) factor + "-" + ticks);
						if (factor > 4 && ticks == 200) ctx.runOnClient(mc -> SeedHorizon.report("while zoomed"));
					}
					ctx.getInput().releaseKey(Zoom.key());
					ctx.waitTicks(40);
				}
				// The zoom of another mod, if there is one.
				var other = ctx.computeOnClient(mc -> java.util.Arrays.stream(mc.options.keyMappings).filter(k -> k.getName().equals("zoomify.key.zoom")).findFirst().orElse(null));
				if (other != null) {
					ctx.getInput().holdKey(other);
					for (int ticks : new int[]{10, 30, 100}) {
						ctx.waitTicks(ticks);
						say(ctx, at + " other zoom after " + ticks);
						ctx.takeScreenshot("lod-end-" + n + "-zz-" + ticks);
					}
					ctx.getInput().releaseKey(other);
					ctx.waitTicks(20);
				}
				n++;
			}
			dig(ctx, sp);
			ctx.runOnClient(mc -> SeedHorizon.report("from the test"));
			ctx.waitTicks(10);
			ctx.takeScreenshot("lod-end-report");
		}
	}

	/** Takes away the top of an island beside a hole. */
	private static void dig(ClientGameTestContext ctx, TestSingleplayerContext sp) {
		sp.getServer().runCommand("execute in minecraft:the_end run tp @a " + System.getProperty("lodtest.dig", "1500 110 0 30 5"));
		ctx.waitTicks(60);
		wait(ctx, 60);
		int[] p = ctx.computeOnClient(mc -> {
			var l = mc.level;
			int cx = mc.player.blockPosition().getX(), cz = mc.player.blockPosition().getZ();
			for (int r = 0; r < 120; r++) for (int i = -r; i <= r; i++) for (int k = 0; k < 4; k++) {
				int x = cx + (k == 0 ? r : k == 1 ? -r : i), z = cz + (k == 2 ? r : k == 3 ? -r : i), y = l.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
				if (y < 20 || l.getHeight(Heightmap.Types.WORLD_SURFACE, (x & -16) + 15, z) > 0 || l.getHeight(Heightmap.Types.WORLD_SURFACE, x + 3, z) < 20 || l.getHeight(Heightmap.Types.WORLD_SURFACE, x - 3, z) < 20 || l.getHeight(Heightmap.Types.WORLD_SURFACE, x, z + 3) < 20) continue;
				return new int[]{x, y, z};
			}
			return null;
		});
		if (p == null) {
			System.out.println("LODTEST end no rim found");
			return;
		}
		sp.getServer().runCommand("execute in minecraft:the_end run tp @a %d.5 %d %d.5 180 55".formatted(p[0], p[1] + 7, p[2] + 6));
		ctx.waitTicks(60);
		wait(ctx, 30);
		ctx.takeScreenshot("lod-end-dig-0");
		sp.getServer().runCommand("execute in minecraft:the_end run fill %d %d %d %d %d %d air".formatted(p[0] - 1, p[1] - 3, p[2] - 1, p[0] + 1, p[1] + 1, p[2] + 1));
		ctx.waitTicks(60);
		ctx.takeScreenshot("lod-end-dig-1");
		ctx.runOnClient(mc -> Config.INSTANCE.enabled = false);
		ctx.waitTicks(10);
		ctx.takeScreenshot("lod-end-dig-2-real");
		ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
	}

	private static void wait(ClientGameTestContext ctx, int seconds) {
		long t = System.nanoTime();
		for (int calm = 0; calm < 10 && System.nanoTime() - t < seconds * 1_000_000_000L; ) {
			ctx.waitTick();
			calm = ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().busy()) ? 0 : calm + 1;
		}
	}

	private static void say(ClientGameTestContext ctx, String name) {
		ctx.runOnClient(mc -> System.out.printf("LODTEST end %s: range %.0f, %d visible, %d drawn, %d quads, behind hills %d, veiled %d, zoom %.1f strip %.2f, %d fps, sharp %s, %s, step here %s%n", name, SeedHorizon.lods().range, SeedHorizon.lods().visible.size(), LodRenderer.drawn, LodRenderer.quads,
			LodRenderer.behindHills, dev.seedhorizon.Veil.tiles, SeedHorizon.lods().zoom(), SeedHorizon.lods().strip(), mc.getFps(), SeedHorizon.lods().sharp(), SeedHorizon.lods().waiting(), SeedHorizon.lods().shown()));
	}

	/** The islands have to be where the game has them, down to the last bit. */
	private static void exact() {
		try {
			boolean old = false;
			Class<?> c;
			try {
				c = Class.forName("net.minecraft.world.level.levelgen.densityfunction.generator.EndIslandFunction");
			} catch (ClassNotFoundException e) {
				old = true;
				c = Class.forName("net.minecraft.world.level.levelgen.DensityFunctions$EndIslandDensityFunction");
			}
			var noise = new net.minecraft.world.level.levelgen.synth.SimplexNoise(new net.minecraft.world.level.levelgen.LegacyRandomSource(42));
			var plain = java.util.Arrays.stream(noise.getClass().getDeclaredMethods()).filter(m -> m.getName().startsWith("get") && java.util.Arrays.equals(m.getParameterTypes(), new Class<?>[]{double.class, double.class})).findFirst().orElseThrow();
			var method = java.util.Arrays.stream(c.getDeclaredMethods()).filter(m -> m.getName().equals("getHeightValue") && m.getParameterCount() == 3).findFirst().orElseThrow();
			plain.setAccessible(true);
			method.setAccessible(true);
			var random = new java.util.Random(7);
			int wrong = 0, land = 0;
			long game = 0, own = 0;
			for (int k = 0; k < 60000; k++) {
				int most = new int[]{200, 2000, 100000, 3750000}[k & 3], x = random.nextInt(2 * most) - most, z = random.nextInt(2 * most) - most;
				long t = System.nanoTime();
				float best = -100;
				if (old) best = Math.clamp(100 - net.minecraft.util.Mth.sqrt(x * x + z * z) * 8, -100, 80);
				for (int i = -12; i <= 12; i++) for (int j = -12; j <= 12; j++) {
					long px = x / 2 + i, pz = z / 2 + j;
					if (px * px + pz * pz <= 4096 || ((Number) plain.invoke(noise, (double) px, (double) pz)).doubleValue() >= -0.9F) continue;
					float f = (Math.abs((float) px) * 3439 + Math.abs((float) pz) * 147) % 13 + 9, dx = x % 2 - i * 2, dz = z % 2 - j * 2;
					best = Math.max(best, Math.clamp(100 - net.minecraft.util.Mth.sqrt(dx * dx + dz * dz) * f, -100, 80));
				}
				long t2 = System.nanoTime();
				float got = (float) method.invoke(null, noise, x, z);
				own += System.nanoTime() - t2;
				game += t2 - t;
				if (Float.compare(got, best) != 0) wrong++;
				if (got > 0) land++;
			}
			var foreign = dev.seedhorizon.Islands.class.getDeclaredField("foreign");
			foreign.setAccessible(true);
			System.out.println("LODTEST islands: " + wrong + " of 60000 differ, " + land + " with land, " + game / 60000 + " ns before, " + own / 60000 + " ns now, given up " + foreign.get(null));
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}
}
