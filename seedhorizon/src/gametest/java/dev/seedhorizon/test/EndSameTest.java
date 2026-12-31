package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Fingerprints of real chunks of the End, made while distant land is made as well. The same number has to come out with the game's own islands (lodtest.plain). */
final class EndSameTest {
	static void run(ClientGameTestContext ctx) {
		boolean plain = Boolean.getBoolean("lodtest.plain");
		ctx.runOnClient(mc -> {
			mc.options.framerateLimit().set(30);
			mc.options.renderDistance().set(2);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.distance = Config.BORDER;
			Config.INSTANCE.enabled = !plain;
		});
		dev.seedhorizon.Noises.off = plain;
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("execute in minecraft:the_end run tp @a 0 1500000 0 0 90");
			for (int[] at : new int[][]{{0, 0}, {80, 40}, {5000, -3000}, {23160, 0}, {23200, 0}, {40000, 0}, {100000, 100000}, {1000000, 5}}) {
				ctx.waitTicks(20);
				String s = sp.getServer().computeOnServer(server -> {
					var level = server.getLevel(Level.END);
					long h = 0;
					int blocks = 0;
					for (int z = 0; z < 6; z++) for (int x = 0; x < 6; x++) {
						var c = level.getChunk(at[0] + x, at[1] + z, ChunkStatus.TERRAIN);
						for (var section : c.getSections()) for (int i = 0; i < 4096; i++) {
							var b = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);
							h = h * 31 + net.minecraft.world.level.block.Block.getId(b);
							if (!b.isAir()) blocks++;
							if ((i & 0x333) == 0) h = h * 31 + section.getBiomes().get((i & 15) >> 2, i >> 10, (i >> 4 & 15) >> 2).getRegisteredName().hashCode();
						}
					}
					return Long.toHexString(h) + ", " + blocks + " blocks";
				});
				System.out.println("LODTEST endsame " + at[0] + " " + at[1] + ": " + s);
			}
		}
	}
}
