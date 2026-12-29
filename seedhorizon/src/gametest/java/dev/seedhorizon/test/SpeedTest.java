package dev.seedhorizon.test;

import dev.seedhorizon.Cost;
import dev.seedhorizon.PortalRenderer;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** How long somebody waits: opening worlds, after a teleport, and at portals. */
final class SpeedTest {
	private static long start, before;
	private static double shownAt, then;

	private static void say(String what, Object... a) { System.out.println("LODTEST speed " + String.format(java.util.Locale.ROOT, what, a)); }
	private static double since() { return (System.nanoTime() - start) / 1e9; }

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Mine.use(mc);
			dev.seedhorizon.Config.INSTANCE.pixels = 3.2f;
		});
		String part = System.getProperty("lodtest.part", "land,portal");
		net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
		// Nobody opens a world in the very moment the main menu appears.
		start = System.nanoTime();
		while (since() < Double.parseDouble(System.getProperty("lodtest.wait", "12"))) ctx.waitTick();
		start = System.nanoTime();
		Cost.reset();
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			save = sp.getWorldSave();
			var server = sp.getServer();
			if (part.contains("land")) {
				land(ctx, "new world", since());
				server.runCommand("gamemode spectator @a");
				for (int i = 1; i <= 2; i++) {
					server.runCommand("tp @a " + i * 200_000 + " 160 50000 -90 10");
					start = System.nanoTime();
					Cost.reset();
					ctx.waitTicks(2);
					land(ctx, "teleport " + i, 0);
				}
				server.runCommand("tp @a 0 160 0 -90 10");
				ctx.waitTicks(40);
			}
			if (part.contains("portal")) portal(ctx, server);
		}
		if (!part.contains("land")) return;
		ctx.waitTicks(20);
		start = System.nanoTime();
		Cost.reset();
		try (var sp = save.open()) {
			land(ctx, "opened again", since());
		}
	}

	/** Until nothing is missing, until all of it is as fine as wanted, and until every near block is there. */
	private static void land(ClientGameTestContext ctx, String name, double entered) {
		say("%s: at the start %s", name, ctx.computeOnClient(mc -> mc.player.position() + " " + (SeedHorizon.lods() == null ? "nothing" : SeedHorizon.lods().waiting() + ", " + SeedHorizon.lods().tileCount() + " tiles")));
		double[] at = {-1, -1, -1};
		shownAt = then = 0;
		before = 0;
		while (since() < 60 && at[2] < 0) {
			ctx.waitTick();
			int[] s = ctx.computeOnClient(mc -> {
				var l = SeedHorizon.lods();
				return l == null || l.visible.isEmpty() ? new int[]{1, 1, 1} : new int[]{l.missing, l.missing + l.unfinished, l.missing + l.unfinished + l.extra + (l.reach < l.fullReach() ? 1 : 0)};
			});
			for (int i = 0; i < 3; i++) if (s[i] == 0 && at[i] < 0) at[i] = since();
			if (Boolean.getBoolean("lodtest.dump") && since() > shownAt + (since() < 2.5 ? .05 : .5)) {
				shownAt = since();
				long cpu = 0;
				var mx = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
				var threads = java.lang.management.ManagementFactory.getThreadMXBean();
				for (var t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("SeedHorizon worker")) cpu += Math.max(0, threads.getThreadCpuTime(t.threadId()));
				say("  %.1f s: workers %.1f cores, game %.0f%%, computer %.0f%%, %s %s", since(), (cpu - before) / 1e9 / Math.max(.01, since() - then), mx.getProcessCpuLoad() * 100, mx.getCpuLoad() * 100,
					ctx.computeOnClient(mc -> SeedHorizon.lods() == null ? "" : SeedHorizon.lods().waiting()), ctx.computeOnClient(mc -> mc.getFps() + " fps"));
				before = cpu;
				then = since();
			}
		}
		var out = new StringBuilder();
		for (var c : Cost.values()) if (c.times.sum() > 0) out.append(String.format(java.util.Locale.ROOT, ", %s %d x %.1f ms", c.name().toLowerCase(), c.times.sum(), c.nanos.sum() / 1e6 / c.times.sum()));
		say("%s: in the world after %.1f s, land %.1f s, trees %.1f s, every near block %.1f s%s", name, entered, at[0], at[1], at[2], out);
		say("%s: workers computed for %.1f s", name, workers() / 1e9);
	}

	private static void portal(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server) {
		server.runCommand("gamemode creative @a");
		server.runCommand("tp @a 600.5 150 606.5 180 5");
		ctx.waitTicks(80);
		server.runCommand("fill 594 149 594 607 149 612 smooth_stone");
		server.runCommand("fill 598 149 600 603 154 600 obsidian");
		server.runCommand("tp @a 600.5 150 606.5 180 5");
		ctx.waitTicks(20);
		server.runCommand("fill 599 150 600 602 153 600 nether_portal[axis=x]");
		start = System.nanoTime();
		say("portal lit: visible after %.1f s", shown(ctx));
		// Still from the high places before: flying, one would glide past or over the portal.
		ctx.runOnClient(mc -> {
			mc.player.getAbilities().flying = false;
			mc.player.onUpdateAbilities();
		});
		ctx.waitTicks(5);
		for (int i = 0; i < 4; i++) {
			var from = ctx.computeOnClient(mc -> mc.level.dimension());
			ctx.getInput().holdKey(o -> o.keyUp);
			// The ground there may be lower than the portal.
			if (i > 0) ctx.getInput().holdKey(o -> o.keyJump);
			for (int n = 0; n < 100 && ctx.computeOnClient(mc -> mc.level.dimension()) == from; n++) {
				ctx.waitTick();
				if (Boolean.getBoolean("lodtest.dump")) say("%d %d %s %s %s server %s", i, n, ctx.computeOnClient(mc -> mc.level.dimension().identifier().getPath() + mc.player.position()), PortalRenderer.shown, ctx.computeOnClient(mc -> dev.seedhorizon.Portals.debug()),
					server.computeOnServer(sv -> { var p = sv.getPlayerList().getPlayers().getFirst(); return p.level().dimension().identifier().getPath() + p.position() + " cooldown " + p.getPortalCooldown() + " " + p.level().getBlockState(p.blockPosition()); }));
			}
			start = System.nanoTime();
			ctx.getInput().releaseKey(o -> o.keyJump);
			ctx.waitTicks(4);
			ctx.getInput().releaseKey(o -> o.keyUp);
			// Turns around at once.
			ctx.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 180));
			say("portal %d: looking back after %.1f s", i, shown(ctx));
			say("portal %d: %s", i, ctx.computeOnClient(mc -> mc.level.dimension().identifier().getPath() + mc.player.position() + " yaw " + mc.player.getYRot() + " " + PortalRenderer.shown + " " + dev.seedhorizon.Portals.debug()));
			ctx.waitTicks(10);
		}
	}

	/** What the threads that build land have computed so far, which other programs on the computer cannot change much. */
	private static long workers() {
		long cpu = 0;
		var threads = java.lang.management.ManagementFactory.getThreadMXBean();
		for (var t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("SeedHorizon worker")) cpu += Math.max(0, threads.getThreadCpuTime(t.threadId()));
		return cpu;
	}

	private static double shown(ClientGameTestContext ctx) {
		while (since() < 40 && !ctx.computeOnClient(mc -> PortalRenderer.shown)) ctx.waitTick();
		return since();
	}
}
