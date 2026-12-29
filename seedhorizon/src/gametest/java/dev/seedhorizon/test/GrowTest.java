package dev.seedhorizon.test;

import dev.seedhorizon.SeedTerrain;
import dev.seedhorizon.Voxels;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** How long the quick trees of far tiles take, and how many of their blocks are the same as those of the exact ones. */
final class GrowTest {
	static void run(ClientGameTestContext ctx) {
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			sp.getServer().runOnServer(s -> {
				var t = new SeedTerrain(s.overworld());
				// Once to get warm.
				for (int i = 0; i < 40; i++) t.trees(900_000 + i * 700, 0, 256, false);
				long quick = 0, exact = 0, same = 0, a = 0, b = 0, tiles = 0;
				int[] ground = new int[1];
				for (int i = 0; i < 120; i++) {
					int x = (int) (i * 0x9E3779B1L % 400) * 256, z = (int) (i * 0x85EBCA77L % 400) * 256;
					long c = System.nanoTime();
					t.tile(x, z, 4, false, true, false);
					tiles += System.nanoTime() - c;
					c = System.nanoTime();
					Voxels q = t.trees(x, z, 256, false);
					quick += System.nanoTime() - c;
					c = System.nanoTime();
					Voxels e = t.trees(x, z, 256, true);
					exact += System.nanoTime() - c;
					var in = new java.util.HashSet<Long>();
					for (int k = 0; k < e.size(); k++) in.add((long) e.pos.getInt(k));
					for (int k = 0; k < q.size(); k++) if (in.contains((long) q.pos.getInt(k))) same++;
					a += e.size();
					b += q.size();
				}
				System.out.printf("LODTEST grow: 256x256 blocks, ground %.1f ms, quick trees %.1f ms, exact trees with ground %.1f ms; %,d exact blocks, %,d quick ones, %.2f %% of the quick ones are right, %.2f %% of the exact ones are there%n", tiles / 120e6, quick / 120e6, exact / 120e6, a, b, 100. * same / b, 100. * same / a);
			});
		}
	}
}
