package dev.seedhorizon.probe;

import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.ServerSeed;
import dev.seedhorizon.crack.SeedCracker;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.GameType;

/** Plays like on a server that does not tell its seed: travels from structure to structure until the seed is found. */
final class Journey {
	private static final List<String> KINDS = List.of("shipwreck", "desert_pyramid", "swamp_hut", "jungle_pyramid", "igloo", "monument", "pillager_outpost", "trial_chambers");
	static boolean running;
	private static volatile boolean busy;
	private static int stop = -1, wait = 200, after;
	private static long start;
	private static volatile BlockPos at = new BlockPos(0, 100, 0);
	private static volatile String going = "";

	/** probe.look: what a structure nobody has been to looks like from afar, once the seed is known. */
	private static void look(Minecraft mc) {
		if (mc.level == null || mc.player == null) return;
		if (++after == 60) {
			var server = mc.getSingleplayerServer();
			var id = mc.player.getUUID();
			server.execute(() -> {
				var l = server.overworld();
				var holder = l.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(ResourceKey.create(Registries.STRUCTURE, Identifier.withDefaultNamespace(System.getProperty("probe.look"))));
				var hit = l.getChunkSource().getGenerator().findNearestMapStructure(l, HolderSet.direct(holder), new BlockPos(9000, 100, 9000), 90, false);
				var s = server.getPlayerList().getPlayer(id);
				s.setGameMode(GameType.SPECTATOR);
				at = hit.getFirst();
				s.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.NIGHT_VISION, 9999, 0, false, false));
				s.teleportTo(l, at.getX() + 8, 120, at.getZ() - 72, java.util.Set.of(), 0, 38, false);
			});
		}
		if (after == 500) {
			System.out.println("PROBE looks at " + at.getX() + " " + at.getZ() + ", seed known " + (ServerSeed.seed() != null) + "; " + SeedHorizon.status());
			Screenshot.grab(mc.gameDirectory, "probe-0.png", mc.getMainRenderTarget(), 1, c -> {});
		}
		if (after == 530) mc.stop();
	}

	static void tick(Minecraft mc, long truth) {
		if (System.getProperty("probe.look") != null) {
			running = true;
			look(mc);
			return;
		}
		if (!running) {
			running = true;
			start = System.nanoTime();
			if (ServerSeed.seed() != null) throw new AssertionError("knows the seed already");
		}
		if (mc.level == null) return;
		if (ServerSeed.seed() != null) {
			if (after++ == 0) System.out.printf("PROBE seed found after %.0f s, right %s; %s%n", (System.nanoTime() - start) / 1e9, ServerSeed.seed() == truth, SeedCracker.state());
			if (after == 300) {
				System.out.println("PROBE " + SeedCracker.state() + "; " + SeedHorizon.status());
				Screenshot.grab(mc.gameDirectory, "probe-0.png", mc.getMainRenderTarget(), 1, c -> {});
			}
			if (after == 330) mc.stop();
			return;
		}
		if (busy || --wait > 0) return;
		System.out.printf("PROBE %.0f s, %s at %d %d: %s; %s%n", (System.nanoTime() - start) / 1e9, going, at.getX(), at.getZ(), SeedCracker.state(), ServerSeed.progress());
		if (++stop >= 40) {
			System.out.println("PROBE no seed");
			mc.stop();
			return;
		}
		busy = true;
		wait = 100;
		var server = mc.getSingleplayerServer();
		var id = mc.player.getUUID();
		String kind = KINDS.get(stop % KINDS.size());
		var from = at.offset(stop % 2 == 0 ? 1500 : 0, 0, stop % 2 == 0 ? 0 : 1500);
		server.execute(() -> {
			var l = server.overworld();
			var holder = l.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(ResourceKey.create(Registries.STRUCTURE, Identifier.withDefaultNamespace(kind)));
			var hit = l.getChunkSource().getGenerator().findNearestMapStructure(l, HolderSet.direct(holder), from, 60, false);
			if (hit != null) {
				at = hit.getFirst();
				going = kind;
				var s = server.getPlayerList().getPlayer(id);
				s.setGameMode(GameType.SPECTATOR);
				s.teleportTo(l, at.getX(), kind.equals("trial_chambers") ? -20 : 110, at.getZ(), java.util.Set.of(), 0, 30, false);
			}
			busy = false;
		});
	}
}
