package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;

/** Pictures in a row while real chunks take over from the distant land, first standing still, then flying. */
final class MeltTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.vignette().set(false);
			mc.options.renderDistance().set(2);
			Config.INSTANCE.auto = false;
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			server.runCommand("gamemode spectator @a");
			server.runCommand("gamerule advance_time false");
			server.runCommand("gamerule advance_weather false");
			server.runCommand("weather clear");
			server.runCommand("time set noon");
			server.runCommand("tp @a -2600 110 900 180 25");
			String pack = System.getProperty("lodtest.packs", "");
			if (!pack.isEmpty()) ctx.runOnClient(mc -> Shaders.use(pack));
			ctx.waitTicks(40);
			for (int w = 0; w < 400 && ctx.computeOnClient(mc -> SeedHorizon.lods().unfinished > 0 || SeedHorizon.lods().extra > 0); w += 5) ctx.waitTicks(5);
			ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
			ctx.takeScreenshot("lod-melt-lod");
			ctx.runOnClient(mc -> mc.options.renderDistance().set(6));
			shots(ctx, "a", Integer.getInteger("lodtest.stay", 16), 0);
			if (Integer.getInteger("lodtest.stay", 0) > 0) return;
			// Low over the land with the shortest render distance.
			ctx.runOnClient(mc -> {
				mc.options.renderDistance().set(2);
				mc.player.setPos(mc.player.getX(), 88, mc.player.getZ());
				mc.player.setXRot(50);
			});
			ctx.waitTicks(40);
			shots(ctx, "b", 20, 1);
		}
	}

	private static void shots(ClientGameTestContext ctx, String name, int n, int pace) {
		for (int i = 0; i < n; i++) {
			if (pace > 0) ctx.runOnClient(mc -> mc.player.setPos(mc.player.getX(), mc.player.getY(), mc.player.getZ() - pace));
			ctx.waitTick();
			String shot = "lod-melt-%s%02d".formatted(name, i);
			// A pack loses its memory of the last frames when the size changes.
			if (System.getProperty("lodtest.packs", "").isEmpty()) ctx.takeScreenshot(TestScreenshotOptions.of(shot).withSize(960, 540));
			else ctx.takeScreenshot(shot);
			System.out.println("LODTEST shot " + name + i + " " + ctx.computeOnClient(mc -> SeedHorizon.lodRange() + " far " + SeedHorizon.farPlane() + " " + dev.seedhorizon.LodRenderer.farPlaneInUse));
		}
	}
}
