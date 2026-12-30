package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** The same view as distant land and as real chunks. lodtest.spots: x,y,z,yaw,pitch;... */
final class LookTest {
	/** Compares every block our structures would have in a few chunks with the real ones. */
	private static void blocks(net.minecraft.server.level.ServerLevel l, net.minecraft.world.level.levelgen.structure.BoundingBox b, String name) {
		var t = new dev.seedhorizon.SeedTerrain(l);
		int same = 0, other = 0, none = 0;
		var odd = new java.util.TreeMap<String, Integer>();
		var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
		for (int cz = b.minZ() >> 4; cz <= b.maxZ() >> 4; cz++) for (int cx = b.minX() >> 4; cx <= b.maxX() >> 4; cx++) {
			var h = t.darkOf(cx, cz);
			if (h == null) h = t.houseOf(cx, cz);
			if (h == null) { none++; continue; }
			var c = l.getChunk(cx, cz);
			for (int y = b.minY(); y <= b.maxY(); y++) for (int i = 0; i < 256; i++) {
				var s = h.apply(new int[]{i & 15, y, i >> 4});
				if (s == null) continue;
				var r = c.getBlockState(pos.set(cx * 16 + (i & 15), y, cz * 16 + (i >> 4)));
				if (r.getBlock() == s.getBlock()) same++;
				else {
					other++;
					odd.merge(s.getBlock().getName().getString() + " is " + r.getBlock().getName().getString(), 1, Integer::sum);
				}
			}
		}
		System.out.println("LODTEST look blocks " + name + ": " + same + " same, " + other + " other, " + none + " chunks without; " + odd.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(6).toList());
	}

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(3);
			mc.options.simulationDistance().set(5);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(30);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "2"));
			Config.INSTANCE.auto = Config.INSTANCE.refine = false;
			Config.INSTANCE.bend(0);
			if (System.getProperty("lodtest.fog") != null) Config.INSTANCE.fog = Config.Fog.valueOf(System.getProperty("lodtest.fog"));
			if (System.getProperty("lodtest.distance") != null) Config.INSTANCE.distance = Integer.getInteger("lodtest.distance");
			mc.options.fov().set(Integer.getInteger("lodtest.fov", mc.options.fov().get()));
		});
		ctx.getInput().resizeWindow(Integer.getInteger("lodtest.wide", 1920), Integer.getInteger("lodtest.wide", 1920) * 9 / 16);
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "effect give @a night_vision infinite 0 true", "time set " + System.getProperty("lodtest.time", "3000")}) sp.getServer().runCommand(c);
			ctx.getInput().resizeWindow(Integer.getInteger("lodtest.wide", 1920), Integer.getInteger("lodtest.wide", 1920) * 9 / 16);
			String[] spots = System.getProperty("lodtest.spots").split(";");
			for (int i = 0; i < spots.length; i++) {
				String to = spots[i].replace(',', ' ');
				if (to.startsWith("+")) {
					// +structure,blocks away from its middle to the west,higher than its middle,yaw,pitch
					String[] w = spots[i].substring(1).split(",");
					to = sp.getServer().computeOnServer(s -> {
						var l = s.overworld();
						var all = l.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
						var kind = all.getOrThrow(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.STRUCTURE, net.minecraft.resources.Identifier.withDefaultNamespace(w[0])));
						// Near a place where its biome is; badlands are far apart.
						var near = l.findClosestBiome3d(b -> kind.value().biomes().contains(b), new net.minecraft.core.BlockPos(0, 64, 0), 20000, 64, 64);
						var found = l.getChunkSource().getGenerator().findNearestMapStructure(l, net.minecraft.core.HolderSet.direct(kind), near == null ? net.minecraft.core.BlockPos.ZERO : near.getFirst(), 100, false);
						if (found == null) return "0 200 0 0 0";
						var at = found.getFirst();
						var start = l.getChunk(at.getX() >> 4, at.getZ() >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS).getStartForStructure(kind.value());
						var b = start.getBoundingBox();
						System.out.println("LODTEST look box " + w[0] + " " + b);
						blocks(l, b, w[0]);
						var m = b.getCenter();
						return m.getX() - Integer.parseInt(w[1]) + " " + (m.getY() + Integer.parseInt(w[2])) + " " + m.getZ() + " " + w[3] + " " + w[4];
					});
					System.out.println("LODTEST look " + spots[i] + ": " + to);
				} else if (Character.isLetter(to.charAt(0))) {
					// biome,height above the ground,yaw,pitch
					String[] w = spots[i].split(",");
					to = sp.getServer().computeOnServer(s -> {
						var l = s.overworld();
						var at = l.findClosestBiome3d(b -> b.is(net.minecraft.resources.Identifier.withDefaultNamespace(w[0])), new net.minecraft.core.BlockPos(0, 64, 0), 6400, 32, 64).getFirst();
						l.getChunk(at.getX() >> 4, at.getZ() >> 4);
						int y = Math.max(63, l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ()));
						return at.getX() + " " + (y + Integer.parseInt(w[1])) + " " + at.getZ() + " " + w[2] + " " + w[3];
					});
					System.out.println("LODTEST look " + spots[i] + ": " + to);
				}
				sp.getServer().runCommand("tp @a " + to);
				for (int rd : new int[]{3, 18}) {
					ctx.runOnClient(mc -> mc.options.renderDistance().set(rd));
					ctx.waitTicks(60);
					for (int k = 0; k < 900 && ctx.computeOnClient(mc -> SeedHorizon.lods().busy() || SeedHorizon.lods().improving() > 0); k++) ctx.waitTick();
					if (rd > 3) {
						for (int k = 0, last = -1, calm = 0; k < 1500 && calm < 100; k++) {
							ctx.waitTick();
							int n = ctx.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount());
							calm = n == last ? calm + 1 : 0;
							last = n;
						}
					}
					ctx.waitTicks(40);
					ctx.takeScreenshot("lod-look-" + i + (rd == 3 ? "-far" : "-real"));
				}
			}
		}
	}
}
