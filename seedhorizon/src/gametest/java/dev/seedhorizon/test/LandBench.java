package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.Rules;
import dev.seedhorizon.SeedTerrain;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Works out land without starting the game: no window, little memory. -Plodtest.only=land, -Pflags="-Dland.pack=file.zip". */
public class LandBench implements PreLaunchEntrypoint {
	@Override public void onPreLaunch() {
		if (!"land".equals(System.getProperty("lodtest.only"))) return;
		int code = 1;
		try {
			run();
			code = 0;
		} catch (Throwable t) {
			t.printStackTrace(System.out);
		}
		System.out.flush();
		Runtime.getRuntime().halt(code);
	}

	private static void say(String s) { System.out.println("LODTEST " + s); }

	@SuppressWarnings("unchecked")
	private static void run() throws Exception {
		net.minecraft.SharedConstants.tryDetectVersion();
		net.minecraft.server.Bootstrap.bootStrap();
		// Fabric leaves this to the start of the game.
		try {
			var freeze = net.minecraft.core.registries.BuiltInRegistries.class.getDeclaredMethod("freeze");
			freeze.setAccessible(true);
			freeze.invoke(null);
		} catch (NoSuchMethodException e) {
			for (var f : net.minecraft.core.registries.BuiltInRegistries.class.getDeclaredFields()) if (f.getType().getSimpleName().equals("BuiltinRegistryBuilder")) {
				var freeze = f.getType().getDeclaredMethod("freeze");
				freeze.setAccessible(true);
				f.setAccessible(true);
				freeze.invoke(f.get(null));
			}
		}
		String pack = System.getProperty("land.pack");
		Supplier<CloseableResourceManager> from = () -> {
			var packs = new java.util.ArrayList<PackResources>();
			packs.add(ServerPacksSource.createVanillaPackSource().fullResources());
			if (pack != null) new FilePackResources.FileResourcesSupplier(Path.of(pack)).openResources(new PackLocationInfo("local", Component.literal("local"), PackSource.WORLD, Optional.empty()),
				new net.minecraft.server.packs.repository.Pack.Metadata(Component.literal("local"), net.minecraft.server.packs.repository.PackCompatibility.COMPATIBLE, net.minecraft.world.flag.FeatureFlagSet.of(), List.of())).forEach(packs::add);
			return new MultiPackResourceManager(PackType.SERVER_DATA, packs);
		};
		var load = Rules.class.getDeclaredMethod("load", List.class, Supplier.class);
		load.setAccessible(true);
		var reg = ((CompletableFuture<RegistryAccess>) load.invoke(null, RegistryDataLoader.WORLD_REGISTRIES, from)).join();
		var stem = reg.lookup(Registries.LEVEL_STEM).map(r -> r.getValue(LevelStem.OVERWORLD)).orElse(null);
		if (stem == null) stem = WorldPresets.createNormalWorldDimensions(reg).get(LevelStem.OVERWORLD).orElseThrow();
		var gen = stem.generator();
		long seed = 12345;
		var make = Rules.class.getDeclaredMethod("random", RegistryAccess.class, net.minecraft.world.level.chunk.ChunkGenerator.class, long.class);
		make.setAccessible(true);
		var height = LevelHeightAccessor.create(gen.getMinY(), gen.getGenDepth());
		var random = (RandomState) make.invoke(null, reg, gen, seed);
		Config.INSTANCE.structures = false;
		long t = System.nanoTime();
		var land = new SeedTerrain(new Rules(seed, reg, gen, random, stem.type().value(), null));
		say("setup " + (System.nanoTime() - t) / 1_000_000 + " ms, from " + gen.getMinY() + " up " + gen.getGenDepth());
		say(land.kind());

		// Against the game's own first free block.
		var dice = new java.util.Random(3);
		int off = 0, far = 0, most = 0, n = Integer.getInteger("land.columns", 60);
		var worst = new StringBuilder();
		int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
		long game = 0, ours = 0;
		for (int i = 0; i < n; i++) {
			int x = dice.nextInt(40000) - 20000, z = dice.nextInt(40000) - 20000;
			long a = System.nanoTime();
			var column = gen.getBaseColumn(x, z, height, random);
			int real = gen.getMinY() + gen.getGenDepth();
			// Null is rock that nobody has given a surface yet.
			for (net.minecraft.world.level.block.state.BlockState b; real > gen.getMinY() && (b = column.getBlock(real - 1)) != null && (b.isAir() || !b.getFluidState().isEmpty()); ) real--;
			long b = System.nanoTime();
			int got = land.heights(x, z, 1, 1, 1)[0], d = Math.abs(got - real);
			game += b - a;
			ours += System.nanoTime() - b;
			low = Math.min(low, real);
			high = Math.max(high, real);
			if (d > 0) off++;
			if (d > 3) {
				far++;
				if (worst.length() < 400) worst.append(' ').append(x).append(',').append(z).append(": ").append(real).append("->").append(got);
			}
			most = Math.max(most, d);
		}
		say("ground " + low + ".." + high + ", other " + off + " of " + n + ", more than 3 off " + far + ", most " + most + ", game " + game / 1000 / n + " us, ours " + ours / 1000 / n + " us per column" + worst);

		if (Boolean.getBoolean("land.short")) return;
		for (int step : new int[]{1, 2, 4, 8, 32, 128}) {
			long sum = 0;
			int k = 0, from2 = 2;
			for (int i = 0; i < from2 + 4; i++) {
				int x = Math.floorDiv(dice.nextInt(40000) - 20000, 64 * step) * 64 * step, z = Math.floorDiv(dice.nextInt(40000) - 20000, 64 * step) * 64 * step;
				long a = System.nanoTime();
				land.heights(x, z, step, 66, 66);
				if (i >= from2) {
					sum += System.nanoTime() - a;
					k++;
				}
			}
			say("heights step " + step + ": " + sum / k / 1000 + " us");
		}
		// Everything a near tile is made of. Colours, and thus trees, need the game's textures and thus its window.
		var holes = SeedTerrain.class.getDeclaredField("caves");
		holes.setAccessible(true);
		var get = holes.getType().getDeclaredMethod("get", int.class, int.class);
		get.setAccessible(true);
		var caves = holes.get(land);
		String[] names = {"surface", "caves", "biomes"};
		long[] sums = new long[names.length];
		int areas = Integer.getInteger("land.areas", 8);
		for (int i = -3; i < areas; i++) {
			int ax = dice.nextInt(600) - 300, az = dice.nextInt(600) - 300;
			for (int k = 0; k < names.length; k++) {
				int way = k;
				Runnable work = () -> {
					try {
						switch (way) {
							case 0 -> land.groundOf(ax, az);
							case 1 -> get.invoke(caves, ax, az);
							default -> land.coverAt(ax * 64 + 3, az * 64 + 3);
						}
					} catch (ReflectiveOperationException e) {
						throw new RuntimeException(e.getCause());
					}
				};
				long a = System.nanoTime();
				work.run();
				if (i >= 0) sums[k] += System.nanoTime() - a;
			}
		}
		for (int k = 0; k < names.length; k++) say(names[k] + " of 64x64: " + sums[k] / areas / 1000 + " us");
		say(land.biomesWrong(2048));
	}
}
