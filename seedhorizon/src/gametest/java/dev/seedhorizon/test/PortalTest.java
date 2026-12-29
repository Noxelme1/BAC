package dev.seedhorizon.test;

import dev.seedhorizon.PortalRenderer;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Looks through a nether portal, walks through it and back. */
final class PortalTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			String pack = System.getProperty("lodtest.packs", "").split(";")[0];
			if (!pack.isEmpty()) {
				ctx.runOnClient(mc -> Shaders.use(pack));
				ctx.waitTicks(40);
				System.out.println("LODTEST pack " + ctx.computeOnClient(mc -> Shaders.state()));
			}
			server.runCommand("gamemode creative @a");
			server.runCommand("time set noon");
			ctx.runOnClient(mc -> mc.options.renderDistance().set(8));
			// A platform in the sky with a portal facing north and south.
			server.runCommand("tp @a 600.5 150 606.5 180 5");
			ctx.waitTicks(40);
			server.runCommand("fill 594 149 594 607 149 612 smooth_stone");
			// The far one is 2 wide and 3 high, this one -Plodtest.part=width,height.
			var size = System.getProperty("lodtest.part", "").split(",");
			int wide = size.length == 2 ? Integer.parseInt(size[0]) : 4, high = size.length == 2 ? Integer.parseInt(size[1]) : 4;
			server.runCommand("fill 598 149 600 %d %d 600 obsidian".formatted(599 + wide, 150 + high));
			server.runCommand("fill 599 150 600 %d %d 600 nether_portal[axis=x]".formatted(598 + wide, 149 + high));
			server.runCommand("tp @a 600.5 150 606.5 180 5");
			look(ctx, "there");
			System.out.println("LODTEST portal state " + ctx.computeOnClient(mc -> PortalRenderer.window() + " " + net.minecraft.world.level.block.Blocks.NETHER_PORTAL.defaultBlockState().getRenderShape() + " " + dev.seedhorizon.Portals.replaced()));
			if (Boolean.getBoolean("lodtest.dump")) {
				server.runCommand("setblock 601 155 600 stone");
				ctx.waitTicks(20);
				ctx.takeScreenshot("lod-portal-there-again");
				for (int i = 0; i < 6; i++) {
					ctx.waitTicks(3);
					System.out.println("LODTEST portal again " + ctx.computeOnClient(mc -> PortalRenderer.shown + " " + PortalRenderer.window() + " " + dev.seedhorizon.Portals.debug()));
				}
				ctx.runOnClient(mc -> mc.levelExtractor.allChanged());
				ctx.waitTicks(40);
				ctx.takeScreenshot("lod-portal-there-changed");
				ctx.runOnClient(mc -> dev.seedhorizon.Config.INSTANCE.portals = false);
				ctx.waitTicks(20);
				ctx.takeScreenshot("lod-portal-there-off");
				ctx.runOnClient(mc -> dev.seedhorizon.Config.INSTANCE.portals = true);
				ctx.waitTicks(20);
			}
			var exit = ctx.computeOnClient(mc -> PortalRenderer.exit());
			ctx.runOnClient(mc -> mc.player.setYRot(150));
			ctx.waitTicks(3);
			ctx.takeScreenshot("lod-portal-there-slanted");
			// Close, along both edges.
			for (int yaw : new int[]{135, 225}) {
				server.runCommand("tp @a 600.5 150 602.2 %d 25".formatted(yaw));
				ctx.waitTicks(10);
				ctx.takeScreenshot("lod-portal-there-close" + yaw);
			}
			server.runCommand("tp @a 600.5 150 606.5 180 5");
			// The same from the other side.
			server.runCommand("tp @a 600.5 150 595.5 0 5");
			ctx.waitTicks(20);
			ctx.takeScreenshot("lod-portal-there-behind");
			server.runCommand("tp @a 600.5 150 606.5 180 5");
			ctx.waitTicks(20);
			walk(ctx, "there");
			// Make room on the other side and look back from there.
			int ex = (int) Math.floor(exit.x), ey = (int) exit.y, ez = (int) Math.floor(exit.z);
			boolean x = ctx.computeOnClient(mc -> Math.abs(Math.sin(Math.toRadians(mc.player.getYRot()))) < .5);
			for (String c : new String[]{"fill %d %d %d %d %d %d smooth_stone|-1|-1", "fill %d %d %d %d %d %d air|0|3"}) {
				String[] q = c.split("[|]");
				int y0 = ey + Integer.parseInt(q[1]), y1 = ey + Integer.parseInt(q[2]);
				server.runCommand("execute in minecraft:the_nether run " + (x ? q[0].formatted(ex - 2, y0, ez - 9, ex + 2, y1, ez - 1) : q[0].formatted(ex - 9, y0, ez - 2, ex - 1, y1, ez + 2)));
			}
			server.runCommand("execute in minecraft:the_nether run " + (x ? "tp @a %s %d %d 0 5".formatted(exit.x, ey, ez - 5) : "tp @a %d %d %s -90 5".formatted(ex - 5, ey, exit.z)));
			ctx.waitTicks(10);
			look(ctx, "back");
			walk(ctx, "back");
			ctx.waitTicks(60);
			ctx.takeScreenshot("lod-portal-end");
		}
	}

	/** Coming closer to a portal on the ground, whose other side does not exist yet, stepping through and back: does anything hang? */
	static void smooth(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		Hitch.init();
		ctx.runOnClient(mc -> Mine.use(mc));
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.START_SERVER_TICK.register(s -> ticks.add(state(s, "start")));
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> ticks.add(state(s, "end")));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			pack(ctx);
			server.runCommand("gamemode creative @a");
			server.runCommand("time set noon");
			ctx.runOnClient(mc -> mc.options.renderDistance().set(12));
			server.runCommand("tp @a 600.5 150 670.5 180 5");
			ctx.waitTicks(160);
			server.runCommand("fill 594 149 594 607 149 672 smooth_stone");
			server.runCommand("fill 598 149 600 603 154 600 obsidian");
			server.runCommand("tp @a 600.5 150 670.5 180 5");
			ctx.waitTicks(30);
			Hitch.report("0-before");
			server.runCommand("fill 599 150 600 602 153 600 nether_portal[axis=x]");
			ctx.waitTicks(60);
			Hitch.report("1-seen-from-far");
			ctx.getInput().holdKey(o -> o.keyUp);
			ctx.getInput().holdKey(o -> o.keySprint);
			for (int i = 0; i < 200 && ctx.computeOnClient(mc -> mc.player.getZ()) > 606; i++) ctx.waitTick();
			ctx.getInput().releaseKey(o -> o.keyUp);
			int n = 0;
			for (; n < 300 && !ctx.computeOnClient(mc -> PortalRenderer.shown); n++) ctx.waitTick();
			if (n == 300) throw new AssertionError("nothing to see at " + ctx.computeOnClient(mc -> mc.player.position()));
			System.out.println("LODTEST hitch seen after " + n + " ticks at " + ctx.computeOnClient(mc -> mc.player.position()));
			Hitch.report("2-coming-closer");
			ctx.waitTicks(60);
			Hitch.report("3-looking");
			fps(ctx, "there");
			if ("there".equals(System.getProperty("lodtest.part"))) return;
			var exit = ctx.computeOnClient(mc -> PortalRenderer.exit());
			through(ctx, "4-through");
			ctx.waitTicks(100);
			Hitch.report("5-nether");
			int ex = (int) Math.floor(exit.x), ey = (int) exit.y, ez = (int) Math.floor(exit.z);
			for (String c : new String[]{"fill %d %d %d %d %d %d smooth_stone|-1|-1", "fill %d %d %d %d %d %d air|0|3"}) {
				String[] q = c.split("[|]");
				server.runCommand("execute in minecraft:the_nether run " + q[0].formatted(ex - 2, ey + Integer.parseInt(q[1]), ez - 9, ex + 2, ey + Integer.parseInt(q[2]), ez - 1));
			}
			server.runCommand("execute in minecraft:the_nether run tp @a %s %d %d 0 5".formatted(exit.x, ey, ez - 6));
			for (int i = 0; i < 200 && !ctx.computeOnClient(mc -> PortalRenderer.shown); i++) ctx.waitTick();
			Hitch.report("6-looking-back");
			fps(ctx, "back");
			Hitch.report("6-measured");
			through(ctx, "7-back");
			ctx.waitTicks(100);
			Hitch.report("8-home");
		}
	}

	static void pack(ClientGameTestContext ctx) {
		if (Boolean.getBoolean("lodtest.big")) ctx.getInput().resizeWindow(2560, 1440);
		String pack = System.getProperty("lodtest.packs", "").split(";")[0];
		if (pack.isEmpty()) return;
		ctx.runOnClient(mc -> Shaders.use(pack));
		ctx.waitTicks(40);
		System.out.println("LODTEST pack " + ctx.computeOnClient(mc -> Shaders.state()));
	}

	/** What the view costs. */
	private static void fps(ClientGameTestContext ctx, String name) {
		ctx.takeScreenshot("lod-portal-fps-" + name);
		var out = new StringBuilder();
		for (boolean on : new boolean[]{true, false, true, false}) {
			ctx.runOnClient(mc -> dev.seedhorizon.Config.INSTANCE.portals = on);
			ctx.waitTicks(50);
			out.append(on ? " with " : " without ").append((String) ctx.computeOnClient(mc -> mc.getFps() + " fps at " + mc.gameRenderer.mainRenderTarget().width + ", shown " + PortalRenderer.shown + ","));
		}
		ctx.runOnClient(mc -> dev.seedhorizon.Config.INSTANCE.portals = true);
		ctx.waitTicks(20);
		System.out.println("LODTEST hitch view " + name + ":" + out);
	}

	/** Like on a server: an ordinary portal without the seed, a view back with it. */
	static void remote(ClientGameTestContext ctx) {
		SeedHorizon.pretendRemote = true;
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			String pack = System.getProperty("lodtest.packs", "").split(";")[0];
			if (!pack.isEmpty()) {
				ctx.runOnClient(mc -> Shaders.use(pack));
				ctx.waitTicks(40);
			}
			server.runCommand("gamemode creative @a");
			server.runCommand("time set noon");
			ctx.runOnClient(mc -> mc.options.renderDistance().set(8));
			server.runCommand("tp @a 600.5 150 606.5 180 5");
			ctx.waitTicks(80);
			server.runCommand("fill 594 149 594 607 149 612 smooth_stone");
			server.runCommand("fill 598 149 600 603 154 600 obsidian");
			server.runCommand("fill 599 150 600 602 153 600 nether_portal[axis=x]");
			server.runCommand("tp @a 600.5 150 606.5 180 5");
			for (String name : new String[]{"without", "with"}) {
				boolean seed = name.equals("with");
				if (seed) {
					ctx.runOnClient(mc -> mc.player.connection.sendCommand("seedhorizon seed 1234"));
					for (int i = 0; i < 200 && ctx.computeOnClient(mc -> dev.seedhorizon.ServerSeed.seed() == null); i++) ctx.waitTick();
					System.out.println("LODTEST portal server: seed known " + ctx.computeOnClient(mc -> dev.seedhorizon.ServerSeed.seed() != null));
				}
				for (String way : new String[]{"there", "back"}) {
					var from = ctx.computeOnClient(mc -> mc.level.dimension());
					// Into the portal, wait for the server, then a few steps back.
					if (way.equals("there")) server.runCommand("tp @a 600.5 150 600.5 180 5");
					else server.runCommand("execute as @a at @s run tp @s " + spot);
					int n = 0;
					for (; n < 200 && ctx.computeOnClient(mc -> mc.level.dimension()) == from; n++) ctx.waitTick();
					ctx.waitTicks(40);
					if (way.equals("there")) spot = ctx.computeOnClient(mc -> String.format(java.util.Locale.ROOT, "%.2f %.2f %.2f", mc.player.getX(), mc.player.getY(), mc.player.getZ()));
					server.runCommand("gamemode spectator @a");
					boolean x = way.equals("back") || ctx.computeOnClient(mc -> mc.level.getBlockState(mc.player.blockPosition()).toString().contains("axis=x"));
					server.runCommand("execute as @a at @s run tp @s " + (x ? "~ ~ ~3.5 180 5" : "~3.5 ~ ~ 90 5"));
					ctx.waitTicks(60);
					boolean shown = ctx.computeOnClient(mc -> PortalRenderer.shown);
					System.out.println("LODTEST portal server " + name + " seed, " + way + ": crossed after " + n + " ticks, view " + shown + " at " + ctx.computeOnClient(mc -> mc.player.position() + " " + mc.level.dimension().identifier()));
					ctx.takeScreenshot("lod-portal-server-" + name + "-" + way);
					System.out.println("LODTEST portal " + ctx.computeOnClient(mc -> dev.seedhorizon.Portals.debug() + " " + PortalRenderer.window()));
					if (shown != seed) throw new AssertionError("view " + shown + " " + name + " seed");
					server.runCommand("gamemode creative @a");
				}
			}
		}
	}

	private static String spot;

	private static final java.util.List<double[]> WAY = new java.util.ArrayList<>();
	private static double side;
	private static final java.util.List<String> ticks = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

	private static String state(net.minecraft.server.MinecraftServer s, String when) {
		var p = s.getPlayerList().getPlayers().isEmpty() ? null : s.getPlayerList().getPlayers().getFirst();
		if (p == null) return "";
		var exit = PortalRenderer.exit();
		var there = s.getLevel(net.minecraft.world.level.Level.NETHER).getChunkSource();
		return String.format(java.util.Locale.ROOT, "%.0f %s %s %.2f %.2f %.2f own chunk %b, 5/4 %b %s, exit %s, loaded %d", System.nanoTime() / 1e6, when, p.level().dimension().identifier().getPath(), p.getX(), p.getY(), p.getZ(),
			p.level().getChunkSource().getChunkNow(p.getBlockX() >> 4, p.getBlockZ() >> 4) != null, there.getChunkNow(5, 4) != null, there.getChunkDebugData(new net.minecraft.world.level.ChunkPos(5, 4)), exit, there.getLoadedChunksCount());
	}
	private static boolean listening;

	private static void through(ClientGameTestContext ctx, String name) {
		var from = ctx.computeOnClient(mc -> mc.level.dimension());
		ctx.runOnClient(mc -> {
			PortalRenderer.mark();
			side = PortalRenderer.side(mc.player.getEyePosition());
			WAY.clear();
			if (!listening) net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents.END_EXTRACTION.register(c -> {
				if (WAY.size() > 0 && WAY.getLast()[2] == 0 && mc.level.dimension() != from) Hitch.zero = System.nanoTime();
				if (WAY.size() < 9000) WAY.add(new double[]{System.nanoTime() / 1e6, PortalRenderer.way(mc.level.dimension(), c.levelState().cameraRenderState.pos, side), mc.level.dimension() == from ? 0 : 1});
			});
			listening = true;
		});
		ctx.getInput().holdKey(o -> o.keyUp);
		// The way back leads up a step.
		if (name.endsWith("back")) ctx.getInput().holdKey(o -> o.keyJump);
		int n = 0;
		for (; n < 160 && ctx.computeOnClient(mc -> mc.level.dimension()) == from; n++) ctx.waitTick();
		if (name.endsWith("back")) ctx.getInput().releaseKey(o -> o.keyJump);
		ctx.waitTicks(14);
		ctx.getInput().releaseKey(o -> o.keyUp);
		ctx.waitTicks(6);
		System.out.println("LODTEST hitch " + name + " after " + n + " ticks at " + ctx.computeOnClient(mc -> mc.player.position() + " yaw " + mc.player.getYRot() + " " + mc.level.dimension().identifier()));
		ctx.runOnClient(mc -> {
			double back = 0, jump = 0, still = 0, since = 0, most = -1e9;
			var around = new StringBuilder();
			for (int i = 1; i < WAY.size(); i++) {
				double[] a = WAY.get(i - 1), b = WAY.get(i);
				double d = b[1] - a[1];
				if (b[1] < -1.5 || b[1] > 2 || Double.isNaN(d)) continue;
				back = Math.min(back, d);
				jump = Math.max(jump, d);
				if (b[1] > most + .001) {
					still = Math.max(still, since == 0 ? 0 : b[0] - since);
					since = b[0];
					most = b[1];
				}
				if (a[2] != b[2]) for (int j = Math.max(0, i - 4); j < Math.min(WAY.size(), i + 14); j++) around.append(String.format(java.util.Locale.ROOT, " %.0f:%.2f", WAY.get(j)[0] - b[0], WAY.get(j)[1]));
			}
			System.out.printf("LODTEST hitch %s way: %.2f blocks back at most, %.2f blocks at once at most, %.0f ms without getting on; ms:blocks%s%n", name, -back, jump, still, around);
		});
		for (int i = 1; i < ticks.size(); i++) if (ticks.get(i).contains("the_nether") != ticks.get(i - 1).contains("the_nether")) for (int j = Math.max(0, i - 6); j < Math.min(ticks.size(), i + 8); j++) System.out.println("LODTEST tick " + ticks.get(j));
		ticks.clear();
		Hitch.report(name);
	}

	private static void look(ClientGameTestContext ctx, String name) {
		long t = System.nanoTime();
		int n = 0;
		for (; n < 600 && !ctx.computeOnClient(mc -> PortalRenderer.shown); n++) ctx.waitTick();
		System.out.printf("LODTEST portal %s: visible after %d ticks, %.1f s, %d parts drawn%n", name, n, (System.nanoTime() - t) / 1e9, ctx.computeOnClient(mc -> PortalRenderer.drawnSections));
		if (n == 600) {
			ctx.takeScreenshot("lod-portal-" + name + "-missing");
			throw new AssertionError("nothing to see in the portal");
		}
		ctx.waitTicks(40);
		ctx.takeScreenshot("lod-portal-" + name);
	}

	private static void walk(ClientGameTestContext ctx, String name) {
		var from = ctx.computeOnClient(mc -> mc.level.dimension());
		ctx.getInput().holdKey(o -> o.keyUp);
		int n = 0, screens = 0;
		long worst = 0, last;
		for (; n < 200 && ctx.computeOnClient(mc -> mc.level.dimension()) == from; n++) {
			ctx.waitTick();
			if (ctx.computeOnClient(mc -> mc.player.position().distanceTo(new net.minecraft.world.phys.Vec3(600.5, 150, 600.5)) < 1.6) && "there".equals(name) && n % 2 == 0) ctx.takeScreenshot("lod-portal-" + name + "-before");
		}
		System.out.println("LODTEST portal " + name + ": other dimension after " + n + " ticks");
		if (n == 200) throw new AssertionError("did not get through");
		ctx.takeScreenshot("lod-portal-" + name + "-after0");
		System.out.println("LODTEST portal first frames: " + ctx.computeOnClient(mc -> PortalRenderer.log + " now at " + mc.player.position()));
		var at = ctx.computeOnClient(mc -> mc.player.position());
		int moved = -1;
		System.out.println("LODTEST portal " + name + ": arrived " + ctx.computeOnClient(mc -> "%.2f from the middle of the portal, touching it ".formatted(PortalRenderer.past(mc.player.position()))
			+ net.minecraft.core.BlockPos.betweenClosedStream(mc.player.getBoundingBox()).anyMatch(p -> mc.level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL))
			+ ", stuck " + !mc.level.noCollision(mc.player)));
		last = System.nanoTime();
		for (int i = 0; i < 40; i++) {
			ctx.waitTick();
			long now = System.nanoTime();
			worst = Math.max(worst, now - last);
			last = now;
			if (ctx.computeOnClient(mc -> mc.gui.screen() != null)) screens++;
			if (moved < 0 && ctx.computeOnClient(mc -> mc.player.position()).distanceTo(at) > .1) moved = i;
			if (i == 4 || i == 12) ctx.takeScreenshot("lod-portal-" + name + "-after" + i);
			if (i == 4 || i == 12) last = System.nanoTime();
			if (i == 14) ctx.getInput().releaseKey(o -> o.keyUp);
		}
		System.out.printf("LODTEST portal %s: %d ticks with a screen, moving again after %d ticks, longest tick %.0f ms%n", name, screens, moved, worst / 1e6);
		ctx.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 180));
		ctx.waitTicks(20);
	}
}
