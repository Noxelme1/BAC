package dev.seedhorizon.test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.level.ServerLevel;

/** What the parts of Terra Alpina cost, and how near cheaper ways come to its land. */
final class AlpinaTest {
	/** Everything standing on the surface around the middle: what we expect and what the game has. */
	private static void villages(ServerLevel l) {
		var t = new dev.seedhorizon.SeedTerrain(l);
		int r = Integer.getInteger("lodtest.radius", 90), same = 0, missing = 0, extra = 0;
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
			for (var x : real) if (mine.contains(x)) same++; else { missing++; System.out.println("LODTEST village missing " + cx + "," + cz + " " + x); }
			for (var x : mine) if (!real.contains(x)) { extra++; System.out.println("LODTEST village extra " + cx + "," + cz + " " + x); }
			for (var x : real) if (x.contains("village")) towns.add(new int[]{cx, cz});
			for (var x : real) System.out.println("LODTEST village at " + cx * 16 + " " + cz * 16 + " " + x);
		}
		System.out.println("LODTEST village structures same " + same + " missing " + missing + " extra " + extra + ", ours took " + ours / 1000000 + " ms");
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
			System.out.println("LODTEST village " + at[0] * 16 + " " + at[1] * 16 + ": house blocks " + blocks + " same " + hit + ", ground around " + ground + " off " + off + ", " + took / 1000000 + " ms");
			wrong.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(8).forEach(e -> System.out.println("LODTEST village wrong " + e));
		}
	}

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			dev.seedhorizon.Config.INSTANCE.enabled = false;
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			if ("trees".equals(System.getProperty("lodtest.part"))) {
				sp.getServer().runOnServer(s -> LodTest.trees(s.overworld()));
				return;
			}
			if ("village".equals(System.getProperty("lodtest.part"))) {
				sp.getServer().runOnServer(s -> villages(s.overworld()));
				return;
			}
			if ("water".equals(System.getProperty("lodtest.part"))) {
				sp.getServer().runCommand("gamemode spectator @a");
				sp.getServer().runCommand("time set noon");
				for (int on = 0; on < 2; on++) {
					boolean with = on == 1;
					ctx.runOnClient(mc -> {
						dev.seedhorizon.Config.INSTANCE.enabled = with;
						mc.options.renderDistance().set(8);
					});
					for (int y : new int[]{140, 240}) {
						sp.getServer().runCommand("tp @a -1888 " + y + " 1440 0 35");
						ctx.waitTicks(500);
						System.out.println("LODTEST water " + ctx.computeOnClient(mc -> {
							var b = new StringBuilder();
							for (int h = 200; h > 60; h--) {
								var st = mc.level.getBlockState(new net.minecraft.core.BlockPos(-1888, h, 1450));
								if (!st.isAir()) { b.append(" top ").append(h).append(' ').append(st); break; }
							}
							return b.toString();
						}));
						ctx.takeScreenshot("lod-water-" + with + "-" + y);
					}
				}
				return;
			}
			if ("patch".equals(System.getProperty("lodtest.part"))) {
				sp.getServer().runOnServer(s -> {
					var t = new dev.seedhorizon.SeedTerrain(s.overworld());
					var seen = new java.util.TreeMap<String, Integer>();
					for (int cz = 90; cz < 96; cz++) for (int cx = -121; cx < -115; cx++) {
						dev.seedhorizon.Voxels v;
						try {
							v = (dev.seedhorizon.Voxels) get(t.treesOf(cx, cz), "plants");
						} catch (Exception e) { throw new RuntimeException(e); }
						if (v != null) for (int i = 0; i < v.size(); i++) {
							int k = v.kind.getShort(i);
							seen.merge(cx + "," + cz + " sprite " + v.looks.getShort(k) + " %08x".formatted(v.tints.getInt(k)), 1, Integer::sum);
						}
					}
					seen.forEach((k, n) -> System.out.println("LODTEST patch " + k + " x" + n));
					for (int cz = 90; cz < 96; cz++) for (int cx = -121; cx < -115; cx++) {
						var p = s.overworld().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, new net.minecraft.core.BlockPos(cx * 16 + 8, 0, cz * 16 + 8));
						var b = s.overworld().getBiome(p);
						System.out.println("LODTEST patch chunk " + cx + "," + cz + " y " + p.getY() + " " + b.getRegisteredName() + " %06x %06x".formatted(b.value().getGrassColor(0, 0), b.value().getFoliageColor()));
					}
				});
				return;
			}
			var level = sp.getServer().computeOnServer(s -> s.overworld());
			var t = new Thread(() -> {
				try {
					costs(level);
				} catch (Throwable e) {
					System.out.println("LODTEST alpina failed: " + e);
					e.printStackTrace();
				}
			}, "alpina costs");
			t.start();
			while (t.isAlive()) ctx.waitTicks(10);
		}
	}

	static Object get(Object of, String name) throws Exception { return field(of, name).get(of); }

	private static Field field(Object of, String name) throws Exception {
		Field f = of.getClass().getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}

	private static Object call(Object of, String name, Object... with) throws Exception {
		for (Class<?> c = of.getClass(); c != null; c = c.getSuperclass()) for (Method m : c.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount() == with.length && !m.isBridge() && !m.isSynthetic()) {
			m.setAccessible(true);
			return m.invoke(of, with);
		}
		throw new NoSuchMethodException(name);
	}

	private static Object lakes(Object terrain, long seed, int spacing) throws Exception { return lakes(terrain, seed, spacing, get(terrain, "mountains")); }

	private static Object lakes(Object terrain, long seed, int spacing, Object mountains) throws Exception {
		Object old = get(terrain, "hydrology");
		var c = old.getClass().getDeclaredConstructors()[0];
		c.setAccessible(true);
		Object l = c.newInstance(seed, mountains, get(old, "valley"), get(terrain, "config"));
		if (spacing > 0) {
			field(l, "spacing").setInt(l, spacing);
			Object e = get(l, "expanded");
			field(e, "spacing").setInt(e, spacing);
		}
		return l;
	}

	/** The mountains from a coarse grid wherever a lake is filled; places for lakes are still looked for on the real ones. */
	private static Object rough(Object mountains, int gap, boolean worn) throws Exception {
		Class<?> area = Class.forName("dev.terraalpina.terrain.HeightField$Area"), field = Class.forName("dev.terraalpina.terrain.HeightField");
		Method eroded = Class.forName("dev.terraalpina.terrain.TerrainGenerator").getDeclaredMethod("erodedGrid", area, int.class, int.class, int.class, int.class, int.class);
		eroded.setAccessible(true);
		return java.lang.reflect.Proxy.newProxyInstance(area.getClassLoader(), new Class<?>[]{area, field}, (me, m, a) -> {
			if (m.getName().equals("finishGrid")) return worn ? null : call(mountains, "finishGrid", a);
			int x0 = (int) a[0], z0 = (int) a[1], w = (int) a[2] - x0;
			if (w == 2304 || w == 4608 || w == 9216) return call(mountains, "forArea", a);
			int ox = Math.floorDiv(x0, gap) * gap, oz = Math.floorDiv(z0, gap) * gap, n = w / gap + 3;
			float[] h;
			if (worn) h = (float[]) eroded.invoke(null, mountains, ox, oz, gap, n, 4);
			else call(mountains, "sampleGrid", ox, oz, gap, n, h = new float[n * n]);
			return java.lang.reflect.Proxy.newProxyInstance(area.getClassLoader(), new Class<?>[]{area, field}, (me2, m2, b) -> {
				int x = (int) b[0] - ox, z = (int) b[1] - oz, i = z / gap * n + x / gap;
				float fx = x % gap / (float) gap, fz = z % gap / (float) gap;
				return (double) ((h[i] * (1 - fx) + h[i + 1] * fx) * (1 - fz) + (h[i + n] * (1 - fx) + h[i + n + 1] * fx) * fz);
			});
		});
	}

	private static double ms(long since) { return (System.nanoTime() - since) / 1e6; }

	private static void costs(ServerLevel level) throws Exception {
		Object source = get(level.getChunkSource().getGenerator(), "biomes"), world = call(source, "world"), terrain = call(world, "terrain"), mountains = get(terrain, "mountains"), hydrology = get(terrain, "hydrology");
		long seed = (long) call(world, "seed");
		System.out.println("LODTEST alpina config " + get(terrain, "config") + " spacing " + get(hydrology, "spacing"));
		long t = System.nanoTime();
		for (int i = 0; i < 6; i++) call(terrain, "regionAt", 300_000 + i * 512, 40_000);
		System.out.printf("LODTEST alpina real region %.0f ms%n", ms(t) / 6);
		// The same land in every way: heights and water on a grid of 32 blocks.
		int side = 4608 * 2, x0 = 4608 * 6, z0 = -4608 * 4, cells = side / 32;
		float[][] real = new float[2][cells * cells];
		t = System.nanoTime();
		java.util.stream.IntStream.range(0, side / 512 * (side / 512)).parallel().forEach(k -> {
			int rx = x0 + k % (side / 512) * 512, rz = z0 + k / (side / 512) * 512;
			try {
				Object m = call(terrain, "regionAt", rx, rz);
				for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
					int i = ((rz - z0) / 32 + z) * cells + (rx - x0) / 32 + x;
					real[0][i] = (float) (double) call(m, "heightAt", rx + x * 32 + .0, rz + z * 32 + .0);
					real[1][i] = (int) call(m, "waterAt", rx + x * 32, rz + z * 32);
				}
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		System.out.printf("LODTEST alpina real land took %.1f s%n", ms(t) / 1000);
		var map = Class.forName("dev.terraalpina.terrain.RegionMap").getDeclaredConstructor(int.class, int.class, int.class, int.class, float[].class, short[].class, long.class, boolean.class, boolean.class, boolean.class);
		map.setAccessible(true);
		Method eroded = terrain.getClass().getDeclaredMethod("erodedGrid", Class.forName("dev.terraalpina.terrain.HeightField$Area"), int.class, int.class, int.class, int.class, int.class);
		eroded.setAccessible(true);
		for (int[] way : new int[][]{{16, 8, 0, 0, 0}, {16, 8, 1, 0, 0}, {16, 8, 0, 8, 1}, {16, 8, 0, 8, 0}, {16, 8, 0, 16, 1}, {16, 8, 0, 16, 0}, {16, 8, 0, 32, 0}, {16, 8, 0, 64, 0}}) {
			int gap = way[0], n = side / gap + 8, ox = x0 - 3 * gap, oz = z0 - 3 * gap;
			t = System.nanoTime();
			float[] h = new float[n * n];
			short[] wet = new short[n * n];
			if (way[2] == 1) h = (float[]) eroded.invoke(null, mountains, ox, oz, gap, n, 4);
			else {
				call(mountains, "sampleGrid", ox, oz, gap, n, h);
				call(mountains, "finishGrid", ox, oz, gap, n, h);
			}
			double land = ms(t);
			t = System.nanoTime();
			call(lakes(terrain, seed, way[1], way[3] == 0 ? mountains : rough(mountains, way[3], way[4] == 1)), "carveLakes", ox, oz, gap, n, h, wet);
			double carved = ms(t);
			Object m = map.newInstance(ox, oz, gap, n, h, wet, seed, true, true, true);
			double off = 0, bias = 0;
			int both = 0, only = 0, extra = 0, dry = 0;
			for (int z = 0; z < cells; z++) for (int x = 0; x < cells; x++) {
				int i = z * cells + x;
				double y = (double) call(m, "heightAt", x0 + x * 32 + .0, z0 + z * 32 + .0);
				boolean a = real[1][i] > real[0][i], b = (int) call(m, "waterAt", x0 + x * 32, z0 + z * 32) > y;
				if (a && b) both++;
				else if (a) only++;
				else if (b) extra++;
				else {
					dry++;
					off += Math.abs(y - real[0][i]);
					bias += y - real[0][i];
				}
			}
			System.out.printf("LODTEST alpina way gap %d lakes %d eroded %d rough %d worn %d: land %.0f ms, lakes %.0f ms; dry land off by %.1f, bias %.1f; water in both %d, missing %d, too much %d%n", gap, way[1], way[2], way[3], way[4], land, carved, off / dry, bias / dry, both, only, extra);
		}
	}
}
