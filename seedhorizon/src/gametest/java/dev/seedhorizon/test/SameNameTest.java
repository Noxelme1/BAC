package dev.seedhorizon.test;

import dev.seedhorizon.Explored;
import dev.seedhorizon.TileData;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.loader.api.FabricLoader;

/** A new world gets the folder name of a deleted one. Nothing of the old one may be seen in it, and a world must keep its own. */
final class SameNameTest {
	private static final int AT = 3000;

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		TestWorldSave first;
		try (var sp = world(ctx, "8675309")) {
			first = sp.getWorldSave();
			visit(ctx, sp, 8, AT);
		}
		String name = first.getSaveDirectory().normalize().getFileName().toString();
		System.out.println("LODTEST samename first world " + name + ", explored " + known(name));
		try (var sp = first.open()) {
			visit(ctx, sp, 2, AT - 230);
			ctx.takeScreenshot("lod-samename-first");
		}
		boolean kept = known(name);
		ctx.runOnClient(mc -> {
			try (var access = mc.getLevelSource().createAccess(name)) {
				access.deleteLevel();
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		});
		String second;
		try (var sp = world(ctx, "1234")) {
			second = sp.getWorldSave().getSaveDirectory().normalize().getFileName().toString();
			visit(ctx, sp, 2, AT - 230);
			ctx.takeScreenshot("lod-samename-second");
		}
		boolean stale = known(second);
		System.out.println("LODTEST samename second world " + second + ", own kept " + kept + ", old one still seen " + stale);
		if (!name.equals(second)) throw new AssertionError("The names differ, so this checks nothing");
		if (!kept) throw new AssertionError("A world lost what was explored in it");
		if (stale) throw new AssertionError("The new world shows chunks of the deleted one");
		System.out.println("LODTEST checks passed");
	}

	private static TestSingleplayerContext world(ClientGameTestContext ctx, String seed) {
		return ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(seed)).create();
	}

	private static void visit(ClientGameTestContext ctx, TestSingleplayerContext sp, int distance, int x) {
		ctx.runOnClient(mc -> mc.options.renderDistance().set(distance));
		sp.getServer().runCommand("gamemode spectator @a");
		sp.getServer().runCommand("time set noon");
		sp.getServer().runCommand("tp @a " + x + " 190 " + AT + " -90 30");
		ctx.waitTicks(200);
	}

	/** Whether the chunk that only the first visit came to is saved. */
	private static boolean known(String name) {
		Path dir = FabricLoader.getInstance().getGameDir().resolve("seedhorizon").resolve(name.replaceAll("[^A-Za-z0-9._ -]", "_")).resolve("minecraft_overworld");
		return new Explored(dir).apply(new TileData(), AT + 64 & ~63, AT & ~63, 1);
	}
}
