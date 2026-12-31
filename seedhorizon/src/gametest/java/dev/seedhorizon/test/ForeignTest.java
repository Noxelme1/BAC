package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.Import;
import dev.seedhorizon.SeedHorizon;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Land kept by Distant Horizons or Voxy. "foreign-write" with one of them installed: looks around in a world, so that both that mod and this
 * one keep it. "foreign-read" without it: takes over what lies in lodtest.from and compares it with what this mod kept (lodtest.own).
 */
final class ForeignTest {
	static void run(ClientGameTestContext ctx) {
		boolean write = System.getProperty("lodtest.only").endsWith("write");
		ctx.runOnClient(mc -> {
			mc.options.framerateLimit().set(30);
			mc.options.renderDistance().set(write ? 10 : 4);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			Config.INSTANCE.visitedOnly = !write;
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			for (String c : new String[]{"gamemode spectator @a", "time set noon", "gamerule advance_time false"}) server.runCommand(c);
			if (write) {
				server.runCommand("tp @a 617 150 640 180 20");
				ctx.waitTicks(200);
				for (String w : BuildTest.THINGS) server.runCommand(w);
				ctx.waitTicks(Integer.getInteger("lodtest.stay", 900));
				server.runCommand("tp @a 617 150 1100 180 20");
				ctx.waitTicks(500);
				ctx.takeScreenshot("lod-foreign-own");
				return;
			}
			// Far from what is imported, so that none of it is loaded here.
			server.runCommand("tp @a 617 150 1100 180 10");
			ctx.waitTicks(60);
			for (String from : System.getProperty("lodtest.from").split(";")) {
				long t = System.nanoTime();
				ctx.runOnClient(mc -> Import.start(from.equals("auto") ? null : from));
				ctx.waitTick();
				while (ctx.computeOnClient(mc -> Import.running())) ctx.waitTick();
				System.out.printf("LODTEST foreign: %.1f s%n", (System.nanoTime() - t) / 1e9);
			}
			ctx.waitTicks(40);
			for (int k = 0; k < 600 && ctx.computeOnClient(mc -> SeedHorizon.lods().busy()); k++) ctx.waitTick();
			ctx.waitTicks(40);
			ctx.takeScreenshot("lod-foreign-far");
			server.runCommand("tp @a 609 160 700 180 13");
			ctx.waitTicks(60);
			for (int k = 0; k < 600 && ctx.computeOnClient(mc -> SeedHorizon.lods().busy()); k++) ctx.waitTick();
			System.setProperty("lodtest.zoom", "4");
			ctx.waitTicks(20);
			ctx.takeScreenshot("lod-foreign-near");
			System.setProperty("lodtest.zoom", "1");
		}
		Path game = FabricLoader.getInstance().getGameDir();
		ctx.runOnClient(mc -> {
			try {
				System.out.println("LODTEST foreign compared: " + dev.seedhorizon.Compare.explored(Path.of(System.getProperty("lodtest.own")), game.resolve("seedhorizon/New World/minecraft_overworld")));
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}
		});
	}
}
