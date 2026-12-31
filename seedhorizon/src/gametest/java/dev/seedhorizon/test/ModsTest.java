package dev.seedhorizon.test;

import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;

/** Pictures of the horizon in worlds of terrain mods, and how long it takes to get there. */
final class ModsTest {
	/** Seed and world type from the command line. Some mods come with a type of their own. */
	static void world(WorldCreationUiState u) {
		String seed = System.getProperty("lodtest.seed", "1234");
		u.setSeed(seed.startsWith("@") ? UpTest.read(seed.substring(1)) : seed);
		String type = System.getProperty("lodtest.preset", "");
		if (!type.isEmpty()) u.setWorldType(java.util.stream.Stream.concat(u.getNormalPresetList().stream(), u.getAltPresetList().stream()).filter(w -> w.preset().getRegisteredName().equals(type)).findFirst().orElseThrow());
		// A certain place of the real earth: latitude,longitude,metres per block.
		String place = System.getProperty("lodtest.place", "");
		if (!place.isEmpty()) u.updateDimensions((registries, dims) -> {
			var ops = net.minecraft.resources.RegistryOps.create(com.mojang.serialization.JsonOps.INSTANCE, registries);
			var gen = net.minecraft.world.level.chunk.ChunkGenerator.CODEC.encodeStart(ops, dims.overworld()).getOrThrow().getAsJsonObject();
			var at = place.split(",");
			for (var o : new com.google.gson.JsonObject[]{gen.getAsJsonObject("settings"), gen.getAsJsonObject("biome_source").getAsJsonObject("settings")}) {
				o.addProperty("spawn_latitude", Double.parseDouble(at[0]));
				o.addProperty("spawn_longitude", Double.parseDouble(at[1]));
				o.addProperty("world_scale", Double.parseDouble(at[2]));
				o.addProperty("enable_roads", true);
				o.addProperty("enable_buildings", true);
			}
			System.out.println("LODTEST place " + gen.getAsJsonObject("settings"));
			return dims.replaceOverworldGenerator(registries, net.minecraft.world.level.chunk.ChunkGenerator.CODEC.parse(ops, gen).getOrThrow());
		});
	}

	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			Mine.use(mc);
			mc.options.renderDistance().set(8);
			mc.options.framerateLimit().set(Integer.getInteger("lodtest.cap", 260));
			mc.options.simulationDistance().set(5);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		// Like on a server, where only the seed is known from whoever runs it.
		boolean remote = "server".equals(System.getProperty("lodtest.part"));
		SeedHorizon.pretendRemote = remote;
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			int wide = Integer.getInteger("lodtest.wide", 0);
			if (wide > 0) ctx.getInput().resizeWindow(wide, wide * 9 / 16);
			long start = System.nanoTime();
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set 2000"}) sp.getServer().runCommand(c);
			if (remote) {
				ctx.waitTicks(60);
				System.out.println("LODTEST mods before the seed: " + ctx.computeOnClient(mc -> dev.seedhorizon.ServerSeed.seed() + ", " + (SeedHorizon.lods() == null ? "nothing" : SeedHorizon.lods().waiting())));
				// Either the player types it in, or the server tells the mod like our plugin does.
				if (Boolean.getBoolean("lodtest.given")) sp.getServer().runOnServer(server -> { for (var p : server.getPlayerList().getPlayers()) net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, given(p.level().getSeed() + Integer.getInteger("lodtest.off", 0))); });
				else ctx.runOnClient(mc -> mc.player.connection.sendCommand("seedhorizon seed " + System.getProperty("lodtest.seed", "1234")));
				for (int i = 0; i < 60 && ctx.computeOnClient(mc -> dev.seedhorizon.ServerSeed.seed()) == null; i++) ctx.waitTicks(10);
				System.out.println("LODTEST mods seed accepted: " + ctx.computeOnClient(mc -> dev.seedhorizon.ServerSeed.seed()));
			}
			int ground = ctx.computeOnClient(mc -> (int) mc.player.getY()), x = ctx.computeOnClient(mc -> mc.player.getBlockX()), z = ctx.computeOnClient(mc -> mc.player.getBlockZ());
			String[] looks = {(ground + 60) + " ~ 30 8", (ground + 60) + " ~ 200 12", (ground + 700) + " ~ 90 25", "10000 ~ 0 60"};
			for (int i = 0; i < looks.length; i++) {
				var l = looks[i].split(" ");
				sp.getServer().runCommand("tp @a " + x + " " + l[0] + " " + z + " " + l[2] + " " + l[3]);
				for (int s = 0; s < (Integer.getInteger("lodtest.wait", 0) > 0 ? 1 : i == 0 ? 12 : 5); s++) {
					ctx.waitTicks(100);
					System.out.println("LODTEST mods look " + i + " after " + (System.nanoTime() - start) / 1000000000 + " s: " + ctx.computeOnClient(mc -> mc.getFps() + " fps, " + (SeedHorizon.lods() == null ? "nothing" : SeedHorizon.lods().waiting())));
					if (i == 0 && s == 1) ctx.takeScreenshot("lod-mods-early");
				}
				int most = Integer.getInteger("lodtest.wait", 0);
				if (most > 0) {
					long t = System.nanoTime();
					for (int calm = 0; calm < 5 && System.nanoTime() - t < most * 1_000_000_000L; calm = ctx.computeOnClient(mc -> SeedHorizon.lods().busy()) ? 0 : calm + 1) ctx.waitTicks(10);
					System.out.println("LODTEST mods look " + i + " waited " + (System.nanoTime() - t) / 1000000000 + " s more: " + ctx.computeOnClient(mc -> SeedHorizon.lods().waiting()));
				}
				ctx.takeScreenshot("lod-mods-" + i);
				if (i == 1) for (int d = 0; d <= 120; d += 24) {
					int px = x + d, pz = z - d / 2;
					System.out.println("LODTEST mods colour " + d + ": " + ctx.computeOnClient(mc -> colour(mc, px, pz)));
				}
			}
		}
	}

	private static net.minecraft.network.protocol.common.custom.CustomPacketPayload given(long seed) {
		try {
			var c = Class.forName("dev.seedhorizon.GivenSeed").getDeclaredConstructor(long.class);
			c.setAccessible(true);
			return (net.minecraft.network.protocol.common.custom.CustomPacketPayload) c.newInstance(seed);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Biome and tint of the grass in a real chunk and in ours. */
	private static String colour(net.minecraft.client.Minecraft mc, int x, int z) {
		try {
			int y = mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1;
			var p = new net.minecraft.core.BlockPos(x, y, z);
			var b = mc.level.getBiome(p);
			String real = mc.level.getBlockState(p) + " " + b.getRegisteredName() + " %06x averaged %06x".formatted(b.value().getGrassColor(x, z) & 0xFFFFFF, net.minecraft.client.renderer.BiomeColors.getAverageGrassColor(mc.level, p) & 0xFFFFFF);
			var terrain = AlpinaTest.get(SeedHorizon.lods(), "terrain");
			var m = terrain.getClass().getDeclaredMethod("area", int.class, int.class, boolean.class);
			m.setAccessible(true);
			var a = m.invoke(terrain, x & ~63, z & ~63, true);
			var ours = (net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>[]) AlpinaTest.get(a, "biomes");
			var o = ours[(z & 63) / 4 * 16 + (x & 63) / 4];
			return real + " | ours " + o.getRegisteredName() + " %06x".formatted(o.value().getGrassColor(0, 0) & 0xFFFFFF);
		} catch (Exception e) {
			return e.toString();
		}
	}
}
