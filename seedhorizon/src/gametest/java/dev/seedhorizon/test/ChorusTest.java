package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** Chorus as distant land beside the real blocks, from the same place: first with next to no chunks, then with chunks alone. */
final class ChorusTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(12);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(30);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.distance = Config.BORDER;
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			if (System.getProperty("lodtest.sharpness") != null) {
				Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness"));
				Config.INSTANCE.auto = false;
			}
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(System.getProperty("lodtest.seed", "1234"))).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule spawn_mobs false", "gamerule random_tick_speed 0"}) sp.getServer().runCommand(c);
			PortalTest.pack(ctx);
			int wide = Integer.getInteger("lodtest.wide", 1600);
			ctx.getInput().resizeWindow(wide, wide * 9 / 16);
			sp.getServer().runCommand("execute in minecraft:the_end run tp @a " + System.getProperty("lodtest.at", "1400 110 1150 0 30"));
			ctx.waitTicks(60);
			wait(ctx, 60);
			BlockPos p = ctx.computeOnClient(mc -> {
				var me = mc.player.blockPosition();
				for (int r = 0; r < 100; r++) for (int i = -r; i <= r; i++) for (int k = 0; k < 4; k++) {
					int x = me.getX() + (k == 0 ? r : k == 1 ? -r : i), z = me.getZ() + (k == 2 ? r : k == 3 ? -r : i), y = mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
					if (y > 20 && mc.level.getBlockState(new BlockPos(x, y - 1, z)).is(Blocks.CHORUS_FLOWER)) return new BlockPos(x, y - 4, z);
				}
				return null;
			});
			System.out.println("LODTEST chorus found " + (p != null));
			if (p == null) return;
			int n = 0;
			// Any places: ours, and the real blocks from there.
			for (String at : System.getProperty("lodtest.spots", "").split(";")) if (!at.isEmpty()) {
				ctx.runOnClient(mc -> mc.options.renderDistance().set(2));
				sp.getServer().runCommand("execute in minecraft:the_end run tp @a " + at);
				ctx.waitTicks(60);
				wait(ctx, 60);
				ctx.waitTicks(40);
				ctx.runOnClient(mc -> System.out.printf("LODTEST chorus %s: %d quads, %d tiles, %s%n", at, LodRenderer.quads, LodRenderer.drawn, java.util.Arrays.toString(LodRenderer.BY_STEP)));
				ctx.takeScreenshot("lod-chorus-" + n + "-lods");
				ctx.runOnClient(mc -> {
					mc.options.renderDistance().set(16);
					Config.INSTANCE.enabled = false;
				});
				ctx.waitTicks(260);
				ctx.takeScreenshot("lod-chorus-" + n++ + "-real");
				ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
			}
			for (int away : java.util.Arrays.stream(System.getProperty("lodtest.away", "44,90,220").split(",")).filter(a -> !a.isEmpty()).mapToInt(Integer::parseInt).toArray()) {
				// 2 chunks around the camera are real, everything beyond is ours.
				ctx.runOnClient(mc -> mc.options.renderDistance().set(2));
				sp.getServer().runCommand("execute in minecraft:the_end run tp @a %d.5 %d %d.5 180 %d".formatted(p.getX(), p.getY() + (away > 50 ? away / 4 : 3), p.getZ() + away, away > 50 ? 14 : 5));
				ctx.waitTicks(60);
				wait(ctx, 60);
				ctx.waitTicks(40);
				ctx.runOnClient(mc -> System.out.printf("LODTEST chorus %d: %d quads, %d tiles, %d fps, %s%n", away, LodRenderer.quads, LodRenderer.drawn, mc.getFps(), java.util.Arrays.toString(LodRenderer.BY_STEP)));
				ctx.takeScreenshot("lod-chorus-" + n + "-lods");
				// What the picture costs the graphics card, briefly with a looser brake.
				ctx.runOnClient(mc -> {
					mc.options.framerateLimit().set(120);
					LodRenderer.timer = PxTest::stamp;
				});
				ctx.waitTicks(40);
				ctx.runOnClient(mc -> PxTest.CARD.clear());
				ctx.waitTicks(80);
				ctx.runOnClient(mc -> {
					long[] t = PxTest.CARD.toLongArray();
					java.util.Arrays.sort(t);
					System.out.printf("LODTEST chorus %d: card %.3f ms in the middle of %d pictures, %d fps%n", away, t.length == 0 ? 0 : t[t.length / 2] / 1e6, t.length, mc.getFps());
					LodRenderer.timer = null;
				});
				ctx.runOnClient(mc -> mc.options.framerateLimit().set(30));
				ctx.runOnClient(mc -> {
					mc.options.renderDistance().set(away > 200 ? 20 : 12);
					Config.INSTANCE.enabled = false;
				});
				ctx.waitTicks(away > 200 ? 400 : 200);
				ctx.takeScreenshot("lod-chorus-" + n + "-real");
				ctx.runOnClient(mc -> Config.INSTANCE.enabled = true);
				n++;
			}
		}
	}

	private static void wait(ClientGameTestContext ctx, int seconds) {
		long t = System.nanoTime();
		for (int calm = 0; calm < 10 && System.nanoTime() - t < seconds * 1_000_000_000L; ) {
			ctx.waitTick();
			calm = ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().busy()) ? 0 : calm + 1;
		}
	}
}
