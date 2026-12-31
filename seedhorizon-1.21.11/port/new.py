"""What differs from the rules of the 1.21.1 version: 1.21.11 already has much of what those had to replace."""
import re
import rules as r
from rules import R, PER, FILES
def drop(l, *words):
    out=[x for x in l if not any(w in (x[0].pattern if hasattr(x[0],'pattern') else x[0]) for w in words)]
    return out
r.COMMON = drop(r.COMMON, r'Identifier\b', r'util\.Util', 'UVPair', 'originalImage', 'lookupOrThrow', 'listElements', r'\.identifier', 'BLOCK_ENTITY_TYPE', 'getMinY', 'getMinBuildHeight', 'getMinSectionY', 'coldEnough', 'ceilDiv', 'isSolidRender', 'propagates', 'LightDampening', 'climateSettings')
r.COMMON += [(r'\.getLightDampening\(\)', '.getLightBlock()')]
def change(f, *words, add=()): PER[f] = drop(PER.get(f, []), *words) + list(add)
def text(f, a, b): PER[f] = [(x, y.replace(a, b)) for x, y in PER[f]]
text('SeedTerrain.java', '.getCarvers(net.minecraft.world.level.levelgen.GenerationStep.Carving.AIR)', '.getCarvers()')
text('SeedTerrain.java', 'level.registries().registryOrThrow(Registries.BIOME)', 'level.registries()')
change('Pillars.java', 'Slightly(')
change('Buildings.java', 'FabricLoader', 'encapsulating', 'getStructureTemplateManager', 'getFixerUpper', 'new Beardifier', 'return s', add=[
    ('world.random().createClimateSampler(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED), world.random(), templates, world.seed(), chunk, world,', 'world.random().mc, templates, world.seed(), chunk, 0, world,')])
change('Flora.java', 'EnvironmentAttributeReader', 'PalettedContainerFactory', 'getUncachedBiome', 'getDryFoliageColor', 'playSound', 'levelEvent', add=[
    ('@Override public Holder<Biome> getUncachedBiome(int x, int y, int z) { return near.getBiome(x, y, z); }', '@Override public BiomeManager getBiomeManager() { return near; }\n\t\t@Override public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) { return biomeAt(x << 2, z << 2); }\n\t\t@Override public float getShade(net.minecraft.core.Direction d, boolean shade) { return 1; }')])
change('Capture.java', 'isSolidRender', 'BlockTags', 'gravel', 'getTintSource')
change('Form.java', 'isSolidRender'); change('Looks.java', 'getAtlasManager', 'missingSprite', 'img.getPixel', 'originalImage', 'COARSE_DIRT', 'CHERRY', 'PALE_MOSS', add=[('Blocks.PALE_OAK_LEAVES, Blocks.ORANGE_POPLAR_LEAVES', 'Blocks.PALE_OAK_LEAVES')])
change('Plants.java', 'LEAF_LITTER')
change('Surface.java', 'pale_garden', 'PALE_OAK', add=[(' || leaves == Blocks.ORANGE_POPLAR_LEAVES || leaves == Blocks.RED_POPLAR_LEAVES || leaves == Blocks.YELLOW_POPLAR_LEAVES', '')])
for f in ('Config.java', 'TileCache.java', 'LodRenderer.java'): change(f, 'FabricLoader')
change('Zoom.java', 'keymapping', 'static void init', 'Category', add=[('net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper', 'net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper'), ('KeyMappingHelper.registerKeyMapping', 'KeyBindingHelper.registerKeyBinding')])
change('Pace.java', 'FramerateLimitTracker', 'getThrottleReason'); change('LodManager.java', 'getFramerateLimitTracker')
change('Mesher.java', 'getOffset')
change('LodRenderer.java', 'viewArea', 'cutoutLeaves', 'mainCamera', 'getMaxY', add=[
    ('gameRenderer.mainCamera().position()', 'gameRenderer.getMainCamera().position()')])
PER['LodRenderer.java'] = [x for x in PER['LodRenderer.java'] if 'getMaxBuildHeight' not in x[1] and 'getNode' not in str(x[0])]
change('SettingsScreen.java', 'CycleButton')
PER['SettingsScreen.java'] = [x for x in PER['SettingsScreen.java'] if 'setScreenAndShow' not in str(x[0])] + [('minecraft.setScreenAndShow(parent)', 'minecraft.setScreen(parent)')]
change('compat/SodiumMenu.java', 'public final class', 'OptionFlag')
PER['FixedRegion.java'] = []
FILES += ['Rules.java', 'FlySpeed.java', 'Overlay.java', 'Import.java', 'Rocks.java', 'Sqlite.java', 'Unpack.java', 'Moulds.java', 'Beams.java', 'Replays.java']
PER['Overlay.java'] = [('GuiGraphicsExtractor', 'GuiGraphics'), ('g.text(', 'g.drawString('), ('mc.debugEntries.isOverlayVisible()', 'mc.debugEntries.isOverlayVisible()')]
PER['FlySpeed.java'] = [('ClientCommands', 'ClientCommandManager'), ('player.sendSystemMessage(text)', 'player.displayClientMessage(text, false)')]
PER['Rules.java'] = [
    ('.fullResources()', ''), ('RegistryDataLoader.WORLD_REGISTRIES', 'RegistryDataLoader.WORLDGEN_REGISTRIES'), ('RegistryLayer.WORLD', 'RegistryLayer.WORLDGEN'), ('DynamicRegistries.getWorldRegistries()', 'DynamicRegistries.getDynamicRegistries()'),
    ('return new Rules(l.getSeed(), l.registryAccess(), l.getChunkSource().getGenerator(), l.getChunkSource().randomState(), l.dimensionType(), l);',
     'var gen = l.getChunkSource().getGenerator();\n\t\treturn new Rules(l.getSeed(), l.registryAccess(), gen, random(l.registryAccess(), gen, l.getSeed()), l.dimensionType(), l);'),
    (R(r'\t\t\tvar packs = from\.get\(\);.*?thenCompose\(f -> f\);', re.S), '''\t\t\ttry (var packs = from.get()) {
				var layers = RegistryLayer.createRegistryAccess();
				var tags = TagLoader.loadTagsForExistingRegistries(packs, layers.getLayer(RegistryLayer.STATIC));
				var known = TagLoader.buildUpdatedLookups(layers.getAccessForLoading(RegistryLayer.WORLDGEN), tags);
				var world = RegistryDataLoader.load(packs, known, kinds);
				// Data packs may say what a dimension is made of in there.
				var dimensions = RegistryDataLoader.load(packs, Stream.concat(known.stream(), world.listRegistries()).toList(), RegistryDataLoader.DIMENSION_REGISTRIES);
				return layers.replaceFrom(RegistryLayer.WORLDGEN, world, dimensions).compositeAccess();
			}
		}, Util.backgroundExecutor());'''),
    (R(r'\t\tif \(r == null \|\| !FabricLoader\.getInstance\(\)\.isModLoaded\("lithostitched"\)\) return r;'), '''\t\tif (r == null) return null;
		if (FabricLoader.getInstance().isModLoaded("fabric-biome-api-v1")) try {
			var all = Class.forName("net.fabricmc.fabric.impl.biome.modification.BiomeModificationImpl");
			all.getMethod("finalizeWorldGen", RegistryAccess.class).invoke(all.getField("INSTANCE").get(null), r);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot apply what the mods change about biomes", e);
		}
		if (!FabricLoader.getInstance().isModLoaded("lithostitched")) return r;'''),
    ('''			var dimensions = WorldPresets.createNormalWorldDimensions(r).bake(r.lookupOrThrow(Registries.LEVEL_STEM)).dimensions();
			Class.forName("dev.worldgen.lithostitched.impl.worldgen.modifier.internal.ModifierManager").getMethod("applyModifiers", RegistryAccess.class, net.minecraft.core.Registry.class).invoke(null, r, dimensions);
''', '''			// Its own way to do this wants a server, but the changes themselves only the data.
			var all = Class.forName("dev.worldgen.lithostitched.impl.worldgen.modifier.ModifierManager");
			var sort = all.getDeclaredMethod("sortByPriority", java.util.Map.class);
			sort.setAccessible(true);
			var apply = Class.forName("dev.worldgen.lithostitched.api.worldgen.modifier.WorldgenModifier").getMethod("apply", RegistryAccess.class);
			for (var e : (List<?>) sort.invoke(null, all.getMethod("getAllModifiers", RegistryAccess.class).invoke(null, r))) apply.invoke(((java.util.Map.Entry<?, ?>) e).getValue(), r);
'''),
    ('\t\tvar type = stem.type().value();\n', '\t\tif (net.minecraft.client.Minecraft.getInstance().level != null) mix(registries, key, seed);\n\t\tblend(registries, stem, key, seed);\n\t\tvar type = stem.type().value();\n'),
    ('\tRules with(long seed) {', '''	/** TerraBlender puts the biomes of many mods into a world when a server starts. */
	static void blend(RegistryAccess registries, LevelStem stem, ResourceKey<LevelStem> key, long seed) {
		if (!FabricLoader.getInstance().isModLoaded("terrablender")) return;
		try {
			Class.forName("terrablender.util.LevelUtils").getMethod("initializeBiomes", RegistryAccess.class, net.minecraft.core.Holder.class, ResourceKey.class, ChunkGenerator.class, long.class)
				.invoke(null, registries, stem.type(), key, stem.generator(), seed);
			// The order of all plants may stem from before there were these biomes, and then theirs would have none.
			var gen = stem.generator();
			gen.featuresPerStep = com.google.common.base.Suppliers.memoize(() -> net.minecraft.world.level.biome.FeatureSorter.buildFeaturesPerStep(List.copyOf(gen.getBiomeSource().possibleBiomes()), b -> gen.getBiomeGenerationSettings(b).features(), true));
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot add the biomes that TerraBlender brings", e);
		}
	}

	/** Whether Biolith has got what it needs from here instead of from a server. */
	private static boolean mixed;

	/**
	 * Biolith does the same, but only knows the biomes and the seed while a server runs. So it gets them from here, and forgets them again before another world.
	 * Which of several biomes takes which place it rolls once per world and keeps to itself, so there some may be swapped.
	 */
	static synchronized void mix(RegistryAccess registries, ResourceKey<LevelStem> key, long seed) {
		if (!FabricLoader.getInstance().isModLoaded("biolith") || net.minecraft.client.Minecraft.getInstance().getSingleplayerServer() != null) return;
		String name = key == LevelStem.OVERWORLD ? "OVERWORLD" : key == LevelStem.NETHER ? "NETHER" : null;
		try {
			unmix();
			var all = Class.forName("com.terraformersmc.biolith.impl.biome.BiomeCoordinator");
			mixed = true;
			field(all, "registryManager").set(null, registries);
			// The outer End wants a real world there.
			if (name == null) return;
			var place = all.getField(name).get(null);
			var kind = place.getClass().getSuperclass();
			var state = Class.forName("com.terraformersmc.biolith.impl.config.BiolithState");
			field(kind, "state").set(place, state.getConstructor(ServerLevel.class).newInstance((Object) null));
			field(kind, "replacementNoise").set(place, Class.forName("com.terraformersmc.biolith.impl.noise.OpenSimplexNoise2").getConstructor(long.class).newInstance(seed));
			field(kind, "seedRandom").set(place, new java.util.Random(seed));
			for (String f : new String[]{"replacementRequests", "subBiomeRequests"}) for (var set : ((java.util.Map<?, ?>) field(kind, f).get(place)).values()) {
				var complete = set.getClass().getDeclaredMethod("complete", net.minecraft.core.HolderGetter.class);
				complete.setAccessible(true);
				complete.invoke(set, registries.lookupOrThrow(Registries.BIOME));
			}
			var seeds = (int[]) field(kind, "seedlets").get(place);
			for (int i = 0; i < 8; i++) seeds[i] = (int) (seed >> i * 8 & 255);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot add the biomes that Biolith brings", e);
		}
	}

	/** Leaves Biolith as after a world. */
	static synchronized void unmix() {
		if (!mixed) return;
		mixed = false;
		try {
			Class.forName("com.terraformersmc.biolith.impl.biome.BiomeCoordinator").getMethod("handleServerStopped", net.minecraft.server.MinecraftServer.class).invoke(null, (Object) null);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("Cannot take the biomes back from Biolith", e);
		}
	}

	private static java.lang.reflect.Field field(Class<?> in, String name) throws ReflectiveOperationException {
		var f = in.getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}

	Rules with(long seed) {'''),
    ('return RandomState.createForGenerator(registries.lookupOrThrow(Registries.NOISE), seed, gen, LevelHeightAccessor.create(gen.getMinY(), gen.getGenDepth()));',
     'var n = gen instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator b ? b : null;\n\t\treturn RandomState.create(registries.lookupOrThrow(Registries.NOISE), seed, n == null ? net.minecraft.world.level.levelgen.NoiseGeneratorSettings.dummy() : n.generatorSettings().value(), n != null);'),
]
r.COMMON = drop(r.COMMON, r'chunk\.ChunkSectionLayer')
for f in ('Form.java', 'Looks.java'): PER[f] += [('var p = q.position(i);', 'var p = new org.joml.Vector3f(q.position(i));')]
PER['Capture.java'] += [(' || s.is(BlockTags.GRASS_BLOCKS) || s.is(BlockTags.MOSS_BLOCKS) || s.is(BlockTags.MUD) || s.is(BlockTags.SUBSTRATE_OVERWORLD)', ''),
    ('var src = index < 0 ? null : colors.getTintSource(s, index);\n\t\treturn src == null ? 0xFFFFFF : src.colorInWorld(s, this, pos) & 0xFFFFFF;', 'return index < 0 ? 0xFFFFFF : colors.getColor(s, this, pos, index) & 0xFFFFFF;')]
PER['LodRenderer.java'] += [('levelRenderer.viewArea()', 'levelRenderer.viewArea'), ('levelRenderer.sectionOcclusionGraph()', 'levelRenderer.getSectionOcclusionGraph()'), ('CompiledSectionMesh.UNCOMPILED', 'net.minecraft.client.renderer.chunk.CompiledSectionMesh.UNCOMPILED')]
PER['Overlay.java'] += [('g -> draw(g)', '(g, time) -> draw(g)')]
PER['ServerSeed.java'] += [('p.sendSystemMessage(Component.translatable("seedhorizon.seed." + key, args))', 'p.displayClientMessage(Component.translatable("seedhorizon.seed." + key, args), false)')]
PER['Buildings.java'] += [('getStructureTemplateManager()', 'getStructureManager()')]
PER['Buildings.java'] = [x for x in PER['Buildings.java'] if 'EMPTY_UNCACHED' not in str(x[0])] + [(R(r'return s\.generate\(kind,.*?\);\n'), 'var start = s.generate(kind, dimension, world.registries(), gen, gen.getBiomeSource(), world.random().mc, templates, world.seed(), chunk, 0, world, s.biomes()::contains);\n\t\t\treturn start.isValid() ? start : null;\n')]
PER['LodRenderer.java'] += [('boolean fast = !(cover == null ? SeedHorizon.shadersActive() : PortalRenderer.packed());', 'boolean fast = true;'), ('if (fast && cover == null && lods.zoom() > 8) anchor(', 'if (cover == null && lods.zoom() > 8 && !SeedHorizon.shadersActive()) anchor(')]
PER['LodRenderer.java'] = [x for x in PER['LodRenderer.java'] if 'How far packs' not in getattr(x[0], 'pattern', '')]

# This one keeps its lists for some pictures like the main version does, just without a pack and without commands for the card.
r.PER['LodRenderer.java'] = PER['LodRenderer.java'] = [x for x in PER['LodRenderer.java'] if 'boolean holds' not in str(x[0]) and 'fits' not in getattr(x[0], 'pattern', '')] + [
    ('boolean holds = fast && cover == null && !everything && !narrow,', 'boolean holds = keeps && !SeedHorizon.shadersActive() && cover == null && !everything && !narrow,'),
    ('\tprivate static final class Held {', '\t/** For tests. */\n\tpublic static boolean keeps = true;\n\n\tprivate static final class Held {'),
    ('\t\t\tcommands = write(commands, FAR_LAND, FAR_WATER, FAR_PLANTS, FAR_LEAVES);\n', ''),
    # The steps of a walking player are in the projection here. They move the camera by less than what there is room for.
    ('projection.equals(camera.projectionMatrix)', 'same(projection, camera.projectionMatrix)'),
    ('\t\tstatic boolean fits(LodManager now,', """\t\tprivate static boolean same(Matrix4f a, Matrix4f b) {
\t\t\tfor (int c = 0; c < 3; c++) for (int r = 0; r < 4; r++) if (Math.abs(a.get(c, r) - b.get(c, r)) > 1e-6f) return false;
\t\t\tfor (int r = 0; r < 4; r++) if (Math.abs(a.get(3, r) - b.get(3, r)) > .15f) return false;
\t\t\treturn true;
\t\t}

\t\tstatic boolean fits(LodManager now,"""),
    ('\t\tdraw(Painter.Kind.OPAQUE_FADE, LEAVES);\n\t\tdraw(fades ? Painter.Kind.OPAQUE_FADE : Painter.Kind.OPAQUE, OPAQUE_DRAWS);\n', """\t\t// Without a pack what fades out in the distance is among the leaves, and leaving out pixels would keep the card from sorting out early what is hidden.
\t\tvar land = fades && (SeedHorizon.shadersActive() || !keeps) ? Painter.Kind.OPAQUE_FADE : Painter.Kind.OPAQUE;
\t\tdraw(Painter.Kind.OPAQUE_FADE, LEAVES);
\t\tdraw(land, OPAQUE_DRAWS);
\t\t// Nearer than the rest of the land, so the card need not paint what they hide.
\t\tdraw(Painter.Kind.OPAQUE_FADE, FAR_LEAVES);
\t\tdraw(land, FAR_LAND);
\t\tdraw(Painter.Kind.PLANTS, FAR_PLANTS);
"""),
    ('\t\t\tdraw(Painter.Kind.WATER, WATER_DRAWS);\n', '\t\t\tdraw(Painter.Kind.WATER, WATER_DRAWS);\n\t\t\tdraw(Painter.Kind.WATER, FAR_WATER);\n'),
]

# 0.11.0
PER['Import.java'] = [('s.is(net.minecraft.tags.BlockTags.GRASS_BLOCKS)', 's.is(Blocks.GRASS_BLOCK)'), ('mc.player.sendSystemMessage(Component.translatable("seedhorizon.import." + what, with))', 'mc.player.displayClientMessage(Component.translatable("seedhorizon.import." + what, with), false)')]
PER['Moulds.java'] = [('net.minecraft.client.renderer.state.level.CameraRenderState', 'net.minecraft.client.renderer.state.CameraRenderState'), ('import net.minecraft.client.resources.model.sprite.SpriteGetter;', 'import net.minecraft.client.resources.model.MaterialSet;'),
	('import net.minecraft.client.resources.model.sprite.SpriteId;', 'import net.minecraft.client.resources.model.Material;'), (R(r'\bSpriteGetter\b'), 'MaterialSet'), (R(r'\bSpriteId\b'), 'Material'),
	('\t\t@Override public VertexConsumer setUv3(float u, float v) { return this; }\n', ''),
	('mc.getModelManager().getBlockStateModelSet().getParticleMaterial(s).sprite()', 'mc.getBlockRenderer().getBlockModelShaper().getParticleIcon(s)')]
PER['Beams.java'] = [('here.x()', 'here.x'), ('here.z()', 'here.z')]

# 0.11.0: Terrain Diffusion only draws land close by in full, see Diffused.
PER['SeedTerrain.java'] += [
	(R(r'n\.generatorSettings\(\)\.value\(\)\.noiseRouter\(\)\.depth\(\), density, this::sounded'), 'random.guide(n.generatorSettings().value().noiseRouter().depth(), density), density, this::sounded'),
	('boolean slow() { return distant != null && distant.slow(); }', 'boolean slow() { return distant != null && distant.slow() || random.coarse(); }'),
	('if (slow() || !far.grows(biome)) return null;', 'if (distant != null && distant.slow() || !far.grows(biome)) return null;'),
	('		boolean hollow = Config.INSTANCE.caves && !draft', '		random.near(exact);\n		boolean hollow = Config.INSTANCE.caves && !draft'),
	('step <= (rushed || draft ? 1 :', 'step <= (rushed || draft ? draft && random.coarse() ? 0 : 1 :'),
	('return SeedTerrain.this.area(x, z, true); }', 'boolean was = random.near(true); try { return SeedTerrain.this.area(x, z, true); } finally { random.near(was); } }'),
]
PER['Buildings.java'] += [('	private List<Site> again(int cx, int cz) {\n', '	private List<Site> again(int cx, int cz) {\n		if (world.random().coarse()) return List.of();\n')]
