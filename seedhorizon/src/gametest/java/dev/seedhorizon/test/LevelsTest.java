package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodManager;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** The same land in every level of detail, to see whether colours and heights agree. */
final class LevelsTest {
	private static final String BIOMES = "forest birch_forest dark_forest taiga snowy_taiga old_growth_spruce_taiga jungle savanna swamp mangrove_swamp cherry_grove pale_garden plains desert badlands wooded_badlands ocean lukewarm_ocean frozen_ocean windswept_forest grove snowy_plains";

	/** From above each kind of land, so that every biome gives numbers of its own. */
	private static void biomes(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp) {
		String only = System.getProperty("lodtest.spots", "");
		for (String b : (only.isEmpty() ? BIOMES : only).split("[ ,]")) {
			var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace(b));
			var at = sp.getServer().computeOnServer(sv -> {
				var p = sv.overworld().findClosestBiome3d(h -> h.is(key), new net.minecraft.core.BlockPos(600, 70, 600), 12000, 32, 64);
				if (p == null) return null;
				int x = p.getFirst().getX(), z = p.getFirst().getZ();
				return new net.minecraft.core.BlockPos(x, Math.max(63, sv.overworld().getChunk(x >> 4, z >> 4).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR, x & 15, z & 15)), z);
			});
			if (at == null) {
				System.out.println("LODTEST levels no " + b);
				continue;
			}
			sp.getServer().runCommand("tp @a %d %d %d 0 %s".formatted(at.getX(), at.getY() + Integer.getInteger("lodtest.sharp", 170), at.getZ(), Integer.getInteger("lodtest.sharp", 170) > 200 ? "90" : "65"));
			ctx.waitTicks(20);
			// The real blocks never change, so one run with them is enough.
			for (int l = 5; l >= Integer.getInteger("lodtest.stay", 0); l--) {
				int level = l;
				ctx.runOnClient(mc -> {
					LodManager.forced = level;
					Config.INSTANCE.distance = level > 3 ? 300 : 48;
				});
				// Standing still, the choice is made anew only once a second.
				ctx.waitTicks(30);
				for (int i = 0; i < 1200 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0); i++) ctx.waitTick();
				// Real trees come last of all.
				long t0 = System.nanoTime();
				for (int i = 0, calm = 0; i < 6000 && calm < 40; i++) {
					calm = ctx.computeOnClient(mc -> SeedHorizon.lods().queued() + SeedHorizon.lods().unpolished()) == 0 ? calm + 1 : 0;
					ctx.waitTick();
				}
				System.out.printf("LODTEST levels %s %d: done %.1f s later%n", b, l, (System.nanoTime() - t0) / 1e9);
				sp.getServer().runCommand("time set noon");
				ctx.waitTicks(30);
				ctx.takeScreenshot("lod-levels-" + b + "-" + l);
			}
		}
	}

	static void run(ClientGameTestContext ctx) {
		String[] spots = System.getProperty("lodtest.spots", "600 420 600 180 24;600 420 600 0 24;600 420 600 90 24;600 420 600 -90 24").split(";");
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			ctx.runOnClient(mc -> {
				Mine.use(mc);
				mc.options.renderDistance().set(2);
				Config.INSTANCE.distance = 160;
				Config.INSTANCE.curvature = Config.Curvature.OFF;
				Config.INSTANCE.fog = Config.Fog.OFF;
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				SeedHorizon.settingsChanged();
			});
			PortalTest.pack(ctx);
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("time set noon");
			if (System.getProperty("lodtest.part", "").equals("biomes")) {
				ctx.runOnClient(mc -> {
					Config.INSTANCE.distance = 48;
					mc.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.HIDDEN);
					SeedHorizon.settingsChanged();
				});
				biomes(ctx, sp);
				ctx.runOnClient(mc -> LodManager.forced = -1);
				return;
			}
			for (int s = 0; s < spots.length; s++) {
				sp.getServer().runCommand("tp @a " + spots[s]);
				for (int l = 6; l >= 0; l--) {
					int level = l;
					ctx.runOnClient(mc -> LodManager.forced = level);
					ctx.waitTicks(20);
					for (int i = 0; i < 1200 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0); i++) ctx.waitTick();
					for (int i = 0; i < 500 && ctx.computeOnClient(mc -> SeedHorizon.lods().queued() + SeedHorizon.lods().unpolished() > 0); i++) ctx.waitTick();
					ctx.waitTicks(3);
					ctx.runOnClient(mc -> System.out.println("LODTEST levels " + level + ": " + dev.seedhorizon.LodRenderer.quads + " quads, " + SeedHorizon.lods().unpolished() + " to improve"));
					ctx.takeScreenshot("lod-levels-" + s + "-" + l);
				}
			}
			ctx.runOnClient(mc -> LodManager.forced = -1);
		}
	}
}
