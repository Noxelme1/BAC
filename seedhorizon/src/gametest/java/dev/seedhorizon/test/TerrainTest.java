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
				if (System.getProperty("lodtest.trace") != null) {
					trace(server, System.getProperty("lodtest.trace"));
					return;
				}
				for (var dim : java.util.List.of(Level.OVERWORLD, Level.END, Level.NETHER)) if (System.getProperty("lodtest.dim", dim.identifier().getPath()).equals(dim.identifier().getPath())) try {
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
		var failed = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
		try {
			var f = Class.forName("dev.seedhorizon.Flora").getDeclaredField("failed");
			f.setAccessible(true);
			f.set(null, failed);
		} catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
		var t = new SeedTerrain(l);
		double start = (System.nanoTime() - a) / 1e6;
		System.out.printf("LODTEST terrain %s: %s, set up in %.0f ms, %s%n", dim, l.getChunkSource().getGenerator().getBiomeSource().getClass().getSimpleName(), start, t.kind());
		int[] steps = l.dimensionType().hasCeiling() ? new int[0] : java.util.Arrays.stream(System.getProperty("lodtest.steps", "1,2,4,8,16,32,64").split(",")).mapToInt(Integer::parseInt).toArray();
		var out = new StringBuilder();
		Map<String, Integer> wrong = new TreeMap<>(), far = new TreeMap<>();
		int spots = Integer.getInteger("lodtest.starts", 40);
		// Land close to the bottom of the world: in ours by cell size, and what the game has there.
		if (System.getProperty("lodtest.low") != null) {
			String[] at = System.getProperty("lodtest.low").split(",");
			for (int step : steps) {
				int size = 64 * step, x0 = Math.floorDiv(Integer.parseInt(at[0]), size) * size, z0 = Math.floorDiv(Integer.parseInt(at[1]), size) * size, half = step < 4 ? step / 2 : step / 2 & ~3, told = 0, low = 0;
				for (boolean rushed : new boolean[]{true, false}) {
					var d = t.tile(x0, z0, step, false, false, rushed);
					Map<String, Integer> kinds = new TreeMap<>();
					for (int z = 0; z < 64; z++) for (int x = 0; x < 64; x++) {
						int i = TileData.idx(x, z), wx = x0 + x * step + half, wz = z0 + z * step + half;
						if (d.ground[i] == TileData.NONE && d.water[i] == TileData.NONE || d.ground[i] > Integer.getInteger("lodtest.upto", 12)) continue;
						low++;
						String is = "";
						if (told < 6 && (x * 7 + z * 13) % 31 == 0) {
							told++;
							var c = l.getChunk(wx >> 4, wz >> 4);
							is = " really " + c.getHeight(Heightmap.Types.WORLD_SURFACE, wx & 15, wz & 15) + " " + name(c.getBlockState(new BlockPos(wx, Math.max(l.getMinY(), c.getHeight(Heightmap.Types.WORLD_SURFACE, wx & 15, wz & 15)), wz)).getBlock()) + " at " + wx + "," + wz;
						}
						kinds.merge("ground " + (d.ground[i] == TileData.NONE ? "none" : d.ground[i] / 8 * 8 + "+") + " water " + d.water[i] + " " + name(Looks.get(d.topLook[i]).state().getBlock()) + is, 1, Integer::sum);
					}
					System.out.println("LODTEST terrain " + dim + " low at step " + step + (rushed ? " rushed " : " ") + low + ": " + kinds);
				}
			}
			return;
		}
		// How long a tile takes as the game asks for it: first in a hurry, then with everything.
		if (Boolean.getBoolean("lodtest.ways")) for (int step : steps) for (boolean rushed : new boolean[]{true, false}) {
			var w = new SeedTerrain(l);
			int tiles = Math.min(spots, step < 32 ? 6 : 14);
			long[] each = new long[tiles];
			for (int k = 0; k < tiles; k++) {
				int size = 64 * step;
				a = System.nanoTime();
				w.tile(Math.floorDiv((int) (k * 0x9E3779B1L % 40000) + 3000, size) * size, Math.floorDiv((int) (k * 0x85EBCA77L % 40000), size) * size, step, true, false, rushed);
				each[k] = System.nanoTime() - a;
			}
			System.out.printf("LODTEST terrain %s step %d: %s %.1f ms a tile, slowest %.0f ms%n", dim, step, rushed ? "rushed" : "with everything", java.util.Arrays.stream(each).average().orElse(0) / 1e6, java.util.Arrays.stream(each).max().orElse(0) / 1e6);
		}
		long game = 0;
		for (int step : steps) {
			int n = 0, land = 0, off = 0, top = 0, voids = 0, water = 0;
			double sum = 0, bias = 0;
			long time = 0;
			for (int k = 0; k < spots; k++) {
				// Spread out evenly without a pattern.
				int cx = spot(l, k, true), cz = spot(l, k, false);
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
		if (!l.dimensionType().hasCeiling()) trees(l, t, dim, spots);
		if (!failed.isEmpty()) System.out.println("LODTEST terrain " + dim + " features failed: " + most(failed));
	}

	/** Wood and leaves of whole chunks, block by block, and which biomes they came from. */
	private static void trees(ServerLevel l, SeedTerrain t, String dim, int spots) {
		Map<String, Integer> missing = new TreeMap<>(), extra = new TreeMap<>(), other = new TreeMap<>();
		int same = 0, real = 0, ours = 0, chunks = 0;
		var worst = new StringBuilder();
		int[] grounds = new int[3];
		Map<String, Integer> soil = new TreeMap<>();
		long time = 0;
		for (int k = 0; k < spots * 3 && chunks < spots; k++) {
			int cx = spot(l, k, true), cz = spot(l, k, false);
			if (dim.equals("the_end")) cx += Integer.signum(cx + 1) * 70;
			long a = System.nanoTime();
			var v = t.trees(cx * 16, cz * 16, 16);
			time += System.nanoTime() - a;
			var mine = new java.util.HashMap<BlockPos, net.minecraft.world.level.block.Block>();
			for (int i = 0; i < v.size(); i++) {
				int p = v.pos.getInt(i), x = dev.seedhorizon.Voxels.x(p), z = dev.seedhorizon.Voxels.z(p);
				var b = Looks.get(v.looks.getShort(v.kind.getShort(i))).state();
				if (x >= 0 && z >= 0 && x < 16 && z < 16 && wood(b)) mine.put(new BlockPos(cx * 16 + x, dev.seedhorizon.Voxels.y(p), cz * 16 + z), b.getBlock());
			}
			var c = l.getChunk(cx, cz);
			// Big Globe lets large trees grow once the chunks around are there and running.
			int grow = Integer.getInteger("lodtest.grow", 0);
			int tx = cx, tz = cz, wide = Integer.getInteger("lodtest.wide", 1);
			if (grow > 0) try {
				l.getServer().submit(() -> { for (int gz = -wide; gz <= wide; gz++) for (int gx = -wide; gx <= wide; gx++) l.setChunkForced(tx + gx, tz + gz, true); }).join();
				Thread.sleep(grow * 1000L);
				l.getServer().submit(() -> { for (int gz = -wide; gz <= wide; gz++) for (int gx = -wide; gx <= wide; gx++) l.setChunkForced(tx + gx, tz + gz, false); }).join();
			} catch (InterruptedException e) { return; }
			var biome = l.getBiome(new BlockPos(cx * 16 + 8, 80, cz * 16 + 8)).getRegisteredName();
			int n = 0, before = same;
			if (grow > 0) for (var e : new java.util.TreeMap<>(mine).entrySet()) if (!name(e.getValue()).endsWith("leaves") && c.getBlockState(e.getKey()).getBlock() != e.getValue()) {
				System.out.println("LODTEST tree at " + e.getKey().toShortString() + " " + name(e.getValue()) + ", the game has " + name(c.getBlockState(e.getKey()).getBlock()) + ", ground " + c.getHeight(Heightmap.Types.OCEAN_FLOOR, e.getKey().getX(), e.getKey().getZ()));
				break;
			}
			var pos = new BlockPos.MutableBlockPos();
			for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) for (int y = c.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1, low = Math.min(c.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z), c.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z)) - 100; y > low && y > l.getMinY(); y--) {
				var b = c.getBlockState(pos.set(cx * 16 + x, y, cz * 16 + z));
				if (!wood(b)) continue;
				if (n == 0 && grow > 0) System.out.println("LODTEST real tree at " + pos.toShortString() + " " + name(b.getBlock()));
				n++;
				var m = mine.remove(pos);
				if (m == b.getBlock()) same++;
				else (m == null ? missing : other).merge(name(b.getBlock()) + "/" + biome, 1, Integer::sum);
			}
			for (var e : mine.values()) extra.merge(name(e) + "/" + biome, 1, Integer::sum);
			// What the ground looks like once everything has grown, with and without the patches in it.
			for (int w = 0; w < 2; w++) {
				var d = w == 0 ? null : t.tile(cx >> 2 << 6, cz >> 2 << 6, 1, true);
				if (d == null) d = t.tile(cx >> 2 << 6, cz >> 2 << 6, 1, false);
				for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
					int i = TileData.idx((cx & 3) * 16 + x, (cz & 3) * 16 + z), g = d.ground[i];
					if (g == TileData.NONE) continue;
					var b = c.getBlockState(pos.set(cx * 16 + x, g - 1, cz * 16 + z));
					var above = c.getBlockState(pos.set(cx * 16 + x, g, cz * 16 + z));
					if (wood(above)) continue;
					if (w == 0) grounds[2]++;
					String is = name(b.getBlock()), shown = name(Looks.get(d.topLook[i]).state().getBlock());
					if (is.equals(shown) || shown.equals("snow")) continue;
					grounds[w]++;
					if (w == 1) soil.merge(is + " as " + shown + (is.equals("air") ? "@" + cx + "," + cz + " y" + g / 8 * 8 : ""), 1, Integer::sum);
				}
			}
			if (n > 60 && mine.size() + n - (same - before) > n / 5) worst.append(' ').append(dim).append(':').append(cx).append(',').append(cz).append('(').append(biome).append(' ').append(100 * (same - before) / n).append("%)");
			real += n;
			ours += mine.size();
			if (n + mine.size() > 0) chunks++;
		}
		System.out.printf("LODTEST terrain %s trees: %d chunks, real blocks %d, same %.1f%%, too many %.1f%%, %.0f ms a chunk; missing %s; too many %s; other kind %s%n", dim, chunks, real, 100. * same / Math.max(1, real), 100. * ours / Math.max(1, real), time / 1e6 / Math.max(1, chunks), most(missing), most(extra), most(other));
		System.out.printf("LODTEST terrain %s soil: other block on the ground of finished chunks %.2f%%, without patches %.2f%%; %s%n", dim, 100. * grounds[1] / Math.max(1, grounds[2]), 100. * grounds[0] / Math.max(1, grounds[2]), most(soil));
		if (!worst.isEmpty()) System.out.println("LODTEST terrain " + dim + " worst chunks:" + worst);
	}

	/** Only looks at the chunks given, "the_end:12,34;…": where the preview parts from the game. */
	private static void trace(net.minecraft.server.MinecraftServer s, String which) {
		for (String w : which.split(";")) {
			String[] a = w.split("[:,]");
			LodTest.trace(s.getLevel(a[0].equals("the_end") ? Level.END : Level.OVERWORLD), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
		}
	}

	private static boolean wood(net.minecraft.world.level.block.state.BlockState b) { return HOUSES ? MADE.matcher(name(b.getBlock())).find() : b.is(net.minecraft.tags.BlockTags.LOGS) || b.is(net.minecraft.tags.BlockTags.LEAVES); }

	/** Instead of trees: what people build with. */
	private static final boolean HOUSES = Boolean.getBoolean("lodtest.houses");
	private static final java.util.regex.Pattern MADE = java.util.regex.Pattern.compile("brick|concrete|terracotta|planks|glass|quartz|slab|stairs|polished|smooth|wool|copper|tiles");

	/** Spread out evenly without a pattern, or in the town where the player starts. */
	private static int spot(ServerLevel l, int k, boolean x) {
		int v = (int) (k * (x ? 0x9E3779B1L : 0x85EBCA77L) % (HOUSES ? 48 : 2000));
		if (!HOUSES) return v;
		var at = l.getServer().getPlayerList().getPlayers().getFirst().chunkPosition();
		return (x ? at.x() : at.z()) - 24 + v;
	}

	private static String most(Map<String, Integer> m) { return m.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(6).toList().toString(); }
}
