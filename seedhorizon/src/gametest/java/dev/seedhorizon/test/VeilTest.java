package dev.seedhorizon.test;

import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Veil;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Moves and turns the camera and takes each picture with and without the land that counts as hidden. Nothing may be missing. */
final class VeilTest {
	static void run(ClientGameTestContext ctx) {
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			ctx.runOnClient(mc -> {
				Mine.use(mc);
				mc.options.renderDistance().set(8);
				mc.options.particles().set(net.minecraft.server.level.ParticleStatus.MINIMAL);
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				SeedHorizon.settingsChanged();
			});
			sp.getServer().runCommand("gamerule advance_time false");
			sp.getServer().runCommand("time set noon");
			sp.getServer().runCommand("gamemode spectator @a");
			PortalTest.pack(ctx);
			// Packs shimmer: only what is clearly different counts, and only more than what differs between two pictures of the same kind.
			double some = System.getProperty("lodtest.packs", "").isEmpty() ? .002 : .02;
			var dice = new java.util.Random(5);
			int bad = 0, all = 0;
			long hidden = 0;
			double worst = 0;
			for (int[] spot : new int[][]{{600, 600}, {-1400, 300}, {2500, -2200}, {300, 3800}, {5200, 1700}}) {
				int ground = sp.getServer().computeOnServer(s -> {
					var l = s.overworld();
					l.getChunk(spot[0] >> 4, spot[1] >> 4);
					return Math.max(63, l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, spot[0], spot[1]));
				});
				sp.getServer().runCommand("tp @a " + spot[0] + " " + (ground + 2) + " " + spot[1] + " 0 5");
				ctx.waitTicks(20);
				for (int i = 0; i < 900 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > SeedHorizon.lods().unpolished() || !mc.levelRenderer.hasRenderedAllSections()); i++) ctx.waitTick();
				for (int n = 0; n < 12; n++) {
					double height = new double[]{1.7, 4, 12, 40}[n % 4], speed = new double[]{0, 4, 12, 33}[dice.nextInt(4)], way = dice.nextDouble() * Math.PI * 2;
					float yaw = dice.nextInt(360), pitch = dice.nextInt(24) - 4, turn = dice.nextInt(13) - 6;
					double x = spot[0] + .5, z = spot[1] + .5, y = ground + height;
					double[] at = {x, y, z};
					for (int i = 0; i < 14; i++) {
						at[0] += Math.cos(way) * speed / 20;
						at[2] += Math.sin(way) * speed / 20;
						float now = yaw + turn * i;
						ctx.runOnClient(mc -> put(mc, at[0], at[1], at[2], now, pitch));
						ctx.waitTick();
					}
					double reach = ctx.computeOnClient(mc -> {
						Veil.frozen = true;
						return Veil.reach();
					});
					// As far as the camera may get before the answer runs out, and turned a little further.
					double off = Math.max(0, reach - .02), a1 = dice.nextDouble() * Math.PI * 2, a2 = (dice.nextDouble() - .5) * Math.PI;
					double fx = at[0] + Math.cos(a1) * Math.cos(a2) * off, fy = at[1] + Math.sin(a2) * off, fz = at[2] + Math.sin(a1) * Math.cos(a2) * off;
					ctx.runOnClient(mc -> put(mc, fx, fy, fz, yaw + turn * 15, pitch));
					var a = ctx.takeScreenshot("lod-veil-a");
					int[] left = ctx.computeOnClient(mc -> new int[]{Veil.tiles, Veil.parts});
					ctx.runOnClient(mc -> Veil.off = true);
					var b = ctx.takeScreenshot("lod-veil-b");
					ctx.runOnClient(mc -> Veil.off = false);
					var c = ctx.takeScreenshot("lod-veil-c");
					ctx.runOnClient(mc -> Veil.frozen = false);
					double gone = EdgeTest.differs(a, b, c) * 100;
					if (some > .01) {
						ctx.runOnClient(mc -> Veil.off = true);
						var d = ctx.takeScreenshot("lod-veil-d");
						ctx.runOnClient(mc -> Veil.off = false);
						gone = Math.max(0, gone - EdgeTest.differs(b, c, d) * 100);
					}
					all++;
					hidden += left[0] + left[1];
					worst = Math.max(worst, gone);
					if (gone > some) {
						bad++;
						try {
							java.nio.file.Files.copy(a, a.resolveSibling("veil" + bad + "a.png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
							java.nio.file.Files.copy(b, b.resolveSibling("veil" + bad + "b.png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
						} catch (java.io.IOException e) {}
					}
					System.out.printf("LODTEST veil spot %d,%d height %.1f speed %.0f reach %.2f: %d tiles + %d parts hidden, %.4f%% of the picture is missing%n", spot[0], spot[1], height, speed, reach, left[0], left[1], gone);
				}
			}
			System.out.printf("LODTEST veil: %d of %d pictures with something missing, worst %.4f%%, %d hidden in all%n", bad, all, worst, hidden);
		}
	}

	private static void put(net.minecraft.client.Minecraft mc, double x, double y, double z, float yaw, float pitch) {
		var p = mc.player;
		p.setPos(x, y, z);
		p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
		p.setYRot(yaw);
		p.setXRot(pitch);
		p.setYHeadRot(yaw);
		p.setOldPosAndRot();
	}
}
