package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;

/** The same views once as distant land and once as real chunks, to see and measure what still differs. */
final class SameTest {
	static void run(ClientGameTestContext ctx) {
		// x z yaw pitch and height above the ground
		String[] spots = System.getProperty("lodtest.spots", "0 0 0 35 50;1500 300 90 35 50;-2600 900 180 35 50;5200 -3100 0 35 50").split(";");
		var lands = new java.util.HashMap<String, net.minecraft.core.BlockPos>();
		int radius = Integer.getInteger("lodtest.stay", 10);
		String times = System.getProperty("lodtest.time", "noon");
		ctx.runOnClient(mc -> {
			mc.options.vignette().set(false);
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			Config.INSTANCE.fog = Config.Fog.OFF;
			Config.INSTANCE.auto = false;
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			var server = sp.getServer();
			server.runCommand("gamemode spectator @a");
			server.runCommand("gamerule advance_time false");
			if (System.getProperty("lodtest.dump") != null) {
				server.runOnServer(s -> {
					var d = new dev.seedhorizon.SeedTerrain(s.overworld()).tile(0, 0, 1, false);
					for (int z = 10; z < 50; z += 1) {
						var b = new StringBuilder("LODTEST z" + z + ":");
						for (int x = 0; x < 20; x++) {
							int i = dev.seedhorizon.TileData.idx(x, z);
							int[] c = d.hollow == null ? null : d.hollow[i];
							b.append(" ").append(d.ground[i]).append(c == null ? "" : "(" + ((c[0] >>> 20) - 2048) + ".." + ((c[c.length - 1] >>> 20) - 2048) + "x" + c.length + ")");
						}
						System.out.println(b);
					}
				});
				return;
			}
			int starts = Integer.getInteger("lodtest.starts", 0);
			if (starts > 0) for (var dim : java.util.List.of(net.minecraft.world.level.Level.OVERWORLD, net.minecraft.world.level.Level.END)) server.runOnServer(s -> {
				// Every place where something may stand, compared with what the game puts there.
				var l = s.getLevel(dim);
				var t = new dev.seedhorizon.SeedTerrain(l);
				var all = l.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
				var kinds = new java.util.TreeMap<String, int[]>();
				int places = 0, shown = 0;
				long mine = 0;
				for (int cz = -starts; cz <= starts; cz++) for (int cx = -starts; cx <= starts; cx++) {
					long a = System.nanoTime();
					var here = t.structures(cx, cz);
					mine += System.nanoTime() - a;
					if (here == null) continue;
					places++;
					var game = l.getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS).getAllStarts().values().stream()
						.filter(x -> dev.seedhorizon.SeedTerrain.shown(x.getStructure())).map(x -> all.getKey(x.getStructure()) + " " + x.getBoundingBox()).sorted().toList();
					for (var g : game) kinds.computeIfAbsent(g.split(" ")[0], k -> new int[3])[here.contains(g) ? 0 : 1]++;
					for (var h : here) if (!game.contains(h)) kinds.computeIfAbsent(h.split(" ")[0], k -> new int[3])[2]++;
					if (!game.equals(here)) {
						var gen = l.getChunkSource().getGenerator();
						int off = 0;
						for (int z = cz * 16 - 80; z < cz * 16 + 80; z += 3) for (int x = cx * 16 - 80; x < cx * 16 + 80; x += 3) {
							var type = net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG;
							int a2 = t.free(x, z, type), b2 = gen.getFirstFreeHeight(x, z, type, l, l.getChunkSource().randomState());
							if (a2 != dev.seedhorizon.SeedTerrain.UNSURE && (a2 != b2 || Math.abs(t.shownGround(x, z) - b2) > 12 && b2 > 63) && off++ < 12) System.out.println("LODTEST height at " + x + " " + z + ": " + a2 + " instead of " + b2 + ", estimate " + t.estimate(x, z, 1, 1, 1)[0] + ", shown " + t.shownGround(x, z));
						}
						System.out.println("LODTEST heights off: " + off);
					}
					if (!game.equals(here) && shown++ < 6) System.out.println("LODTEST starts differ at " + cx + " " + cz + ": game " + game + ", ours " + here);
				}
				System.out.println("LODTEST starts " + dim.identifier() + ": " + places + " places, ours took " + mine / 1000000 + " ms");
				kinds.forEach((k, n) -> System.out.println("LODTEST starts " + k + ": same " + n[0] + ", missing or elsewhere " + n[1] + ", too many " + n[2]));
			});
			if (starts > 0) return;
			server.runCommand("gamerule advance_weather false");
			server.runCommand("weather clear");
			if (System.getProperty("lodtest.spots", "").contains("@cave")) server.runCommand("effect give @a night_vision infinite 0 true");
			String pack = System.getProperty("lodtest.packs", "");
			if (!pack.isEmpty()) {
				ctx.runOnClient(mc -> Shaders.use(pack));
				ctx.waitTicks(40);
				System.out.println("LODTEST pack " + ctx.computeOnClient(mc -> Shaders.state()));
			}
			for (int real = 0; real < 2; real++) for (int i = 0; i < spots.length; i++) {
				boolean r = real == 1;
				String[] p = spots[i].split(" ");
				if (p[0].startsWith("@")) {
					// The nearest place of a biome instead of coordinates.
					int far = p[0].contains("+") ? Integer.parseInt(p[0].substring(p[0].indexOf('+') + 1)) : 0;
					var id = p[0].substring(1).split("[+]")[0];
					var land = lands.computeIfAbsent(id, name -> server.computeOnServer(l -> {
						// The nearest structure of a kind, seen from the south.
						if (name.startsWith("!")) {
							var all = l.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
							var kind = all.getOrThrow(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.STRUCTURE, net.minecraft.resources.Identifier.parse(name.substring(1))));
							var found = l.overworld().getChunkSource().getGenerator().findNearestMapStructure(l.overworld(), net.minecraft.core.HolderSet.direct(kind), net.minecraft.core.BlockPos.ZERO, 100, false);
							return found == null ? net.minecraft.core.BlockPos.ZERO : found.getFirst().offset(8, 0, 70);
						}
						// Outwards in squares of 128 blocks; the slow question for the height comes last.
						var t = new dev.seedhorizon.SeedTerrain(l.overworld());
						// The biggest dark hall around.
						if (name.equals("cave")) {
							var best = net.minecraft.core.BlockPos.ZERO;
							int most = 0;
							for (int c = 0; c < 400; c++) {
								var open = t.openBlocks(c % 20, c / 20, true);
								for (int q = 0; q < 256; q += 5) if (open[q] != null) for (int k = 0, run = 0; k < open[q].length; k++) {
									int y = (open[q][k] >>> 20) - 2048;
									run = k > 0 && y == (open[q][k - 1] >>> 20) - 2047 ? run + 1 : 1;
									if (run > most && y < 40) {
										most = run;
										best = new net.minecraft.core.BlockPos(c % 20 * 16 + q % 16, y - run / 2, c / 20 * 16 + q / 16);
									}
								}
							}
							return best;
						}
						for (int o = 0; o < 120; o++) for (int dz = -o; dz <= o; dz++) for (int dx = -o; dx <= o; dx += Math.abs(dz) == o ? 1 : Math.max(1, 2 * o)) {
							int ax = dx * 128 + 32, az = dz * 128 + 32;
							if (!l.overworld().getUncachedBiome(ax, 68, az).unwrapKey().map(k -> k.identifier().getPath().equals(name)).orElse(false)) continue;
							if (name.contains("ocean") || name.contains("swamp") || t.placementGround(ax - 32, az - 32)[32 * 64 + 32] > 65) return new net.minecraft.core.BlockPos(ax, 66, az);
						}
						return net.minecraft.core.BlockPos.ZERO;
					}));
					p[0] = "" + (land.getX() + far);
					p[1] = "" + land.getZ();
					spots[i] = String.join(" ", p);
					System.out.println("LODTEST same " + i + " " + id + " at " + p[0] + " " + p[1]);
				}
				int x = Integer.parseInt(p[0]), z = Integer.parseInt(p[1]);
				if (spots[i].contains("+cave")) throw new IllegalArgumentException();
				int depth = lands.containsKey("cave") && p.length > 5 ? lands.get("cave").getY() : 0;
				int y = p.length > 5 ? depth : server.computeOnServer(s -> new dev.seedhorizon.SeedTerrain(s.overworld()).placementGround(Math.floorDiv(x, 64) * 64, Math.floorDiv(z, 64) * 64)[(z & 63) * 64 + (x & 63)]);
				ctx.runOnClient(mc -> mc.options.renderDistance().set(r ? radius : Integer.getInteger("lodtest.part", 2)));
				server.runCommand(String.format(Locale.ROOT, "tp @a %d.5 %d %d.5 %s %s", x, p.length > 5 ? y + Integer.parseInt(p[4]) : Math.max(y, 63) + Integer.parseInt(p[4]), z, p[2], p[3]));
				ctx.waitTicks(20);
				long since = System.nanoTime();
				for (int w = 0; w < Integer.getInteger("lodtest.most", 600); w += 5) {
					if (ctx.computeOnClient(mc -> r ? mc.levelRenderer.hasRenderedAllSections() && mc.level.getChunkSource().getLoadedChunksCount() >= (2 * radius + 1) * (2 * radius + 1) * .8 : SeedHorizon.lods() != null && SeedHorizon.lods().unfinished == 0 && SeedHorizon.lods().extra == 0 && SeedHorizon.lods().reach >= SeedHorizon.lods().fullReach())) break;
					ctx.waitTicks(5);
				}
				System.out.println("LODTEST same " + i + (r ? " real" : " distant") + " after " + (System.nanoTime() - since) / 1000000000 + " s: " + ctx.computeOnClient(mc -> r ? mc.level.getChunkSource().getLoadedChunksCount() + " chunks" : SeedHorizon.lods().waiting()));
				ctx.waitTicks(r ? 30 : Integer.getInteger("lodtest.wait", 4));
				if (!r) System.out.println("LODTEST same " + i + " " + dev.seedhorizon.Cost.HOUSES.times.sum() + " times houses " + dev.seedhorizon.Cost.HOUSES.nanos.sum() / 1000000 + " ms, ground " + dev.seedhorizon.Cost.SHAPE.nanos.sum() / 1000000 + " ms, trees " + dev.seedhorizon.Cost.TREES.nanos.sum() / 1000000 + " ms, " + ctx.computeOnClient(mc -> SeedHorizon.lods().shown()));
				String[] count = System.getProperty("lodtest.count", "").split(" ");
				if (count.length > 2) server.runOnServer(l -> dev.seedhorizon.Compare.sources(l, count[0], Integer.parseInt(count[1]), Integer.parseInt(count[2]), 5));
				for (String t : times.split(",")) {
					server.runCommand("time set " + t);
					ctx.waitTicks(pack.isEmpty() ? 6 : 40);
					String shot = "lod-same-" + i + "-" + t + (r ? "-b-real" : "-a-lod");
					if (pack.isEmpty()) ctx.takeScreenshot(TestScreenshotOptions.of(shot).withSize(1200, 675));
					else ctx.takeScreenshot(shot);
				}
			}
		}
	}
}
