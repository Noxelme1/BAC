package dev.seedhorizon.probe;

import dev.seedhorizon.Config;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** probe.check=chunks: how long the game itself takes for new chunks, and what comes out, as a number to compare with another start. */
final class Chunks {
	private Chunks() {}

	@SuppressWarnings("unchecked")
	static void run(ServerLevel level) throws Exception {
		Config.INSTANCE.enabled = false;
		dev.seedhorizon.gen.SideBySide.off = System.getProperty("probe.vanilla", "").contains("side");
		dev.seedhorizon.gen.SurfacePlan.off = System.getProperty("probe.vanilla", "").contains("rules");
		// Until the distant land and all that has come to rest.
		var os = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
		int waited = 0;
		for (int calm = 0; calm < 3 && waited < 90; waited++) {
			long before = os.getProcessCpuTime();
			Thread.sleep(1000);
			calm = os.getProcessCpuTime() - before < 800_000_000L ? calm + 1 : 0;
		}
		System.out.println("PROBE chunks at rest after " + waited + " s");
		int n = Integer.getInteger("probe.chunks", 24);
		one(level, "warm", 30000, 30000, 16, ChunkStatus.CARVERS, false);
		one(level, "warm", 31000, 30000, 8, ChunkStatus.FULL, false);
		for (int i = 0; i < 3; i++) one(level, "land " + i, 500 + i * 700, -900 + i * 1100, n, ChunkStatus.CARVERS, true);
		for (int i = 0; i < 2; i++) one(level, "full " + i, -800 - i * 600, 700 + i * 900, n * 2 / 3, ChunkStatus.FULL, true);
		for (var other : new net.minecraft.resources.ResourceKey[]{net.minecraft.world.level.Level.NETHER, net.minecraft.world.level.Level.END}) for (int i = 0; i < 2; i++)
			one(level.getServer().getLevel(other), (other == net.minecraft.world.level.Level.END ? "end " : "nether ") + i, 100 + i * 300, 200 - i * 500, n * 2 / 3, ChunkStatus.CARVERS, true);
	}

	private static void one(ServerLevel level, String name, int x0, int z0, int n, ChunkStatus to, boolean tell) throws Exception {
		var os = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
		var all = new ArrayList<CompletableFuture<ChunkResult<ChunkAccess>>>();
		long cpu = os.getProcessCpuTime(), t = System.nanoTime();
		var cache = level.getChunkSource();
		// A ticket of its own, as those of single questions run out after a tick.
		level.getServer().submit(() -> {
			for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) cache.addRegionTicket(TicketType.FORCED, new ChunkPos(x0 + x, z0 + z), to == ChunkStatus.FULL ? 0 : -2, new ChunkPos(x0 + x, z0 + z));
		}).get();
		for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) all.add(cache.getChunkFuture(x0 + x, z0 + z, to, true));
		CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).get(200, TimeUnit.SECONDS);
		t = System.nanoTime() - t;
		cpu = os.getProcessCpuTime() - cpu;
		long hash = 0, top = 0;
		int bad = 0;
		var where = new StringBuilder();
		for (var f : all) {
			var c = f.join().orElse(null);
			if (c == null) {
				bad++;
				continue;
			}
			long h = 1, m = 1;
			for (var s : c.getSections()) for (int i = 0; i < 4096; i++) h = h * 1000003 + Block.getId(s.getBlockState(i & 15, i >> 8, i >> 4 & 15));
			for (int i = 0; i < 256; i++) m = m * 31 + c.getHeight(Heightmap.Types.WORLD_SURFACE_WG, i & 15, i >> 4);
			hash = hash * 31 + h;
			top = top * 31 + m;
			where.append(Long.toHexString(h & 0xFFFF)).append(' ');
		}
		if (tell) System.out.println("PROBE chunks " + name + ": " + n * n + " in " + t / 1_000_000 + " ms, " + Math.round(n * n * 1e9 / t) + " a second, CPU " + cpu / 1_000_000 + " ms, missing " + bad + ", blocks " + Long.toHexString(hash) + " heights " + Long.toHexString(top));
		if (tell && System.getProperty("probe.dump") != null) java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("probe.dump") + "-" + name.replace(' ', '-') + ".txt"), where);
	}
}
