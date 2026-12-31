package dev.seedhorizon;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import dev.seedhorizon.df.RandomState;
import net.minecraft.Util;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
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
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.registries.DataPackRegistriesHooks;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** What generates a world. For the own world it is taken from the running game; for one on a server it is put together from the seed. */
public record Rules(long seed, RegistryAccess registries, ChunkGenerator gen, RandomState random, DimensionType type, Level level) implements LevelHeightAccessor {
	private static CompletableFuture<RegistryAccess> vanilla, modded;
	/** Whose data turned out to fit the server the player is on. */
	private static volatile RegistryAccess fitting;

	public static Rules of(ServerLevel l) {
		var gen = l.getChunkSource().getGenerator();
		return new Rules(l.getSeed(), l.registryAccess(), gen, random(l.registryAccess(), gen, l.getSeed()), l.dimensionType(), l);
	}

	/** Servers only send what a client needs, which is not how biomes look inside. So load the game's own data like for a new world. */
	public static synchronized CompletableFuture<RegistryAccess> vanilla() {
		if (vanilla == null) vanilla = load(RegistryDataLoader.WORLDGEN_REGISTRIES, () -> new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource())));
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
		}, Util.backgroundExecutor()).thenCompose(packs -> packs == null ? CompletableFuture.<RegistryAccess>completedFuture(null) : load(DataPackRegistriesHooks.getDataPackRegistries(), () -> packs)).thenApply(Rules::changed).exceptionally(e -> {
			SeedHorizon.LOG.warn("Cannot load what the mods change about the land", e);
			return null;
		});
		return modded;
	}

	/** NeoForge, TerraBlender and Lithostitched change biomes and villages when a server starts, on behalf of many mods. Here no server does. */
	private static RegistryAccess changed(RegistryAccess r) {
		if (r == null) return null;
		try {
			var by = r.registry(NeoForgeRegistries.Keys.BIOME_MODIFIERS).map(m -> m.holders().map(Holder::value).toList()).orElse(List.of());
			r.registryOrThrow(Registries.BIOME).holders().forEach(b -> b.value().modifiableBiomeInfo().applyBiomeModifiers(b, by, r));
			var more = r.registry(NeoForgeRegistries.Keys.STRUCTURE_MODIFIERS).map(m -> m.holders().map(Holder::value).toList()).orElse(List.of());
			r.registryOrThrow(Registries.STRUCTURE).holders().forEach(s -> s.value().modifiableStructureInfo().applyStructureModifiers(s, more));
		} catch (RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot apply what the mods change about biomes", e);
		}
		if (ModList.get().isLoaded("lithostitched")) try {
			var dimensions = WorldPresets.createNormalWorldDimensions(r).bake(r.registryOrThrow(Registries.LEVEL_STEM)).dimensions();
			Class.forName("dev.worldgen.lithostitched.impl.worldgen.modifier.ModifierManager").getMethod("applyModifiers", RegistryAccess.class, Registry.class).invoke(null, r, dimensions);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot apply what Lithostitched changes about the land", e);
		}
		return r;
	}

	/** The packs a new world would have, and those the player got from a server and put into our folder. Mods only add theirs where there is a folder. */
	private static CloseableResourceManager open() {
		var own = FMLPaths.GAMEDIR.get().resolve("seedhorizon").resolve("datapacks");
		var packs = ServerPacksSource.createPackRepository(own, net.minecraft.client.Minecraft.getInstance().directoryValidator());
		return new WorldLoader.PackConfig(packs, WorldDataConfiguration.DEFAULT, false, true).createResourceManager().getSecond();
	}

	/** Where the data of these registries came from, for what is not in them, like the models of houses. */
	CloseableResourceManager files() {
		boolean mods;
		synchronized (Rules.class) { mods = modded != null && modded.isDone() && modded.join() == registries; }
		return mods ? open() : new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource()));
	}

	private static CompletableFuture<RegistryAccess> load(List<RegistryDataLoader.RegistryData<?>> kinds, Supplier<CloseableResourceManager> from) {
		return CompletableFuture.supplyAsync(() -> {
			try (var packs = from.get()) {
				var layers = RegistryLayer.createRegistryAccess();
				var world = RegistryDataLoader.load(packs, layers.getAccessForLoading(RegistryLayer.WORLDGEN), kinds);
				layers = layers.replaceFrom(RegistryLayer.WORLDGEN, world);
				// Data packs may say what a dimension is made of in there.
				var dimensions = RegistryDataLoader.load(packs, layers.getAccessForLoading(RegistryLayer.DIMENSIONS), RegistryDataLoader.DIMENSION_REGISTRIES);
				world.registries().forEach(r -> tags(r.value(), packs));
				return layers.replaceFrom(RegistryLayer.DIMENSIONS, dimensions).compositeAccess();
			}
		}, Util.backgroundExecutor());
	}

	/** Where a structure may stand is a tag of biomes. */
	private static <T> void tags(Registry<T> r, ResourceManager packs) {
		var found = new TagLoader<Holder<T>>(id -> r.getHolder(ResourceKey.create(r.key(), id)), Registries.tagsDirPath(r.key())).loadAndBuild(packs);
		Map<TagKey<T>, List<Holder<T>>> all = new HashMap<>();
		found.forEach((id, of) -> all.put(TagKey.create(r.key(), id), new ArrayList<>(of)));
		r.bindTags(all);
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
		if (mods == null) return List.of(own);
		var added = new HashSet<>(mods.registryOrThrow(Registries.BIOME).keySet());
		added.removeAll(own.registryOrThrow(Registries.BIOME).keySet());
		var there = level.registryAccess().registryOrThrow(Registries.BIOME).keySet();
		// Not all of these mods bring biomes, and only the comparison with real chunks decides.
		return added.isEmpty() || added.stream().anyMatch(there::contains) ? List.of(mods, own) : List.of(own, mods);
	}

	static void fits(RegistryAccess registries) { fitting = registries; }

	/** What the server is made of as far as known. */
	static RegistryAccess server() { return fitting != null ? fitting : usual().join(); }

	/** The plain game, or that with all mods if these keep it from being read. */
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
		if (kind == null) return null;
		var key = ResourceKey.create(Registries.LEVEL_STEM, kind.location());
		var stem = registries.registry(Registries.LEVEL_STEM).map(r -> r.get(key)).orElse(null);
		if (stem == null) stem = WorldPresets.createNormalWorldDimensions(registries).get(key).orElse(null);
		if (stem == null) return null;
		blend(registries, stem, key, seed);
		return new Rules(seed, registries, stem.generator(), random(registries, stem.generator(), seed), stem.type().value(), level);
	}

	/** TerraBlender puts the biomes of many mods into a world when a server starts. */
	private static void blend(RegistryAccess registries, LevelStem stem, ResourceKey<LevelStem> key, long seed) {
		if (!ModList.get().isLoaded("terrablender")) return;
		try {
			Class.forName("terrablender.util.LevelUtils").getMethod("initializeBiomes", RegistryAccess.class, Holder.class, ResourceKey.class, ChunkGenerator.class, long.class)
				.invoke(null, registries, stem.type(), key, stem.generator(), seed);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot add the biomes that TerraBlender brings", e);
		}
	}

	Rules with(long seed) { return new Rules(seed, registries, gen, random(registries, gen, seed), type, level); }

	private static RandomState random(RegistryAccess registries, ChunkGenerator gen, long seed) {
		var settings = gen instanceof NoiseBasedChunkGenerator n ? n.generatorSettings().value() : NoiseGeneratorSettings.dummy();
		return RandomState.create(registries.lookupOrThrow(Registries.NOISE), seed, settings, gen instanceof NoiseBasedChunkGenerator).filled(registries);
	}

	@Override public int getMinBuildHeight() { return type.minY(); }
	@Override public int getHeight() { return type.height(); }
}
