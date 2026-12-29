package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** What somebody sees right after entering: pictures in a row in a new world, in one opened again, and after a teleport. */
final class EnterTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			Mine.use(mc);
			mc.options.renderDistance().set(8);
			mc.options.simulationDistance().set(8);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		ctx.runOnClient(mc -> {
			for (var b : net.minecraft.core.registries.BuiltInRegistries.BLOCK) if (b.defaultBlockState().isSolidRender()) {
				int k = dev.seedhorizon.Looks.of(b).top().turns();
				if (k != 0) System.out.println("LODTEST enter turns " + k + " " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath());
			}
			int wrong = 0;
			for (int i = 0; i < 100_000; i++) {
				int x = i * 7919 - 300_000_000, y = i % 380 - 64, z = i * -104_729;
				if (dev.seedhorizon.Mesher.lies(x, y, z) != net.minecraft.util.RandomSource.create(net.minecraft.util.Mth.getSeed(x, y, z)).nextInt(4)) wrong++;
			}
			if (wrong > 0) throw new AssertionError(wrong + " blocks lie wrong");
		});
		net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(System.getProperty("lodtest.seed", "1234"))).create()) {
			save = sp.getWorldSave();
			shots(ctx, "new", 40);
			for (String c : new String[]{"gamemode creative @a", "gamerule advance_time false", "gamerule advance_weather false", "time set noon", "tp @a 2500 100 -2200 30 20"}) sp.getServer().runCommand(c);
			shots(ctx, "tp", 40);
			ctx.waitTicks(60);
		}
		try (var sp = save.open()) {
			shots(ctx, "again", 40);
		}
	}

	private static void shots(ClientGameTestContext ctx, String name, int n) {
		for (int i = 0; i < n; i++) {
			ctx.waitTick();
			ctx.takeScreenshot("lod-enter-%s%02d".formatted(name, i));
			System.out.println("LODTEST enter " + name + i + " " + System.nanoTime() / 1000000 % 1000000 + " ms: " + ctx.computeOnClient(mc -> LodRenderer.fading() + " pieces dissolve, " + (SeedHorizon.lods() == null ? "" : SeedHorizon.lods().waiting())));
		}
	}
}
