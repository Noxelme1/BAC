package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** From very high up straight in on single trees: how long until the middle of the picture and all of it is sharp. */
final class DeepTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(260);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.distance = Config.BORDER;
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "6"));
			Config.INSTANCE.refine = Config.INSTANCE.auto = false;
		});
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents.END_EXTRACTION.register(c -> middle());
		ctx.getInput().resizeWindow(1920, 1080);
		boolean pictures = Boolean.getBoolean("lodtest.big");
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set noon"}) sp.getServer().runCommand(c);
			for (int[] from : System.getProperty("lodtest.part", "high").equals("low") ? new int[][]{{150, 3}, {150, 8}, {300, 4}, {700, 6}, {1500, 15}} : new int[][]{{1500, 55}, {10_000, 55}, {1_000_000, 55}, {10_000_000, 55}}) for (int yaw : Boolean.getBoolean("lodtest.big") ? new int[]{30, 75} : new int[]{30, 75, 120}) {
				int height = from[0], pitch = from[1];
				sp.getServer().runCommand("tp @a 0 " + height + " 0 " + yaw + " " + pitch);
				ctx.waitTicks(20);
				wait(ctx, 20);
				// 500 blocks from side to side, as in the video.
				double far = height / Math.sin(Math.toRadians(pitch)), factor = Math.clamp(2 * far * Math.tan(Math.toRadians(35)) * 16 / 9 / 500, 4, Zoom.MOST);
				ctx.getInput().holdKey(Zoom.key());
				ctx.waitTick();
				ctx.runOnClient(mc -> Zoom.wheel(Math.log(factor / 4) / Math.log(1.35)));
				long start = System.nanoTime();
				double out = (height - 64) / Math.tan(Math.toRadians(pitch));
				ctx.runOnClient(mc -> {
					atX = -Math.sin(Math.toRadians(yaw)) * out;
					atZ = Math.cos(Math.toRadians(yaw)) * out;
					STEPS.setLength(0);
					lastStep = 0;
					since = start;
				});
				String name = height + "-" + yaw;
				if (pictures) for (int tenths : new int[]{5, 10, 15, 20, 30, 50, 80}) {
					while (System.nanoTime() - start < tenths * 100_000_000L) ctx.waitTick();
					ctx.takeScreenshot("lod-deep-%s-%02d".formatted(name, tenths));
				}
				// The zoom itself takes a moment.
				while (Math.abs(Zoom.factor() / factor - 1) > .02 && System.nanoTime() - start < 3e9) ctx.waitTick();
				ctx.waitTick();
				double all = wait(ctx, 30);
				all = all < 0 ? all : (System.nanoTime() - start) / 1e9;
				double done = all;
				ctx.runOnClient(mc -> System.out.printf("LODTEST deep height %d yaw %d zoom %.0f: all there %.2f s, sharp %.2f s, %d open, %d tiles, %d quads, %d fps, %s%n", height, yaw, Zoom.factor(), first, done, SeedHorizon.lods().unfinished, LodRenderer.drawn, LodRenderer.quads, mc.getFps(), SeedHorizon.lods().waiting()));
				ctx.waitTicks(12);
				System.out.println("LODTEST deep   middle" + STEPS);
				ctx.runOnClient(mc -> System.out.println("LODTEST deep   " + SeedHorizon.lods().cells(540 / Math.tan(Math.toRadians(35)) * Zoom.factor(), height - 64) + ", " + LodRenderer.quads + " quads, " + mc.getFps() + " fps"));
				ctx.waitTicks(12);
				ctx.takeScreenshot("lod-deep-" + name + "-end");
				ctx.getInput().releaseKey(Zoom.key());
				ctx.waitTicks(20);
			}
		}
	}

	private static double first;
	private static double atX, atZ;
	private static long since;
	private static final StringBuilder STEPS = new StringBuilder();
	private static int lastStep;

	/** Which size of blocks the middle of the picture shows, whenever it changes. */
	private static void middle() {
		if (since == 0 || SeedHorizon.lods() == null) return;
		int step = 0;
		for (var t : SeedHorizon.lods().visible) if (atX >= t.x0 && atX < t.x0 + t.size && atZ >= t.z0 && atZ < t.z0 + t.size && (step == 0 || t.step < step)) step = t.step;
		if (step != lastStep) STEPS.append(" %.2f:%d".formatted((System.nanoTime() - since) / 1e9, step));
		// It must never fall back to coarse land.
		if (lastStep != 0 && step > lastStep * 4) STEPS.append(" BACK");
		lastStep = step;
	}

	private static double wait(ClientGameTestContext ctx, int seconds) {
		long t = System.nanoTime();
		first = -1;
		while (System.nanoTime() - t < seconds * 1_000_000_000L) {
			ctx.waitTick();
			if (first < 0 && ctx.computeOnClient(mc -> SeedHorizon.lods() != null && SeedHorizon.lods().missing == 0)) first = (System.nanoTime() - t) / 1e9;
			if (ctx.computeOnClient(mc -> SeedHorizon.lods() != null && SeedHorizon.lods().sharp())) return (System.nanoTime() - t) / 1e9;
		}
		return -1;
	}
}
