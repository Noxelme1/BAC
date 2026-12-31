package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Temporal;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Smoothing over time: standing still, turning slowly and walking, against no smoothing, and what it costs the card. lodtest.spots: x y z yaw pitch;... */
final class TemporalTest {
	static void run(ClientGameTestContext ctx) {
		int wide = Integer.getInteger("lodtest.wide", 2560), rd = Integer.getInteger("lodtest.near", 8);
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(rd);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(30);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			mc.options.fov().set(Integer.getInteger("lodtest.fov", 90));
			Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "1"));
			Config.INSTANCE.auto = Config.INSTANCE.refine = false;
			Config.INSTANCE.fog = Config.Fog.OFF;
			Config.INSTANCE.distance = 1875000;
			Config.INSTANCE.bend(0);
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			PortalTest.pack(ctx);
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set 3000"}) sp.getServer().runCommand(c);
			ctx.getInput().resizeWindow(wide, wide * 9 / 16);
			// The player in the picture: moves otherwise than the land behind.
			if (Boolean.getBoolean("lodtest.third")) {
				sp.getServer().runCommand("gamemode creative @a");
				ctx.runOnClient(mc -> {
					mc.player.getAbilities().flying = true;
					mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
				});
			}
			String[] spots = System.getProperty("lodtest.spots", "-1312 974 352 0 0;-1312 180 352 0 10").split(";");
			for (int s = 0; s < spots.length; s++) {
				sp.getServer().runCommand("tp @a " + spots[s]);
				ctx.waitTicks(60);
				for (int k = 0; k < 1500 && ctx.computeOnClient(mc -> SeedHorizon.lods().busy()); k++) ctx.waitTick();
				ctx.waitTicks(60);
				for (var how : new Config.Smoothing[]{Config.Smoothing.OFF, Boolean.getBoolean("lodtest.shaded") ? Config.Smoothing.SHADED : Config.Smoothing.TEMPORAL}) {
					String name = "lod-temporal-" + s + "-" + (how == Config.Smoothing.OFF ? "off" : "on");
					sp.getServer().runCommand("tp @a " + spots[s]);
					ctx.runOnClient(mc -> Config.INSTANCE.smooth = how);
					ctx.waitTicks(60);
					for (int i = 0; i < 3; i++) {
						ctx.takeScreenshot(name + "-still" + i);
						ctx.waitTick();
					}
					for (int i = 0; i < 24; i++) {
						ctx.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + .03F));
						ctx.waitTick();
						if (i > 18) ctx.takeScreenshot(name + "-turn" + i);
					}
					for (int i = 0; i < 24; i++) {
						ctx.runOnClient(mc -> mc.player.setPos(mc.player.position().add(.7, 0, .7)));
						ctx.waitTick();
						if (i > 20) ctx.takeScreenshot(name + "-walk" + i);
					}
				}
				ctx.runOnClient(mc -> {
					mc.options.framerateLimit().set(120);
					Temporal.timer = PxTest::stamp;
				});
				ctx.waitTicks(40);
				ctx.runOnClient(mc -> PxTest.CARD.clear());
				ctx.waitTicks(80);
				int spot = s;
				ctx.runOnClient(mc -> {
					long[] t = PxTest.CARD.toLongArray();
					java.util.Arrays.sort(t);
					System.out.printf("LODTEST temporal %d: card %.3f ms in the middle of %d pictures, %d fps, %d quads%n", spot, t.length == 0 ? 0 : t[t.length / 2] / 1e6, t.length, mc.getFps(), LodRenderer.quads);
					Temporal.timer = null;
				});
				ctx.runOnClient(mc -> {
					mc.options.framerateLimit().set(30);
					Config.INSTANCE.smooth = Config.Smoothing.OFF;
				});
			}
		}
	}
}
