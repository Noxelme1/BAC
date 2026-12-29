package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.Heightmap;

/** Deep below the ground: distant land must not stand among real chunks at any height, and trial chambers must be whole where somebody has been before. */
final class DarkTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(8);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(60);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			Config.INSTANCE.pixels = 2;
		});
		ctx.getInput().resizeWindow(1920, 1080);
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "time set noon", "effect give @a minecraft:night_vision infinite 0 true"}) sp.getServer().runCommand(c);
			if ("rooms".equals(System.getProperty("lodtest.part"))) {
				rooms(ctx, sp);
				return;
			}
			// The highest land around: there the surface is far above every cave.
			var high = sp.getServer().computeOnServer(s -> {
				var l = s.overworld();
				var t = new dev.seedhorizon.SeedTerrain(l);
				BlockPos best = BlockPos.ZERO;
				for (int x = -3000; x < 3000; x += 100) for (int z = -3000; z < 3000; z += 100) {
					int y = t.shownGround(x, z);
					if (y > best.getY() && y < 120) best = new BlockPos(x, y, z);
				}
				return best;
			});
			sp.getServer().runCommand("tp @a " + high.getX() + " " + (high.getY() + 20) + " " + high.getZ() + " -90 5");
			ctx.waitTicks(200);
			for (int y = high.getY() - 110; y >= Math.max(-60, high.getY() - 170); y -= 8) {
				sp.getServer().runCommand("tp @a " + high.getX() + " " + y + " " + high.getZ() + " -90 5");
				ctx.waitTicks(80);
				int at = y;
				System.out.println("LODTEST dark height " + y + ", surface " + (high.getY() - y) + " blocks above: " + ctx.computeOnClient(mc -> open(high)) + " of 49 chunks around show distant land");
				ctx.takeScreenshot("lod-dark-height" + (100 + at));
			}
		}
	}

	private static void rooms(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp) {
			var room = sp.getServer().computeOnServer(s -> {
				var l = s.overworld();
				var kind = l.registryAccess().lookupOrThrow(Registries.STRUCTURE).listElements().filter(h -> h.key().identifier().equals(Identifier.withDefaultNamespace("trial_chambers"))).findFirst().orElseThrow();
				var hit = l.getChunkSource().getGenerator().findNearestMapStructure(l, net.minecraft.core.HolderSet.direct(kind), new BlockPos(5000, 0, 5000), 60, false);
				var p = hit.getFirst();
				var start = l.getChunk(p.getX() >> 4, p.getZ() >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS).getStartForStructure(kind.value());
				System.out.println("LODTEST dark chambers " + start.getBoundingBox());
				return start.getBoundingBox().getCenter();
			});
			// First as nobody has been there, then after a visit: half of it is too far away for real chunks.
			int[][] sides = {{-150, 0, -90}, {150, 0, 90}, {0, -150, 0}, {0, 150, 180}};
			for (String when : new String[]{"new", "visited"}) {
				for (int[] a : sides) {
					sp.getServer().runCommand("tp @a " + (room.getX() + a[0]) + " " + room.getY() + " " + (room.getZ() + a[1]) + " " + a[2] + " 0");
					ctx.waitTicks(60);
					for (int i = 0; i < 1200 && ctx.computeOnClient(mc -> SeedHorizon.lods().missing + SeedHorizon.lods().unfinished > 0 || SeedHorizon.lods().queued() > 0); i++) ctx.waitTick();
					ctx.waitTicks(30);
					ctx.takeScreenshot("lod-dark-chambers-" + when + "-" + a[2]);
					var here = new BlockPos(room.getX() + a[0], 0, room.getZ() + a[1]);
					System.out.println("LODTEST dark arrived " + when + " " + a[2] + ": " + ctx.computeOnClient(mc -> open(here)) + " of 49 chunks around show distant land");
				}
				if (when.equals("visited")) break;
				sp.getServer().runCommand("tp @a " + room.getX() + " " + room.getY() + " " + room.getZ() + " -90 0");
				ctx.waitTicks(400);
				ctx.takeScreenshot("lod-dark-chambers-inside");
			}
	}

	private static int open(BlockPos at) {
		try {
			var m = dev.seedhorizon.LodRenderer.class.getDeclaredMethod("covered", int.class, int.class, int.class, boolean.class);
			m.setAccessible(true);
			int n = 0;
			for (int z = -3; z <= 3; z++) for (int x = -3; x <= 3; x++) if (!(boolean) m.invoke(null, (at.getX() >> 4) + x, (at.getZ() >> 4) + z, 1, true)) n++;
			return n;
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}
}
