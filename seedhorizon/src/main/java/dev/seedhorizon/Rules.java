package dev.seedhorizon;

import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.event.registry.DynamicRegistries;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** What generates a world. For the own world it is taken from the running game; for one on a server it is put together from the seed. */
public record Rules(long seed, RegistryAccess registries, ChunkGenerator gen, RandomState random, DimensionType type, Level level) implements LevelHeightAccessor {
	private static CompletableFuture<RegistryAccess> vanilla, modded;
	/** Whose data turned out to fit the server the player is on. */
	private static volatile RegistryAccess fitting;

	public static Rules of(ServerLevel l) {
		return new Rules(l.getSeed(), l.registryAccess(), l.getChunkSource().getGenerator(), l.getChunkSource().randomState(), l.dimensionType(), l);
	}

	/** Servers only send what a client needs, which is not how biomes look inside. So load the game's own data like for a new world. Null inside if the mods here do not work without their own data. */
	public static synchronized CompletableFuture<RegistryAccess> vanilla() {
		if (vanilla == null) vanilla = load(RegistryDataLoader.WORLD_REGISTRIES, () -> new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource().fullResources()))).exceptionally(e -> {
			SeedHorizon.LOG.info("The mods here need their own data, so there is no land without them");
			SeedHorizon.LOG.debug("", e);
			return null;
		});
		return vanilla;
	}

	/** The same with what the player's own mods change, as a server with a mod for the land mostly needs it here, too. Null inside without such mods. */
	private static synchronized CompletableFuture<RegistryAccess> modded() {
		if (modded == null) modded = CompletableFuture.supplyAsync(() -> {
			var packs = open();
			// Everything else in there would not change where the land is.
			for (String dir : new String[]{"dimension", "worldgen/noise_settings", "worldgen/density_function", "worldgen/noise", "worldgen/multi_noise_biome_source_parameter_list", "worldgen/biome"})
				if (packs.listResources(dir, p -> p.getPath().endsWith(".json")).values().stream().anyMatch(r -> !r.sourcePackId().equals("vanilla"))) return packs;
			packs.close();
			return null;
		}, Util.backgroundExecutor()).thenCompose(packs -> packs == null ? CompletableFuture.<RegistryAccess>completedFuture(null) : load(DynamicRegistries.getWorldRegistries(), () -> packs)).thenApply(Rules::stitched).exceptionally(e -> {
			SeedHorizon.LOG.warn("Cannot load what the mods change about the land", e);
			return null;
		});
		return modded;
	}

	/** Lithostitched changes villages and the like when a server starts, on behalf of many mods. Here no server does. */
	private static RegistryAccess stitched(RegistryAccess r) {
		if (r == null || !FabricLoader.getInstance().isModLoaded("lithostitched")) return r;
		try {
			var dimensions = WorldPresets.createNormalWorldDimensions(r).bake(r.lookupOrThrow(Registries.LEVEL_STEM)).dimensions();
			Class.forName("dev.worldgen.lithostitched.impl.worldgen.modifier.internal.ModifierManager").getMethod("applyModifiers", RegistryAccess.class, net.minecraft.core.Registry.class).invoke(null, r, dimensions);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot apply what Lithostitched changes about the land", e);
		}
		return r;
	}

	/** The packs a new world would have, and those the player got from a server and put into our folder. Mods only add theirs where there is a folder. */
	private static CloseableResourceManager open() {
		var own = FabricLoader.getInstance().getGameDir().resolve("seedhorizon").resolve("datapacks");
		var packs = ServerPacksSource.createPackRepository(own, net.minecraft.client.Minecraft.getInstance().directoryValidator());
		return new WorldLoader.PackConfig(packs, WorldDataConfiguration.DEFAULT, false, true).createResourceManager().getSecond();
	}

	/** Where the data of these registries came from, for what is not in them, like the models of houses. */
	CloseableResourceManager files() {
		boolean mods;
		synchronized (Rules.class) { mods = modded != null && modded.isDone() && modded.join() == registries; }
		return mods ? open() : new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource().fullResources()));
	}

	private static CompletableFuture<RegistryAccess> load(List<RegistryDataLoader.RegistryData<?>> kinds, Supplier<CloseableResourceManager> from) {
		return CompletableFuture.supplyAsync(() -> {
			var packs = from.get();
			var layers = RegistryLayer.createRegistryAccess();
			var tags = TagLoader.loadTagsForExistingRegistries(packs, layers.getLayer(RegistryLayer.STATIC));
			var known = TagLoader.buildUpdatedLookups(layers.getAccessForLoading(RegistryLayer.WORLD), tags);
			return RegistryDataLoader.load(packs, known, kinds, Util.backgroundExecutor()).thenCompose(world -> {
				var all = Stream.concat(known.stream(), world.listRegistries()).toList();
				// Data packs may say what a dimension is made of in there.
				return RegistryDataLoader.load(packs, all, RegistryDataLoader.DIMENSION_REGISTRIES, Util.backgroundExecutor())
					.<RegistryAccess>thenApply(dimensions -> layers.replaceFrom(RegistryLayer.WORLD, world, dimensions).compositeAccess());
			}).whenComplete((r, e) -> packs.close());
		}, Util.backgroundExecutor()).thenCompose(f -> f);
	}

	/** Loads what a server may be made of. */
	static void prepare() {
		vanilla();
		modded();
	}

	static boolean prepared() { return vanilla().isDone() && modded().isDone(); }

	/** What a server may be made of, the likeliest first. */
	public static List<RegistryAccess> choices(Level level) {
		var own = vanilla().join();
		var mods = modded().join();
		if (mods == null || own == null) return Stream.of(own, mods).filter(java.util.Objects::nonNull).toList();
		var added = new HashSet<>(mods.lookupOrThrow(Registries.BIOME).keySet());
		added.removeAll(own.lookupOrThrow(Registries.BIOME).keySet());
		var there = level.registryAccess().lookupOrThrow(Registries.BIOME).keySet();
		// Not all of these mods bring biomes, and only the comparison with real chunks decides.
		return added.isEmpty() || added.stream().anyMatch(there::contains) ? List.of(mods, own) : List.of(own, mods);
	}

	static void fits(RegistryAccess registries) { fitting = registries; }

	/** What the server is made of as far as known. */
	static RegistryAccess server() { return fitting != null ? fitting : usual().join(); }

	/** What a world is made of that nothing is known about. */
	static CompletableFuture<RegistryAccess> usual() { return vanilla().thenCompose(r -> r != null ? CompletableFuture.completedFuture(r) : modded()); }

	/** Whether the server has the land of the player's mods; tiles of one kind are no use for the other. */
	static synchronized boolean serverModded() { return fitting != null && modded != null && modded.isDone() && fitting == modded.join(); }

	/** Only worlds on servers need that. */
	static synchronized void forget() {
		fitting = null;
		if (vanilla != null && vanilla.isDone()) vanilla = null;
		if (modded != null && modded.isDone()) modded = null;
	}

	/** The surface of an ordinary world that is not open anywhere. */
	static Rules ordinary(RegistryAccess registries, long seed) {
		var stem = WorldPresets.createNormalWorldDimensions(registries).get(LevelStem.OVERWORLD).orElseThrow();
		return new Rules(seed, registries, stem.generator(), random(registries, stem.generator(), seed), stem.type().value(), null);
	}

	/** The dimension of an ordinary world with this seed, or null if the level is of a kind of its own. */
	public static Rules of(RegistryAccess registries, Level level, long seed) {
		var kind = level.dimensionTypeRegistration().unwrapKey().orElse(null);
		if (kind == null || registries == null) return null;
		var key = ResourceKey.create(Registries.LEVEL_STEM, kind.identifier());
		var stem = registries.lookup(Registries.LEVEL_STEM).map(r -> r.getValue(key)).orElse(null);
		if (stem == null) stem = WorldPresets.createNormalWorldDimensions(registries).get(key).orElse(null);
		if (stem == null) return null;
		var type = stem.type().value();
		return new Rules(seed, registries, stem.generator(), random(registries, stem.generator(), seed), type, level);
	}

	Rules with(long seed) { return new Rules(seed, registries, gen, random(registries, gen, seed), type, level); }

	private static RandomState random(RegistryAccess registries, ChunkGenerator gen, long seed) {
		return RandomState.createForGenerator(registries.lookupOrThrow(Registries.NOISE), seed, gen, LevelHeightAccessor.create(gen.getMinY(), gen.getGenDepth()));
	}

	@Override public int getMinY() { return type.minY(); }
	@Override public int getHeight() { return type.height(); }
}
