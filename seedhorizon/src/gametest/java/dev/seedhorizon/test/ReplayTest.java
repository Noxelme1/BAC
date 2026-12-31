package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** With Flashback installed: records a flight, watches it and looks whether the same distant land is there. */
final class ReplayTest {
	private static Class<?> flashback() {
		try {
			return Class.forName("com.moulberry.flashback.Flashback");
		} catch (ClassNotFoundException e) {
			throw new AssertionError(e);
		}
	}

	private static Object call(String name, Object... args) {
		try {
			for (var m : flashback().getMethods()) if (m.getName().equals(name) && m.getParameterCount() == args.length) return m.invoke(null, args);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
		throw new AssertionError(name);
	}

	private static void settle(ClientGameTestContext ctx) {
		ctx.waitTicks(60);
		for (int k = 0; k < 900 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().busy()); k++) ctx.waitTick();
		ctx.waitTicks(20);
	}

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.framerateLimit().set(30);
			mc.options.renderDistance().set(6);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			Config.INSTANCE.curvature = Config.Curvature.OFF;
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			for (String c : new String[]{"gamemode spectator @a", "time set noon", "gamerule advance_time false", "tp @a 617 150 1100 180 10"}) server.runCommand(c);
			settle(ctx);
			ctx.runOnClient(mc -> {
				try {
					Object c = call("getConfig"), controls = c.getClass().getField("recordingControls").get(c);
					controls.getClass().getField("quicksave").setBoolean(controls, true);
				} catch (ReflectiveOperationException e) {
					throw new AssertionError(e);
				}
			});
			ctx.runOnClient(mc -> call("startRecordingReplay"));
			ctx.waitTicks(100);
			ctx.takeScreenshot("lod-replay-a-real");
			System.out.println("LODTEST replay recorded with " + ctx.computeOnClient(mc -> SeedHorizon.status()));
			ctx.runOnClient(mc -> call("finishRecordingReplay"));
			ctx.waitTicks(60);
		}
		Path file;
		try (var all = Files.list((Path) call("getReplayFolder"))) {
			file = all.filter(p -> p.toString().endsWith(".zip")).max(Comparator.comparingLong(p -> p.toFile().lastModified())).orElseThrow();
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
		ctx.runOnClient(mc -> call("openReplayWorld", file));
		for (int k = 0; k < 1200 && ctx.computeOnClient(mc -> mc.level == null || mc.player == null || mc.gui.screen() != null); k++) ctx.waitTick();
		ctx.waitTicks(40);
		ctx.runOnClient(mc -> {
			try {
				Object r = call("getReplayServer");
				System.out.println("LODTEST replay server " + mc.getSingleplayerServer() + " " + (mc.getSingleplayerServer() == null ? "" : mc.getSingleplayerServer().getClass()) + ", " + r + ", " + call("isInReplay"));
				if (r == null) return;
				System.out.println("LODTEST replay at tick " + r.getClass().getMethod("getReplayTick").invoke(r) + " of " + r.getClass().getMethod("getTotalReplayTicks").invoke(r) + ", paused " + r.getClass().getField("replayPaused").get(r));
				r.getClass().getMethod("goToReplayTick", int.class).invoke(r, 60);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
		ctx.waitTicks(100);
		ctx.runOnClient(mc -> mc.player.snapTo(617, 150, 1100, 180, 10));
		for (int k = 0; k < 8; k++) {
			ctx.waitTicks(50);
			System.out.println("LODTEST replay " + ctx.computeOnClient(mc -> mc.level.dimension().identifier() + " " + mc.level.dimensionTypeRegistration().getRegisteredName() + ", chunks " + mc.level.getChunkSource().getLoadedChunksCount() + ", ground here " + mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, 617, 1100) + ", " + dev.seedhorizon.ServerSeed.progress() + ", player " + mc.player.position() + ", screen " + mc.gui.screen() + ", paused " + mc.isPaused() + ", seed known " + (dev.seedhorizon.ServerSeed.seed() != null) + ", " + SeedHorizon.status()));
		}
		settle(ctx);
		ctx.takeScreenshot("lod-replay-b-watched");
		System.out.println("LODTEST replay watched with " + ctx.computeOnClient(mc -> SeedHorizon.status() + ", at " + mc.gameRenderer.mainCamera().position()));
	}
}
