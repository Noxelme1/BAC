package dev.seedhorizon.probe;

import dev.seedhorizon.Looks;
import dev.seedhorizon.SeedTerrain;
import dev.seedhorizon.TileData;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** Made by port/check.py. */
final class Check {
	static void trees(ServerLevel l) {
		var terrain = new SeedTerrain(l);
		for (int[] at : new int[][]{{-4, 2}, {20, 30}, {60, -40}, {-90, 15}, {-30, 40}, {40, 60}, {-60, -60}, {100, 20}}) {
			// The game itself, coming from the other side.
			if ("reverse".equals(System.getProperty("probe.time"))) for (int z = 4; z >= -1; z--) for (int x = 4; x >= -1; x--) l.getChunk(at[0] + x, at[1] + z);
			long t0 = System.nanoTime();
			var v = terrain.trees(at[0] * 16, at[1] * 16, 64);
			long t1 = System.nanoTime();
			terrain.trees(at[0] * 16 + 128, at[1] * 16, 256);
			long t2 = System.nanoTime();
			var ours = new java.util.HashMap<Integer, String>();
			for (int i = 0; i < v.size(); i++) ours.put(v.pos.getInt(i), net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(dev.seedhorizon.Looks.get(v.looks.getShort(v.kind.getShort(i))).state().getBlock()).getPath());
			int[] off = new int[4];
			var dump = new StringBuilder();
			var why = new java.util.TreeMap<String, int[]>();
			short[] h = terrain.placementGround(at[0] * 16, at[1] * 16);
			int real = 0, same = 0, near = 0, realLogs = 0, sameLogs = 0;
			var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
			var biomes = new java.util.TreeSet<String>();
			for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
				int wx = at[0] * 16 + x, wz = at[1] * 16 + z;
				var c = l.getChunk(wx >> 4, wz >> 4);
				int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, wx & 15, wz & 15);
				if ((x & 15) == 8 && (z & 15) == 8) biomes.add(l.getBiome(pos.set(wx, top, wz)).unwrapKey().get().identifier().getPath());
				int real0 = c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx & 15, wz & 15);
				while (real0 > l.getMinY() && (c.getBlockState(pos.set(wx, real0, wz)).is(net.minecraft.tags.BlockTags.LOGS) || c.getBlockState(pos).is(net.minecraft.tags.BlockTags.LEAVES) || c.getBlockState(pos).getCollisionShape(l, pos).isEmpty())) real0--;
				off[Math.min(3, Math.abs(real0 + 1 - h[z * 64 + x]))]++;
				int gap = real0 + 1 - h[z * 64 + x];
				if (Math.abs(gap) > 2) why.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(c.getBlockState(pos.set(wx, real0, wz)).getBlock()).getPath() + " over " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(c.getBlockState(pos.set(wx, h[z * 64 + x] - 1, wz)).getBlock()).getPath() + (gap > 0 ? " higher" : " lower"), new int[]{1, gap, wx, real0, wz}, (a, b) -> new int[]{a[0] + 1, a[1] + b[1], a[2], a[3], a[4]});
				for (int y = top; y > top - 40 && y > l.getMinY(); y--) {
					var s = c.getBlockState(pos.set(wx, y, wz));
					boolean log = s.is(net.minecraft.tags.BlockTags.LOGS);
					if (!log && !s.is(net.minecraft.tags.BlockTags.LEAVES)) continue;
					real++;
					if (log) realLogs++;
					dump.append(x).append(' ').append(y).append(' ').append(z).append(' ').append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath()).append('\n');
					String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
					if (name.equals(ours.get(dev.seedhorizon.Voxels.pack(x, y, z)))) { same++; if (log) sameLogs++; }
					else if (name.equals(ours.get(dev.seedhorizon.Voxels.pack(x, y + 1, z))) || name.equals(ours.get(dev.seedhorizon.Voxels.pack(x, y - 1, z)))) near++;
				}
			}
			if (System.getProperty("probe.dump") != null) try {
				java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("probe.dump") + "." + at[0] + ".txt"), dump);
			} catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
			System.out.printf("PROBE trees %s: real %d blocks, ours %d, common share of both %.0f%%, identical %.0f%%, one block off %.0f%%, trunks identical %.0f%%; ground off by 0/1/2/3+: %s; %.1f ms for 4x4 chunks cold, %.1f ms for 16x16%n", biomes, real, v.size(), 100.0 * same / Math.max(1, real + v.size() - same), 100.0 * same / Math.max(1, real), 100.0 * near / Math.max(1, real), 100.0 * sameLogs / Math.max(1, realLogs), java.util.Arrays.toString(off), (t1 - t0) / 1e6, (t2 - t1) / 1e6);
			why.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(5).forEach(e -> System.out.println("PROBE   real " + e.getKey() + " " + e.getValue()[0] + " times by " + e.getValue()[1] / e.getValue()[0] + ", as at " + e.getValue()[2] + " " + e.getValue()[3] + " " + e.getValue()[4]));
			var kinds = new java.util.TreeMap<String, Integer>();
			for (var n : ours.values()) kinds.merge(n, 1, Integer::sum);
			System.out.println("PROBE   ours are " + kinds);
		}
	}

	static void villages(ServerLevel l) {
		var t = new dev.seedhorizon.SeedTerrain(l);
		int r = Integer.getInteger("probe.radius", 90), same = 0, missing = 0, extra = 0;
		var all = l.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
		var towns = new java.util.ArrayList<int[]>();
		long ours = 0;
		for (int cz = -r; cz <= r; cz++) for (int cx = -r; cx <= r; cx++) {
			long t0 = System.nanoTime();
			var mine = t.structures(cx, cz);
			ours += System.nanoTime() - t0;
			var real = l.getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS).getAllStarts().entrySet().stream()
				.filter(e -> !e.getValue().getPieces().isEmpty() && dev.seedhorizon.SeedTerrain.shown(e.getKey())).map(e -> all.getKey(e.getKey()) + " " + e.getValue().getBoundingBox()).sorted().toList();
			if (mine == null) mine = java.util.List.of();
			for (var x : real) if (mine.contains(x)) same++; else { missing++; System.out.println("PROBE village missing " + cx + "," + cz + " " + x); }
			for (var x : mine) if (!real.contains(x)) { extra++; System.out.println("PROBE village extra " + cx + "," + cz + " " + x); }
			for (var x : real) if (x.contains("village")) towns.add(new int[]{cx, cz});
			for (var x : real) System.out.println("PROBE village at " + cx * 16 + " " + cz * 16 + " " + x);
		}
		System.out.println("PROBE village structures same " + same + " missing " + missing + " extra " + extra + ", ours took " + ours / 1000000 + " ms");
		int n = 0;
		for (int[] at : towns) {
			if (n++ >= 6) break;
			int ground = 0, off = 0, blocks = 0, hit = 0, more = 0, chunks = 0;
			long took = 0;
			var wrong = new java.util.TreeMap<String, Integer>();
			for (int cz = at[1] - 4; cz <= at[1] + 4; cz++) for (int cx = at[0] - 4; cx <= at[0] + 4; cx++) {
				var c = l.getChunk(cx, cz);
				long t0 = System.nanoTime();
				var h = t.houseOf(cx, cz);
				took += System.nanoTime() - t0;
				var g = t.placementGround((cx & ~3) * 16, (cz & ~3) * 16);
				chunks++;
				var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
				for (int i = 0; i < 256; i++) {
					int x = i & 15, z = i >> 4, y = g[((cz & 3) * 16 + z) * 64 + (cx & 3) * 16 + x];
					// Below a house the ground is what the mod levelled, elsewhere the first solid block.
					if (h == null) {
						int real = c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR, x, z);
						var top = c.getBlockState(pos.set(x, real, z));
						if (top.is(net.minecraft.tags.BlockTags.LOGS) || top.is(net.minecraft.tags.BlockTags.LEAVES)) continue;
						ground++;
						if (real + 1 != y) off++;
						continue;
					}
					for (int b = l.getMinY(); b < l.getMaxY(); b++) {
						var mine = h.apply(new int[]{x, b, z});
						if (mine == null) continue;
						blocks++;
						var real = c.getBlockState(pos.set(x, b, z));
						if (real.getBlock() == mine.getBlock()) hit++;
						else wrong.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mine.getBlock()).getPath() + " is " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(real.getBlock()).getPath(), 1, Integer::sum);
					}
				}
			}
			System.out.println("PROBE village " + at[0] * 16 + " " + at[1] * 16 + ": house blocks " + blocks + " same " + hit + ", ground around " + ground + " off " + off + ", " + took / 1000000 + " ms");
			wrong.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(8).forEach(e -> System.out.println("PROBE village wrong " + e));
		}
	}

	private static String name(net.minecraft.world.level.block.Block b) { return BuiltInRegistries.BLOCK.getKey(b).getPath(); }

	static void compare(ServerLevel l) {
		String dim = l.dimension().identifier().getPath();
		long a = System.nanoTime();
		var t = new SeedTerrain(l);
		double start = (System.nanoTime() - a) / 1e6;
		System.out.printf("PROBE terrain %s: %s, set up in %.0f ms, %s%n", dim, l.getChunkSource().getGenerator().getBiomeSource().getClass().getSimpleName(), start, t.kind());
		int[] steps = l.dimensionType().hasCeiling() ? new int[0] : new int[]{1, 2, 4, 8, 16, 32, 64};
		var out = new StringBuilder();
		Map<String, Integer> wrong = new TreeMap<>(), far = new TreeMap<>();
		int spots = Integer.getInteger("probe.starts", 40);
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
				var c = l.getChunk(cx, cz, ChunkStatus.CARVERS);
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
						if (k == 0 && n == 1) System.out.println("PROBE terrain nether shows " + g + " where the highest ground is " + y);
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
			out.append(String.format("PROBE terrain %s step %d: height off by %.2f (bias %.1f), %.1f%% more than 4 blocks; %.1f%% only one has ground; %.1f%% water wrong; %.1f%% same block; %.1f ms a tile%n", dim, step, sum / Math.max(1, land), bias / Math.max(1, land), 100.0 * off / Math.max(1, n), 100.0 * voids / Math.max(1, n), 100.0 * water / Math.max(1, n), 100.0 * top / Math.max(1, land), time / 1e6 / spots));
		}
		System.out.print(out);
		System.out.printf("PROBE terrain %s the game takes %.0f ms for a chunk%n", dim, game / 1e6 / spots);
		System.out.println("PROBE terrain " + dim + " near wrong " + most(wrong) + "; far wrong " + most(far));
		System.out.println("PROBE terrain " + dim + " biomes: " + t.biomesWrong(4000));
	}

	private static String most(Map<String, Integer> m) { return m.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(6).toList().toString(); }
}
