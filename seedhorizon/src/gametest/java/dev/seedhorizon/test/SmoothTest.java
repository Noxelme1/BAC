package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Every kind of edge smoothing: pictures of the same view, and what it costs. */
final class SmoothTest {
	static void run(ClientGameTestContext ctx) {
		String[] spots = System.getProperty("lodtest.spots", "600 170 600 90 18;3000 170 600 0 18;600 2000 600 0 60").split(";");
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			ctx.runOnClient(mc -> {
				Mine.use(mc);
				mc.options.renderDistance().set(8);
				Config.INSTANCE.curvature = Config.Curvature.OFF;
				Config.INSTANCE.refine = false;
				Config.INSTANCE.auto = false;
				mc.options.enableVsync().set(false);
				mc.options.framerateLimit().set(260);
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				mc.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.HIDDEN);
				SeedHorizon.settingsChanged();
			});
			PortalTest.pack(ctx);
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("time set noon");
			for (int s = 0; s < spots.length; s++) {
				sp.getServer().runCommand("tp @a " + spots[s]);
				ctx.waitTicks(40);
				for (int i = 0, calm = 0; i < 1200 && calm < 40; i++) {
					calm = ctx.computeOnClient(mc -> SeedHorizon.lods().queued() + SeedHorizon.lods().unpolished()) == 0 ? calm + 1 : 0;
					ctx.waitTick();
				}
				// In turns, as other programs come and go. The first turn is for the pictures only.
				var times = new java.util.ArrayList<java.util.List<Double>>();
				for (int i = 0; i < Config.Smoothing.values().length; i++) times.add(new java.util.ArrayList<>());
				for (int round = 0; round < 9; round++) for (var how : Config.Smoothing.values()) {
					ctx.runOnClient(mc -> Config.INSTANCE.smooth = how);
					ctx.waitTicks(round == 0 ? 60 : 42);
					if (round == 0) ctx.takeScreenshot("lod-smooth-" + s + "-" + how.ordinal());
					else times.get(how.ordinal()).add(1000.0 / ctx.computeOnClient(mc -> mc.getFps()));
				}
				for (var t : times) t.sort(null);
				System.out.printf("LODTEST smooth %d: median %.2f ms without, %.2f fast, %.2f nice (from %.2f %.2f %.2f to %.2f %.2f %.2f), %d quads%n", s, times.get(0).get(4), times.get(1).get(4), times.get(2).get(4),
					times.get(0).get(0), times.get(1).get(0), times.get(2).get(0), times.get(0).get(7), times.get(1).get(7), times.get(2).get(7), ctx.computeOnClient(mc -> LodRenderer.quads));
			}
			ctx.runOnClient(mc -> Config.INSTANCE.smooth = Config.Smoothing.OFF);
		}
	}
}
