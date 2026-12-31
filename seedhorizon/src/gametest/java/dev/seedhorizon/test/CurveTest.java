package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;

/** Changes the radius of the planet while playing: it must show at once and tear no holes. */
final class CurveTest {
	private static int holes, frames;
	private static double range;

	static void run(ClientGameTestContext ctx) {
		String pack = System.getProperty("lodtest.packs", "").split(";")[0];
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			Config.INSTANCE.forceVulkan = false;
			Config.INSTANCE.auto = false;
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("8675309")).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("time set noon");
			sp.getServer().runCommand("tp @a 0 140 0 45 2");
			if (!pack.isEmpty()) ctx.runOnClient(mc -> Shaders.use(pack));
			ctx.waitTicks(20);
			rest(ctx);
			LevelExtractionEvents.END_EXTRACTION.register(c -> {
				if (SeedHorizon.lods() == null) return;
				if (SeedHorizon.lods().empty > 0) holes++;
				if (frames++ == 0) range = SeedHorizon.lods().range;
			});
			ctx.takeScreenshot("lod-curve-natural");
			if (System.getProperty("lodtest.only").contains("border")) {
				border(ctx, sp);
				return;
			}
			if (System.getProperty("lodtest.only").contains("holes")) {
				holes(ctx, sp);
				return;
			}
			if (System.getProperty("lodtest.only").contains("globe")) {
				globe(ctx, sp);
				return;
			}
			if (System.getProperty("lodtest.only").contains("inside")) {
				globe(ctx, sp);
				return;
			}
			for (int km : (pack.isEmpty() ? new int[]{10, 5, 2, 1, 10} : new int[]{10, 3, 1})) {
				ctx.runOnClient(mc -> {
					Config.INSTANCE.bend(km * 1000);
					SeedHorizon.settingsChanged();
					holes = frames = 0;
				});
				ctx.waitTick();
				double first = ctx.computeOnClient(mc -> range);
				long t = System.nanoTime();
				rest(ctx);
				System.out.printf("LODTEST curve %d km: range %.0f blocks in the first frame after the change, edges renewed after %.1f s, frames with holes %d of %d%n", km, first, (System.nanoTime() - t) / 1e9, holes, frames);
				ctx.waitTicks(3);
				ctx.takeScreenshot("lod-curve-" + km);
			}
		}
	}

	/** At the end of the world, where the game makes no more chunks, and with a view as far as numbers go. */
	private static void border(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp) {
		int i = 0;
		for (String a : new String[]{"64 29999900 150 0 -90 5", "" + Config.FARTHEST + " 29999900 150 0 -90 5", "" + Config.FARTHEST + " 29999900 1500 29999900 -45 20", "" + Config.FARTHEST + " 0 1500 0 -45 10", "" + Config.FARTHEST + " 0 200000 0 -45 40"}) {
			String[] p = a.split(" ", 2);
			sp.getServer().runCommand("tp @a " + p[1]);
			ctx.runOnClient(mc -> {
				Config.INSTANCE.curvature = Config.Curvature.OFF;
				Config.INSTANCE.distance = Integer.parseInt(p[0]);
				SeedHorizon.settingsChanged();
			});
			ctx.waitTicks(20);
			long t = System.nanoTime();
			rest(ctx);
			System.out.printf("LODTEST border %s: %.1f s, %s%n", a, (System.nanoTime() - t) / 1e9, ctx.computeOnClient(mc -> SeedHorizon.lods().state()));
			ctx.takeScreenshot("lod-border-" + i++);
		}
	}

	/** From high above, like a planet; and how far a second of flying leads. */
	private static void globe(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp) {
		String[] at = System.getProperty("lodtest.only").contains("wait") ? new String[]{"3 0 1200 0 45 75", "10 0 2000 0 45 45"} : System.getProperty("lodtest.only").contains("haze") ? new String[]{"0 0 900 0 45 80", "0 0 1200 0 45 45", "1 0 900 0 45 80", "3 0 1300 0 45 45"} : new String[]{"1 0 900 0 45 80", "1 0 220 0 45 25", "3 0 1200 0 45 75", "6 0 3000 0 45 60"};
		if (System.getProperty("lodtest.only").contains("inside")) at = new String[]{"-1 0 140 0 45 -10", "-1 0 700 0 45 20", "-3 0 160 0 45 -5", "-10 0 200 0 45 0", "-10 0 200 0 45 -30"};
		for (String a : at) {
			String[] p = a.split(" ", 2);
			sp.getServer().runCommand("tp @a " + p[1]);
			ctx.runOnClient(mc -> {
				if (p[0].equals("0")) Config.INSTANCE.curvature = Config.Curvature.OFF;
				else Config.INSTANCE.bend(Integer.parseInt(p[0]) * 1000);
				mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
				SeedHorizon.settingsChanged();
			});
			ctx.waitTicks(10);
			long t = System.nanoTime();
			if (System.getProperty("lodtest.only").contains("wait")) for (int i = 0; i < 16; i++) {
				System.out.println("LODTEST curve during " + i + ": " + ctx.computeOnClient(mc -> SeedHorizon.lods().waiting()));
				if (p[1].contains(" 220 ") && i % 4 == 0) ctx.takeScreenshot("lod-globe-early" + i);
				if (i % 4 == 3) {
					var b = new StringBuilder();
					for (int l = 0; l < 24; l++) if (dev.seedhorizon.Cost.LEVEL_TIMES[l].sum() > 0) b.append(" ").append(l / 2).append(l % 2 == 0 ? "draft " : ": ").append(dev.seedhorizon.Cost.LEVEL_TIMES[l].sum()).append("x").append(dev.seedhorizon.Cost.LEVEL_NANOS[l].sum() / 1_000_000 / dev.seedhorizon.Cost.LEVEL_TIMES[l].sum()).append("ms");
					for (var c : dev.seedhorizon.Cost.values()) b.append(" ").append(c).append(" ").append(c.nanos.sum() / 1_000_000);
					System.out.println("LODTEST curve levels" + b);
				}
				ctx.waitTicks(15);
			}
			rest(ctx);
			double s = (System.nanoTime() - t) / 1e9;
			ctx.runOnClient(mc -> holes = frames = 0);
			long t0 = System.nanoTime();
			ctx.waitTicks(20);
			double fps = ctx.computeOnClient(mc -> frames) / ((System.nanoTime() - t0) / 1e9);
			System.out.printf("LODTEST curve globe %s: complete in %.1f s, %.0f fps, %d MB, holes %d, %s%n", a, s, fps, dev.seedhorizon.LodManager.memory >> 20, ctx.computeOnClient(mc -> holes), ctx.computeOnClient(mc -> SeedHorizon.status()));
			if (System.getProperty("lodtest.only").contains("wait")) for (int i = 0; i < 2; i++) {
				if (p[1].contains(" 220 ")) ctx.takeScreenshot("lod-globe-wait" + i);
				System.out.println("LODTEST curve wait " + i + ": " + ctx.computeOnClient(mc -> SeedHorizon.lods().waiting()));
				ctx.waitTicks(20);
			}
			if (!System.getProperty("lodtest.only").contains("wait")) ctx.takeScreenshot("lod-globe" + p[0] + "-" + p[1].replace(' ', '_'));
		}
		sp.getServer().runCommand("tp @a 0 300 0 0 0");
		if (!System.getProperty("lodtest.only").contains("look") && !System.getProperty("lodtest.only").contains("inside")) for (String c : new String[]{"flyspeed reset", "flyspeed 10", "flyspeed 40", "flyspeed"}) {
			ctx.runOnClient(mc -> mc.player.connection.sendCommand(c));
			ctx.waitTicks(5);
			double z = ctx.computeOnClient(mc -> mc.player.getZ());
			ctx.getInput().holdKeyFor(o -> o.keyUp, 20);
			System.out.printf("LODTEST curve /%s: factor %.1f, %.0f blocks in a second%n", c, ctx.computeOnClient(mc -> mc.player.getAbilities().getFlyingSpeed()) / .05, ctx.computeOnClient(mc -> mc.player.getZ()) - z);
			ctx.waitTicks(20);
		}
	}

	/** Chunks near the camera whose surface is built, and how many of those the game leaves out of its graph. */
	private static String left() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		var area = mc.levelRenderer.viewArea();
		var graph = mc.levelRenderer.sectionOcclusionGraph();
		int cx = mc.player.chunkPosition().x(), cz = mc.player.chunkPosition().z(), built = 0, out = 0;
		var where = new StringBuilder();
		for (int z = -9; z <= 9; z++) for (int x = -9; x <= 9; x++) {
			if (x * x + z * z > 81) continue;
			int bx = (cx + x) * 16 + 8, bz = (cz + z) * 16 + 8, y = mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, bx, bz) - 1;
			var r = area.getRenderSectionAt(new net.minecraft.core.BlockPos(bx, y, bz));
			if (r == null || r.getSectionMesh() == net.minecraft.client.renderer.chunk.CompiledSectionMesh.UNCOMPILED) continue;
			built++;
			if (graph.getNode(r) == null) {
				out++;
				if (out < 12) where.append(" ").append(x).append(",").append(y).append(",").append(z);
			}
		}
		return "built " + built + " left out by the game " + out + where;
	}

	/** Holes in the real chunks near the ground: ours or the game's? */
	private static void holes(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp) {
		for (int round = 0; round < 4; round++) {
			boolean on = round != 1 && round != 4, smart = round != 2;
			ctx.runOnClient(mc -> {
				Config.INSTANCE.enabled = on;
				Config.INSTANCE.bend(1000);
				SeedHorizon.settingsChanged();
				mc.smartCull = smart;
			});
			sp.getServer().runCommand("tp @a 0 900 0 45 80");
			ctx.waitTicks(round == 0 ? 100 : 40);
			sp.getServer().runCommand("tp @a 0 " + new int[]{220, 220, 130, 160}[round] + " 0 45 80");
			ctx.waitTicks(60);
			System.out.println("LODTEST curve holes lods " + on + " smart " + smart + ": " + ctx.computeOnClient(mc -> left()));
			ctx.takeScreenshot("lod-hole-" + round);
		}
	}

	private static void rest(ClientGameTestContext ctx) {
		for (int i = 0; i < 300 && ctx.computeOnClient(mc -> SeedHorizon.lods().unfinished > 0); i++) ctx.waitTick();
	}
}
