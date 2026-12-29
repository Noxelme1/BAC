package dev.seedhorizon.test;

import dev.seedhorizon.SeedTerrain;
import dev.seedhorizon.TileData;
import dev.seedhorizon.Voxels;
import java.lang.reflect.Array;
import java.lang.reflect.Modifier;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.level.Level;

/** Numbers for everything a tile is made of, to see whether a faster way still gives exactly the same, and how long it takes on one thread. */
final class DigestTest {
	static void run(ClientGameTestContext ctx) throws Exception {
		// Nobody else may number the blocks meanwhile.
		dev.seedhorizon.Config.INSTANCE.enabled = false;
		for (String seed : new String[]{"1234", "-77"}) try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed(seed)).create()) {
			for (var dim : java.util.List.of(Level.OVERWORLD)) {
				net.minecraft.server.level.ServerLevel level = ctx.computeOnClient(mc -> mc.getSingleplayerServer().getLevel(dim));
				var terrain = new SeedTerrain(level);
				// Around villages and the like the ground is levelled, which random places hardly ever show.
				var towns = new java.util.ArrayList<net.minecraft.core.BlockPos>();
				if (dim == Level.OVERWORLD) for (var from : new int[][]{{0, 0}, {6000, 0}, {0, 6000}, {-6000, -6000}}) {
					var at = sp.getServer().computeOnServer(x -> level.findNearestMapStructure(net.minecraft.tags.StructureTags.VILLAGE, new net.minecraft.core.BlockPos(from[0], 70, from[1]), 100, false));
					if (at != null) towns.add(at);
				}
				var task = new java.util.concurrent.FutureTask<Void>(() -> {
					digest(terrain, seed + " " + dim.identifier().getPath());
					towns(terrain, towns, seed);
				}, null);
				ctx.runOnClient(mc -> {
					dev.seedhorizon.Looks.ensure();
					for (var b : net.minecraft.core.registries.BuiltInRegistries.BLOCK) dev.seedhorizon.Looks.of(b);
				});
				var t = new Thread(task, "SeedHorizon worker");
				t.start();
				while (!task.isDone()) ctx.waitTick();
				task.get();
			}
		}
	}

	private static void digest(SeedTerrain terrain, String name) {
		try {
				var dice = new java.util.Random(99);
				long all = 0;
				for (int round = 0; round < 1; round++) {
					long start = cpu();
					for (int kind = 0; kind < 6; kind++) {
						long sum = 0, clock = cpu();
						for (int i = 0; i < (kind > 3 ? 30 : 12); i++) {
							int step = new int[]{1, 2, 4, 4, 8, 32}[kind], size = 64 * step, x = Math.floorDiv(dice.nextInt(60000) - 30000, size) * size, z = Math.floorDiv(dice.nextInt(60000) - 30000, size) * size;
							long h = of(terrain.tile(x, z, step, true, kind == 3, kind == 2));
							sum = sum * 31 + h;
						}
						all = all * 31 + sum;
						System.out.println("LODTEST digest " + name + " round " + round + " kind " + kind + " " + parts() + " " + Long.toHexString(sum) + " " + (cpu() - clock) / 1_000_000 + " ms");
					}
					System.out.println("LODTEST digest " + name + " round " + round + " all " + Long.toHexString(all) + " " + (cpu() - start) / 1_000_000 + " ms");
				}
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

	private static void towns(SeedTerrain terrain, java.util.List<net.minecraft.core.BlockPos> towns, String seed) {
		try {
			for (int step : new int[]{1, 2, 4}) {
				long sum = 0, clock = cpu();
				for (var at : towns) for (int i = 0; i < 9; i++) {
					int size = 64 * step;
					sum = sum * 31 + of(terrain.tile((Math.floorDiv(at.getX(), size) + i % 3 - 1) * size, (Math.floorDiv(at.getZ(), size) + i / 3 - 1) * size, step, true, false, false));
				}
				System.out.println("LODTEST digest " + seed + " " + towns.size() + " towns step " + step + " " + parts() + " " + Long.toHexString(sum) + " " + (cpu() - clock) / 1_000_000 + " ms");
			}
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

	/** Not the time on the clock, as other programs take their share of that. */
	private static long cpu() { return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime(); }

	private static final java.util.Map<String, Long> PARTS = new java.util.TreeMap<>();

	private static String parts() {
		var s = PARTS.entrySet().stream().map(e -> e.getKey() + "=" + Long.toHexString(e.getValue())).collect(java.util.stream.Collectors.joining(" "));
		PARTS.clear();
		return s;
	}

	private static long of(TileData t) throws Exception {
		long h = 0;
		for (var f : TileData.class.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers())) {
			f.setAccessible(true);
			long one = of(f.get(t));
			PARTS.merge(f.getName(), one, (a, b) -> a * 31 + b);
			if (f.get(t) instanceof Voxels v) {
				PARTS.merge("pos", (long) v.pos.hashCode(), (a, b) -> a * 31 + b);
				PARTS.merge("kind", (long) v.kind.hashCode(), (a, b) -> a * 31 + b);
				PARTS.merge("looks", (long) v.looks.hashCode(), (a, b) -> a * 31 + b);
				PARTS.merge("tints", (long) v.tints.hashCode(), (a, b) -> a * 31 + b);
				PARTS.merge("sorted", v.pos.intStream().mapToLong(p -> p * 0x9E3779B97F4A7C15L).sum(), (a, b) -> a * 31 + b);
			}
			h = h * 1_000_003 + one;
		}
		return h;
	}

	private static long of(Object o) {
		if (o == null) return 7;
		if (o instanceof Voxels v) return ((v.pos.hashCode() * 31L + v.kind.hashCode()) * 31 + v.looks.hashCode()) * 31 + v.tints.hashCode();
		if (!o.getClass().isArray()) return o.hashCode();
		long h = 1;
		for (int i = 0; i < Array.getLength(o); i++) h = h * 31 + of(Array.get(o, i));
		return h;
	}
}
