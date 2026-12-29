package dev.seedhorizon.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Walks with view bobbing. The distance must stay where it is on the screen. */
final class BobTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			PortalTest.pack(ctx);
			var server = sp.getServer();
			server.runCommand("gamemode creative @a");
			server.runCommand("time set 2000");
			server.runCommand("gamerule advance_time false");
			ctx.runOnClient(mc -> {
				mc.options.renderDistance().set(4);
				mc.options.bobView().set(true);
			});
			server.runCommand("forceload add 598 610 603 642");
			server.runCommand("tp @a 600.5 150 640.5 180 5");
			ctx.waitTicks(80);
			server.runCommand("fill 598 149 612 603 149 642 smooth_stone");
			server.runCommand("tp @a 600.5 150 640.5 180 5");
			ctx.waitTicks(80);
			ctx.getInput().holdKey(o -> o.keyUp);
			ctx.waitTicks(10);
			for (int i = 0; i < 10; i++) {
				ctx.takeScreenshot("lod-bob-" + i);
				ctx.waitTicks(1);
			}
			ctx.getInput().releaseKey(o -> o.keyUp);
			System.out.println("LODTEST bob walked to " + ctx.computeOnClient(mc -> mc.player.position()));
		}
	}
}
