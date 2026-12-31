package dev.seedhorizon;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** How much of two folders of explored land is the same. */
public final class Compare {
	private Compare() {}

	public static String explored(Path real, Path taken) throws java.io.IOException {
		var a = new Explored(real);
		var b = new Explored(taken);
		int worst = 0, both = 0, missing = 0, columns = 0;
		int[] same = new int[8];
		long realBuilt = 0, takenBuilt = 0, realTrees = 0, takenTrees = 0, sameTrees = 0, colour = 0;
		String first = "";
		try (var all = Files.newDirectoryStream(real)) {
			for (var f : all) {
				var m = java.util.regex.Pattern.compile("(-?\\d+)\\D(-?\\d+)\\D").matcher(f.getFileName().toString().replaceFirst("^r\\.", "") + ".");
				if (!m.find() || f.toString().endsWith(".txt")) continue;
				int rx = Integer.parseInt(m.group(1)), rz = Integer.parseInt(m.group(2));
				for (int i = 0; i < 1024; i++) {
					var x = a.seen(rx * 32 + (i & 31), rz * 32 + (i >> 5));
					var y = b.seen(rx * 32 + (i & 31), rz * 32 + (i >> 5));
					if (x == null) continue;
					if (y == null) {
						missing++;
						continue;
					}
					both++;
					for (int c = 0; c < 256; c++) {
						columns++;
						if (x.ground[c] == y.ground[c]) same[0]++;
						else if (columns % 7 == 0 && worst++ % 97 == 0 && first.length() < 600) first += " [%d %d: %d/%d]".formatted((rx * 32 + (i & 31)) * 16 + (c & 15), (rz * 32 + (i >> 5)) * 16 + (c >> 4), x.ground[c], y.ground[c]);
						if (x.water[c] == y.water[c]) same[1]++;
						if (x.topLook[c] == y.topLook[c]) same[2]++;
						if (x.sideLook[c] == y.sideLook[c]) same[3]++;
						if (x.light[c] == y.light[c]) same[4]++;
						else {
							same[5] += Math.abs((x.light[c] >> 4 & 15) - (y.light[c] >> 4 & 15));
							same[6] += Math.abs((x.light[c] & 15) - (y.light[c] & 15));
						}
						int p = x.topColor[c], q = y.topColor[c];
						colour += Math.abs((p >> 16 & 255) - (q >> 16 & 255)) + Math.abs((p >> 8 & 255) - (q >> 8 & 255)) + Math.abs((p & 255) - (q & 255));
					}
					realBuilt += x.build == null ? 0 : x.build.length / 5;
					takenBuilt += y.build == null ? 0 : y.build.length / 5;
					realTrees += x.trees.size();
					takenTrees += y.trees.size();
					var set = new it.unimi.dsi.fastutil.ints.IntOpenHashSet(x.trees.pos.toIntArray());
					for (int k = 0; k < y.trees.size(); k++) if (set.contains(y.trees.pos.getInt(k))) sameTrees++;
				}
			}
		}
		double n = Math.max(1, columns) / 100.0;
		return "%d chunks in both, %d missing; the same: ground %.2f%%, water %.2f%%, top %.2f%%, side %.2f%%, light %.2f%% (off by %.2f sky, %.2f lamps); colour off by %.1f of 255; built faces %d/%d, blocks of trees %d/%d, same place %d; %s".formatted(both, missing, same[0] / n, same[1] / n, same[2] / n, same[3] / n, same[4] / n, same[5] / n / 100, same[6] / n / 100, colour / 3.0 / Math.max(1, columns), realBuilt, takenBuilt, realTrees, takenTrees, sameTrees, first);
	}

	/** For every chunk around: how many blocks of a kind the server has, whether the player's game has them, too, and what was recorded of it. */
	public static void sources(net.minecraft.server.MinecraftServer server, String block, int cx, int cz, int r) {
		var b = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse(block));
		var here = net.minecraft.client.Minecraft.getInstance().level;
		for (int z = cz - r; z <= cz + r; z++) {
			var row = new StringBuilder("LODTEST sources ");
			for (int x = cx - r; x <= cx + r; x++) {
				var real = server.overworld().getChunkSource().getChunkNow(x, z);
				var mine = here.getChunkSource().getChunkNow(x, z);
				var e = SeedHorizon.explored().seen(x, z);
				row.append(String.format("%6s/%6s/%s", real == null ? "-" : "" + count(real, b), mine == null ? "-" : "" + count(mine, b), e == null ? "seed " : e.build == null ? "bare " : "built"));
			}
			System.out.println(row);
		}
	}

	private static int count(net.minecraft.world.level.chunk.LevelChunk c, net.minecraft.world.level.block.Block b) {
		int[] n = {0};
		for (var s : c.getSections()) s.getStates().count((state, k) -> { if (state.is(b)) n[0] += k; });
		return n[0];
	}
}
