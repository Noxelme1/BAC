package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.Pace;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Pictures in a row while tiles are replaced by finer ones; then what somebody standing still gets to see (-Plodtest.refine=true). */
final class FadeTest {
	static void run(ClientGameTestContext ctx) {
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			boolean refine = Boolean.getBoolean("lodtest.refine");
			ctx.runOnClient(mc -> {
				Mine.use(mc);
				Config.INSTANCE.curvature = Config.Curvature.OFF;
				Config.INSTANCE.fog = Config.Fog.OFF;
				Config.INSTANCE.sharp = refine ? 64 : 0;
				Config.INSTANCE.pixels = refine ? Integer.getInteger("lodtest.part", 6) : 12;
				Config.INSTANCE.refine = false;
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				mc.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.HIDDEN);
				SeedHorizon.settingsChanged();
			});
			PortalTest.pack(ctx);
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set noon", "tp @a 600 230 600 180 10"}) sp.getServer().runCommand(c);
			ctx.waitTicks(40);
			settle(ctx);
			ctx.waitTicks(20);
			ctx.takeScreenshot("lod-fade-00");
			if (refine) {
				ctx.runOnClient(mc -> Config.INSTANCE.refine = true);
				for (int i = 0; i < Integer.getInteger("lodtest.stay", 30); i++) {
					long t = System.nanoTime();
					long f = ctx.computeOnClient(mc -> SeedHorizon.lods().picks * 0 + LodRenderer.frames);
					ctx.waitTicks(40);
					double s = (System.nanoTime() - t) / 1e9;
					System.out.println("LODTEST fade after " + 2 * i + " s: " + ctx.computeOnClient(mc -> "%.0f fps, factor %.2f, so columns of %.1f pixels, %,d quads, %d tiles, %d MB on the card, %d free, queued %d".formatted(
						(LodRenderer.frames - f) / s, Pace.finer, Config.INSTANCE.pixels / Pace.finer, LodRenderer.quads, SeedHorizon.lods().tileCount(), dev.seedhorizon.LodManager.memory >> 20, SeedHorizon.lods().freeOnCard() >> 20, SeedHorizon.lods().queued())));
				}
				ctx.takeScreenshot("lod-fade-99");
				return;
			}
			ctx.runOnClient(mc -> Config.INSTANCE.pixels = 5);
			for (int i = 1; i < 60; i++) {
				ctx.waitTick();
				ctx.takeScreenshot("lod-fade-%02d".formatted(i));
				System.out.println("LODTEST fade picture " + i + ": " + ctx.computeOnClient(mc -> LodRenderer.fading() + " pieces dissolve, queued " + SeedHorizon.lods().queued()));
			}
			settle(ctx);
			ctx.waitTicks(20);
			ctx.takeScreenshot("lod-fade-99");
		}
	}

	private static void settle(ClientGameTestContext ctx) {
		for (int i = 0; i < 2400 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0 || SeedHorizon.lods().extra > 0 || !mc.levelRenderer.hasRenderedAllSections()); i++) ctx.waitTick();
	}
}
