package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;

/** The built in zoom: key, wheel, mouse, and how quickly what is seen gets sharp. */
final class ZoomTest {
	private static final DoubleArrayList AT = new DoubleArrayList(), WHEN = new DoubleArrayList();

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		LevelExtractionEvents.END_EXTRACTION.register(c -> {
			AT.add(Math.log(Zoom.factor()));
			WHEN.add(System.nanoTime() / 1e6);
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			PortalTest.pack(ctx);
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("gamerule advance_time false");
			sp.getServer().runCommand("time set noon");
			ctx.runOnClient(mc -> {
				if (Boolean.getBoolean("lodtest.mine")) Mine.use(mc);
				Config.INSTANCE.distance = Config.BORDER;
				Config.INSTANCE.curvature = Config.Curvature.OFF;
				Config.INSTANCE.pixels = 3;
				Config.INSTANCE.refine = Config.INSTANCE.auto = false;
			});
			for (String pitch : System.getProperty("lodtest.part", "3,0.15").split(",")) {
				sp.getServer().runCommand("tp @a 0 160 0 45 " + pitch);
				ctx.waitTicks(40);
				sharp(ctx, "pitch " + pitch, 60);
				float speed = ctx.computeOnClient(mc -> mc.player.getAbilities().getFlyingSpeed());
				moves(ctx, "pressed", () -> ctx.getInput().holdKey(Zoom.key()));
				for (int clicks : Integer.getInteger("lodtest.stay", 0) > 500 ? new int[]{12} : new int[]{0, 6, 6, 8}) {
					if (clicks > 0) moves(ctx, clicks + " clicks", () -> { for (int i = 0; i < clicks; i++) ctx.getInput().scroll(1); });
					sharp(ctx, "pitch " + pitch, 45);
				}
				if (ctx.computeOnClient(mc -> mc.player.getAbilities().getFlyingSpeed()) != speed) throw new AssertionError("the wheel did something else as well");
				turn(ctx);
				moves(ctx, "released", () -> ctx.getInput().releaseKey(Zoom.key()));
				ctx.waitTicks(10);
				if (Zoom.factor() > 1.01) throw new AssertionError("still zoomed: " + Zoom.factor());
				turn(ctx);
			}
		}
	}

	/** Every frame has to go on in the same direction, and never by much at once. */
	private static void moves(ClientGameTestContext ctx, String what, Runnable how) {
		ctx.runOnClient(mc -> { AT.clear(); WHEN.clear(); });
		how.run();
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> {
			double most = 0, jerk = 0, was = 0;
			int back = 0, moving = 0;
			double way = AT.getDouble(AT.size() - 1) - AT.getDouble(0);
			for (int i = 1; i < AT.size(); i++) {
				double d = AT.getDouble(i) - AT.getDouble(i - 1), v = d / Math.max(.1, WHEN.getDouble(i) - WHEN.getDouble(i - 1));
				if (d != 0) moving++;
				if (d * way < -1e-9) back++;
				most = Math.max(most, Math.abs(d));
				jerk = Math.max(jerk, Math.abs(v - was));
				was = v;
			}
			System.out.printf("LODTEST zoom %s: now %.1f times, %d frames in motion, biggest step %.1f %%, wrong way %d%n", what, Zoom.factor(), moving, 100 * (Math.exp(most) - 1), back);
		});
	}

	private static void turn(ClientGameTestContext ctx) {
		float yaw = ctx.computeOnClient(mc -> mc.player.getYRot());
		// A window without focus does not catch the mouse, so go in one step later.
		ctx.runOnClient(mc -> {
			try {
				var moved = net.minecraft.client.MouseHandler.class.getDeclaredField("accumulatedDX");
				var turn = net.minecraft.client.MouseHandler.class.getDeclaredMethod("turnPlayer", double.class);
				moved.setAccessible(true);
				turn.setAccessible(true);
				moved.setDouble(mc.mouseHandler, 100);
				turn.invoke(mc.mouseHandler, .01);
				moved.setDouble(mc.mouseHandler, 0);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
		float to = ctx.computeOnClient(mc -> mc.player.getYRot());
		System.out.printf("LODTEST zoom %.0f times: the mouse turns by %.5f degrees%n", Zoom.factor(), to - yaw);
	}

	private static void sharp(ClientGameTestContext ctx, String where, int seconds) {
		long t = System.nanoTime();
		double all = -1;
		while ((System.nanoTime() - t) / 1e9 < seconds) {
			ctx.waitTicks(2);
			if (ctx.computeOnClient(mc -> SeedHorizon.lods() != null && SeedHorizon.lods().unfinished == 0 && SeedHorizon.lods().missing == 0)) {
				all = (System.nanoTime() - t) / 1e9;
				break;
			}
		}
		ctx.runOnClient(mc -> { WHEN.clear(); Arrays.fill(SeedHorizon.CPU, 0); });
		ctx.waitTicks(Integer.getInteger("lodtest.stay", 40));
		double done = all;
		ctx.runOnClient(mc -> {
			double[] d = new double[WHEN.size() - 1];
			for (int i = 0; i < d.length; i++) d[i] = WHEN.getDouble(i + 1) - WHEN.getDouble(i);
			Arrays.sort(d);
			System.out.printf("LODTEST zoom %.0f times, %s: sharp after %.1f s, %d open, middle %.2f ms, slowest 1%% %.1f ms, %d quads, %d tiles drawn, %d hidden, pick %.2f prepare %.2f draw %.2f, waiting %d, held back %.2f, %s%n", Zoom.factor(), where, done, SeedHorizon.lods().unfinished, d[d.length / 2], d[d.length * 99 / 100], dev.seedhorizon.LodRenderer.quads, dev.seedhorizon.LodRenderer.drawn, dev.seedhorizon.LodRenderer.behindHills, SeedHorizon.CPU[0] / 1e6 / d.length, SeedHorizon.CPU[1] / 1e6 / d.length, SeedHorizon.CPU[2] / 1e6 / d.length, SeedHorizon.lods().queued(), SeedHorizon.lods().strip(),
				SeedHorizon.lods().shown().replaceAll("(?s).*(all \\d+ MB)", "$1"));
		});
		var picture = ctx.takeScreenshot("lod-zoom-" + where.replace("pitch ", "") + "-" + Math.round(Zoom.factor()));
		// Up to here the upper edge shows the sky at noon.
		if (Zoom.factor() < 5) try {
			var image = javax.imageio.ImageIO.read(picture.toFile());
			long sum = 0;
			for (int x = 0; x < image.getWidth(); x++) sum += image.getRGB(x, 2) & 255;
			long blue = sum / image.getWidth();
			System.out.printf("LODTEST zoom %.0f times, %s: blue of the sky %d, land up to %.0f blocks%n", Zoom.factor(), where, blue, ctx.computeOnClient(mc -> SeedHorizon.lodRange()));
			if (blue < 60) throw new AssertionError("black sky");
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
	}
}
