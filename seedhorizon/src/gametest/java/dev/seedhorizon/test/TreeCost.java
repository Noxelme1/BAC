package dev.seedhorizon.test;

import dev.seedhorizon.SeedTerrain;
import dev.seedhorizon.Voxels;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** What real trees cost on the quick ground, and how many of them are the same as on the exact one. */
final class TreeCost {
	private static java.util.BitSet leaves(Voxels v, int size) {
		var b = new java.util.BitSet(size * size);
		for (int i = 0; i < v.size(); i++) b.set(Voxels.z(v.pos.getInt(i)) * size + Voxels.x(v.pos.getInt(i)));
		return b;
	}

	/** How many columns with leaves there are in one biome on the exact ground and on the quick one, and how long both take. */
	private static void roots(net.minecraft.server.level.ServerLevel l, String biome) {
		var near = new SeedTerrain(l);
		for (int k = 0; k < 3; k++) {
			var hit = l.findClosestBiome3d(h -> h.unwrapKey().map(n -> n.identifier().getPath().equals(biome)).orElse(false), new net.minecraft.core.BlockPos(k * 7000 - 7000, 70, 9000 - k * 6000), 6400, 32, 64);
			if (hit == null) continue;
			int x = (hit.getFirst().getX() >> 6) * 64 - 192, z = (hit.getFirst().getZ() >> 6) * 64 - 192;
			var a = leaves(near.trees(x, z, 384, true), 384);
			var far = new SeedTerrain(l);
			long t0 = System.nanoTime();
			var b = leaves(far.trees(x, z, 384, false), 384);
			double ms = (System.nanoTime() - t0) / 1e6;
			var both = (java.util.BitSet) a.clone();
			both.and(b);
			System.out.printf("LODTEST roots %s %d at %d %d: exact %d, quick %d, in both %d, %.0f ms%n", biome, k, x, z, a.cardinality(), b.cardinality(), both.cardinality(), ms);
		}
	}

	static void run(ClientGameTestContext ctx) {
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			String biomes = System.getProperty("lodtest.spots", "");
			if (!biomes.isEmpty()) {
				sp.getServer().runOnServer(s -> { for (String b : biomes.split(";")) roots(s.overworld(), b); });
				return;
			}
			sp.getServer().runOnServer(s -> {
				var exact = new SeedTerrain(s.overworld());
				var near = new java.util.BitSet[6];
				for (int round = 0; round < 6; round++) near[round] = leaves(exact.trees(round * 40_000 + 20_000, -30_000, 512, true), 512);
				// The first rounds warm up; a chunk with all that grows on it, ground already known.
				for (int round = 0; round < 6; round++) {
					var t = new SeedTerrain(s.overworld());
					t.trees(round * 40_000 + 20_000, -30_000, 512, true);
					long t0 = System.nanoTime();
					for (int again = 0; again < 3; again++) {
						t.regrow();
						t.trees(round * 40_000 + 20_000, -30_000, 512, true);
					}
					System.out.printf("LODTEST grown %d: %.2f ms per chunk%n", round, (System.nanoTime() - t0) / 1e6 / 3 / 34 / 34);
				}
				if (Boolean.getBoolean("lodtest.growonly")) return;
				for (int way = 0; way < 2; way++) {
					var t = new SeedTerrain(s.overworld());
					for (int round = 0; round < 6; round++) {
						long t0 = System.nanoTime();
						var f = leaves(t.trees(round * 40_000 + 20_000, -30_000, 512, false), 512);
						long t1 = System.nanoTime();
						int all = Math.max(1, Math.max(f.cardinality(), near[round].cardinality()));
						f.and(near[round]);
						System.out.printf("LODTEST way %d: %.0f ms, same %.1f%%%n", way, (t1 - t0) / 1e6, 100.0 * f.cardinality() / all);
					}
				}
			});
		}
	}
}
