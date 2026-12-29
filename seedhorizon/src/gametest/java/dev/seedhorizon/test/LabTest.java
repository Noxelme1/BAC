package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.Cost;
import dev.seedhorizon.Mesher;
import dev.seedhorizon.SeedTerrain;
import dev.seedhorizon.TileData;
import java.lang.management.ManagementFactory;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.level.ServerLevel;

/** Computing time of the single steps on one thread, not disturbed by other programs, and a sum over the results that shows any change. */
final class LabTest {
	private interface Work { long run(int i); }

	private static final StringBuilder OUT = new StringBuilder();

	private static long cpu() { return ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime(); }

	private static void time(boolean show, String name, int n, Work w) {
		Cost.reset();
		// The clock for a single thread only ticks every 16 ms here.
		long t0 = System.nanoTime(), sum = 0;
		for (int i = 0; i < n; i++) sum = sum * 31 + w.run(i);
		double ms = (System.nanoTime() - t0) / 1e6 / n;
		if (!show) return;
		var parts = new StringBuilder();
		for (Cost c : Cost.values()) if (c.nanos.sum() > 100_000L * n) parts.append(" ").append(c.name().toLowerCase()).append(" %.1f".formatted(c.nanos.sum() / 1e6 / n));
		System.out.printf("LODTEST lab %-18s %7.2f ms  sum %016x %s%n", name, ms, sum, parts);
	}

	private static long hash(short[] a) { return java.util.Arrays.hashCode(a); }

	private static int name(int look) { return dev.seedhorizon.Looks.get(look).state().toString().hashCode(); }

	/** Numbers of looks depend on what was seen first. */
	private static long names(short[] a) {
		long h = 1;
		int last = -1, n = 0;
		for (short v : a) {
			if (v != last) n = name(last = v);
			h = h * 31 + n;
		}
		return h;
	}

	private static long caves(int[][] a) {
		long h = 1;
		if (a != null) for (int[] c : a) if (c != null) for (int v : c) h = h * 31 + (v >>> 16) * 7L + ((v & 0xFFFF) == 0 ? 0 : name((v & 0xFFFF) - 1));
		return h;
	}

	private static long hash(TileData d) {
		long h = hash(d.ground) * 7 + hash(d.water) * 11 + names(d.topLook) * 13 + names(d.sideLook) * 17 + java.util.Arrays.hashCode(d.topColor) * 19L + java.util.Arrays.hashCode(d.sideColor) * 23L + java.util.Arrays.hashCode(d.waterColor) * 29L;
		h += java.util.Arrays.hashCode(d.crown) * 37L + java.util.Arrays.hashCode(d.crownTint) * 41L + caves(d.hollow) * 43L + java.util.Arrays.hashCode(d.light) * 47L;
		// Trees whatever their order.
		for (int k = 0; k < d.trees.size(); k++) {
			int kind = d.trees.kind.getShort(k);
			long v = d.trees.pos.getInt(k) * 31L + d.trees.tints.getInt(kind) * 7L + name(d.trees.looks.getShort(kind)) * 1_000_003L;
			h += v * 0x9E3779B97F4A7C15L ^ v >>> 17;
		}
		return h;
	}

	private static long bytes(java.nio.ByteBuffer b) {
		long h = b.remaining();
		for (int i = b.position(); i < b.limit(); i++) h = h * 0x9E3779B97F4A7C15L + b.get(i);
		return h;
	}

	/** Places all over the world, each group of tiles in one piece as in the game. */
	private static int[] at(int i, int per, int size, int round) {
		int group = i / per, side = (int) Math.sqrt(per), k = i % per;
		return new int[]{Math.floorDiv(group * 30_011 + round * 400_000, size) * size + k % side * size, Math.floorDiv(group * -17_003 + round * 9_000, size) * size + k / side * size};
	}

	static void run(ServerLevel l) {
		String only = System.getProperty("lodtest.only");
		dev.seedhorizon.Noises.off = only.contains("oldnoise");
		// One thing over and over, for the profiler.
		if (only.contains("-ground") || only.contains("-caves") || only.contains("-trees") || only.contains("-tile")) {
			long end = System.nanoTime() + 14_000_000_000L;
			int n = 0;
			long t0 = cpu();
			var w = new SeedTerrain(l);
			Config.INSTANCE.caves = only.contains("-caves");
			for (; System.nanoTime() < end; n++) {
				int[] p = at(n, 9, 64, 7);
				if (only.contains("-ground")) w.placementGround(p[0], p[1]);
				else if (only.contains("-trees")) for (int k = 0; k < 16; k++) w.treesOf((p[0] >> 4) + k % 4, (p[1] >> 4) + k / 4);
				else if (only.contains("-tile")) Mesher.mesh(w.tile(p[0], p[1], 1, true, false, false), 1, 300_000, new Mesher.Layout(Mesher.COMPACT, true, false, 240, x -> -1)).free();
				else for (int k = 0; k < 16; k++) w.openBlocks((p[0] >> 4) + k % 4, (p[1] >> 4) + k / 4);
			}
			System.out.printf("LODTEST lab %s: %.2f ms each, %d of them%n", only, (cpu() - t0) / 1e6 / n, n);
			return;
		}
		Mesher.Layout layout = new Mesher.Layout(Mesher.COMPACT, true, false, 240, s -> -1);
		for (int round = 0; round < (only.contains("quick") ? 2 : 3); round++) {
			// The first rounds warm up, elsewhere.
			boolean show = round == (only.contains("quick") ? 1 : 2);
			int r = show ? 7 : round;
			Config.INSTANCE.caves = false;
			var a = new SeedTerrain(l);
			time(show, "exact ground", 36, i -> { int[] p = at(i, 9, 64, r); return hash(a.placementGround(p[0], p[1])); });
			var g = new SeedTerrain(l);
			for (int i = 0; i < 16; i++) { int[] p = at(i, 1, 64, r); for (int k = 0; k < 4; k++) g.groundOf((p[0] >> 6) - k % 2, (p[1] >> 6) - k / 2); }
			time(show, "trees per 16 chunk", 16, i -> {
				int[] p = at(i, 1, 64, r);
				long n = 0;
				for (int k = 0; k < 16; k++) n = n * 31 + g.treesOf((p[0] >> 4) - 2 + k % 4, (p[1] >> 4) - 2 + k / 4).size();
				return n;
			});
			var data = new TileData[40];
			for (int step : new int[]{1, 2, 4}) {
				var t = new SeedTerrain(l);
				time(show, "tile step " + step, step == 1 ? 36 : step == 2 ? 16 : 8, i -> { int[] p = at(i, step == 1 ? 9 : 4, 64 * step, r); return hash(data[i] = t.tile(p[0], p[1], step, true, false, step == 4)); });
				if (step < 4) time(show, "mesh step " + step, 16, i -> { var m = Mesher.mesh(data[i], step, 300_000, layout); long n = bytes(m.opaque) * 31 + (m.water == null ? 0 : bytes(m.water)); m.free(); return n; });
			}
			for (int step : new int[]{1, 2, 4, 8, 16, 32}) {
				var t = new SeedTerrain(l);
				time(show, (step <= 4 ? "draft step " : "tile step ") + step, 24, i -> { int[] p = at(i, 4, 64 * step, r); return hash(data[i] = t.tile(p[0], p[1], step, true, step <= 4, false)); });
				if (step == 4 || step == 16) time(show, "mesh step " + step, 16, i -> { var m = Mesher.mesh(data[i], step, 300_000, layout); long n = bytes(m.opaque) * 31 + (m.water == null ? 0 : bytes(m.water)); m.free(); return n; });
			}
			Config.INSTANCE.caves = true;
			var c = new SeedTerrain(l);
			for (int i = 0; i < 36; i++) { int[] p = at(i, 9, 64, r); for (int k = 0; k < 9; k++) c.groundOf((p[0] >> 6) - 1 + k % 3, (p[1] >> 6) - 1 + k / 3); }
			time(show, "caves", 36, i -> {
				int[] p = at(i, 9, 64, r);
				long n = 0;
				for (int k = 0; k < 16; k++) n = n * 31 + java.util.Arrays.deepHashCode(c.openBlocks((p[0] >> 4) + k % 4, (p[1] >> 4) + k / 4));
				return n;
			});
		}
	}

	static void run(ClientGameTestContext ctx) {
		Config.INSTANCE.enabled = false;
		ctx.runOnClient(mc -> mc.options.renderDistance().set(2));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			sp.getServer().runOnServer(s -> run(s.overworld()));
		}
	}
}
