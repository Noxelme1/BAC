package dev.seedhorizon.test;

import dev.seedhorizon.Looks;
import dev.seedhorizon.SeedTerrain;
import dev.seedhorizon.TileData;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** Whatever makes the terrain: the game's own chunks against ours, in every dimension. */
final class TerrainTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			var server = sp.getServer().computeOnServer(s -> s);
			// Next to the game, so that its window goes on.
			var t = new Thread(() -> {
				for (var dim : java.util.List.of(Level.OVERWORLD, Level.END, Level.NETHER)) try {
					compare(server.getLevel(dim));
				} catch (Exception e) {
					System.out.println("LODTEST terrain " + dim.identifier().getPath() + " failed: " + e);
					e.printStackTrace();
				}
			}, "comparison");
			t.start();
			while (t.isAlive()) ctx.waitTicks(10);
		}
	}

	private static String name(net.minecraft.world.level.block.Block b) { return BuiltInRegistries.BLOCK.getKey(b).getPath(); }

	private static void compare(ServerLevel l) {
		String dim = l.dimension().identifier().getPath();
		long a = System.nanoTime();
		var t = new SeedTerrain(l);
		double start = (System.nanoTime() - a) / 1e6;
		System.out.printf("LODTEST terrain %s: %s, set up in %.0f ms, %s%n", dim, l.getChunkSource().getGenerator().getBiomeSource().getClass().getSimpleName(), start, t.kind());
		int[] steps = l.dimensionType().hasCeiling() ? new int[0] : new int[]{1, 2, 4, 8, 16, 32, 64};
		var out = new StringBuilder();
		Map<String, Integer> wrong = new TreeMap<>(), far = new TreeMap<>();
		int spots = Integer.getInteger("lodtest.starts", 40);
		long game = 0;
		for (int step : steps) {
			int n = 0, land = 0, off = 0, top = 0, voids = 0, water = 0;
			double sum = 0, bias = 0;
			long time = 0;
			for (int k = 0; k < spots; k++) {
				// Spread out evenly without a pattern.
				int cx = (int) (k * 0x9E3779B1L % 2000), cz = (int) (k * 0x85EBCA77L % 2000);
				if (dim.equals("the_end")) cx += Integer.signum(cx + 1) * 70;
				a = System.nanoTime();
				var c = l.getChunk(cx, cz, ChunkStatus.TERRAIN);
				game += System.nanoTime() - a;
				int size = 64 * step, x0 = Math.floorDiv(cx * 16, size) * size, z0 = Math.floorDiv(cz * 16, size) * size;
				a = System.nanoTime();
				var d = t.tile(x0, z0, step, false);
				time += System.nanoTime() - a;
				int half = step < 4 ? step / 2 : step / 2 & ~3;
				for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
					int wx = x0 + x * step + half, wz = z0 + z * step + half;
					if (wx >> 4 != cx || wz >> 4 != cz) continue;
					int i = TileData.idx(x, z), y = c.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, wx & 15, wz & 15) + 1;
					// The roof of the Nether is no ground.
					if (l.dimensionType().hasCeiling()) {
						n++;
						// So look whether there is a floor where we show one.
						int g = d.ground[i];
						if (k == 0 && n == 1) System.out.println("LODTEST terrain nether shows " + g + " where the highest ground is " + y);
						if (g == TileData.NONE || c.getBlockState(new BlockPos(wx, g - 1, wz)).isAir() || !c.getBlockState(new BlockPos(wx, g + 1, wz)).isAir()) off++;
						continue;
					}
					boolean none = y <= l.getMinY(), ours = d.ground[i] == TileData.NONE;
					n++;
					if (none || ours) {
						if (none != ours) voids++;
						continue;
					}
					land++;
					double e = d.ground[i] - y;
					sum += Math.abs(e);
					bias += e;
					if (Math.abs(e) > 4) off++;
					boolean wet = !c.getFluidState(new BlockPos(wx, y, wz)).isEmpty();
					if (wet != (d.water[i] != TileData.NONE)) water++;
					String real = name(c.getBlockState(new BlockPos(wx, y - 1, wz)).getBlock()), shown = name(Looks.get(d.topLook[i]).state().getBlock());
					// Snow lies on top only later.
					if (real.equals(shown) || shown.equals("snow") || Math.abs(e) > 4) top++;
					else (step <= 4 ? wrong : far).merge(real + " as " + shown, 1, Integer::sum);
				}
			}
			out.append(String.format("LODTEST terrain %s step %d: height off by %.2f (bias %.1f), %.1f%% more than 4 blocks; %.1f%% only one has ground; %.1f%% water wrong; %.1f%% same block; %.1f ms a tile%n", dim, step, sum / Math.max(1, land), bias / Math.max(1, land), 100.0 * off / Math.max(1, n), 100.0 * voids / Math.max(1, n), 100.0 * water / Math.max(1, n), 100.0 * top / Math.max(1, land), time / 1e6 / spots));
		}
		System.out.print(out);
		System.out.printf("LODTEST terrain %s the game takes %.0f ms for a chunk%n", dim, game / 1e6 / spots);
		System.out.println("LODTEST terrain " + dim + " near wrong " + most(wrong) + "; far wrong " + most(far));
		System.out.println("LODTEST terrain " + dim + " biomes: " + t.biomesWrong(4000));
	}

	private static String most(Map<String, Integer> m) { return m.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(6).toList().toString(); }
}
