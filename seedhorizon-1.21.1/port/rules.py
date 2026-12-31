import re
R = re.compile
FILES = [n + '.java' for n in '''Buildings Canopy Capture Caves Climates Config Cost Digger Distant Explored FixedRegion Flora Form Globe Grove Guide House Line
	LodManager Looks Mesher NoShape Pace Pillars Plants Preview Room Rules SeedTerrain Shared Surface TileCache TileData Voxels Warmup WorldId Zoom'''.split()]
G = 'net.minecraft.world.level.levelgen.'
COMMON = [
	(r'net\.minecraft\.resources\.Identifier\b', 'net.minecraft.resources.ResourceLocation'), (r'\bIdentifier\b', 'ResourceLocation'),
	(r'net\.minecraft\.util\.Util\b', 'net.minecraft.Util'),
	(r'net\.minecraft\.world\.level\.levelgen\.densityfunction\.(DensityVolume|DensitySampler|ScopedDensityBuffer)', r'dev.seedhorizon.df.\1'),
	(r'net\.minecraft\.world\.level\.levelgen\.densityfunction\.DensityFunction\b', G + 'DensityFunction'),
	(r'import net\.minecraft\.world\.level\.levelgen\.densityfunction\..*\n', ''),
	(r'import net\.minecraft\.world\.level\.levelgen\.RandomState;', 'import dev.seedhorizon.df.RandomState;'),
	(r'import net\.minecraft\.client\.model\.geom\.builders\.UVPair;', 'import dev.seedhorizon.look.UVPair;'),
	(r'import net\.minecraft\.client\.renderer\.block\.dispatch\.BlockStateModelPart;', 'import dev.seedhorizon.look.BlockStateModelPart;'),
	(r'import net\.minecraft\.client\.renderer\.chunk\.ChunkSectionLayer;', 'import dev.seedhorizon.look.ChunkSectionLayer;'),
	(r'import net\.minecraft\.client\.resources\.model\.geometry\.BakedQuad;', 'import dev.seedhorizon.look.BakedQuad;'),
	(r'Minecraft\.getInstance\(\)\.getModelManager\(\)\.getBlockStateModelSet\(\)', 'dev.seedhorizon.look.Models'),
	(r'([\w.]+)\.originalImage\.getPixel\(', r'dev.seedhorizon.look.Models.pixel(\1.getOriginalImage(), '),
	(r'\bnew ChunkPos\(([^()]*)\)\.x\(\)', r'new ChunkPos(\1).x'),
	(r'\b(chunk|from|p|pos|at|c)\.x\(\)(?=[ ,;*)])', r'\1.x'), (r'\b(chunk|from|p|pos|at|c)\.z\(\)(?=[ ,;*)])', r'\1.z'),
	(r'getPos\(\)\.([xz])\(\)', r'getPos().\1'),
	(r'ChunkPos\.pack\(', 'ChunkPos.asLong('), (r'getChunkPos\(\)\.pack\(\)', 'getChunkPos().toLong()'),
	(r'lookupOrThrow\((Registries\.\w+)\)', r'registryOrThrow(\1)'),
	(r'\.listElements\(\)', '.holders()'), (r'\.identifier\(\)', '.location()'),
	(r'(BLOCK|BLOCK_ENTITY_TYPE)\.getValue\(', r'\1.get('),
	(r'getMinY\(\)', 'getMinBuildHeight()'), (r'(gen|generator)\.getMinBuildHeight\(\)', r'\1.getMinY()'), (r'gen\(\)\.getMinBuildHeight\(\)', 'gen().getMinY()'), (r'getMinSectionY\(\)', 'getMinSection()'),
	(r'coldEnoughToSnow\(([^;{}]*?), sea\)', r'coldEnoughToSnow(\1)'),
	(r'Math\.ceilDiv\(', 'net.minecraft.util.Mth.positiveCeilDiv('),
]
PER = {}
FILES.remove('Distant.java') if False else None
BIOMES = (R(r'([\w.]+\.getBiomeSource\(\)|source)\.create(Uncached|Caching)Resolver\((world\.random\(\)|random)\)'), r'\3.biomes(\1)')
PER['SeedTerrain.java'] = [
	('import net.minecraft.world.level.biome.NoiseBiomeResolver;\n', ''), ('import net.minecraft.world.level.chunk.CarverOutput;\n', ''),
	('import net.minecraft.world.level.levelgen.material.MaterialSystem;\n', ''), ('import net.minecraft.world.level.levelgen.VerticalAnchor;\n', ''),
	('import net.minecraft.world.level.levelgen.carver.WorldCarver;', 'import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;'),
	(R(r'\t/\*\* The game\'s tools for one thread\..*?private SamplerContext context\(\).*?\n', re.S), ''),
	(R(r'(ScopedDensityBuffer sampled\(DensitySampler sampler, DensityVolume v\) \{).*?\n\t\}', re.S), r'\1 return sampler.sample(v); }'),
	('private final MaterialSystem materials;', 'private final net.minecraft.world.level.levelgen.SurfaceSystem materials;'),
	('new Skin.Rules(s.materialRule().value())', 'new Skin.Rules(s.surfaceRule())'),
	('aquifers = s.aquifers().orElse(null);', 'aquifers = s.isAquifersEnabled();'), ('private Aquifer.Config aquifers;', 'private boolean aquifers;'),
	('gen.getBaseColumn((int) (k / 8 * 6000 + k * 0x9E3779B1L % 500), (int) (k * 0x85EBCA77L % 500), level, random)', 'gen.getBaseColumn((int) (k / 8 * 6000 + k * 0x9E3779B1L % 500), (int) (k * 0x85EBCA77L % 500), level, random.mc)'),
	(R(r'aquifers == null \? Aquifer\.createDisabled\(fluids\) : aquifers\.create\(.*?fluids\)\);', re.S), 'aquifers ? random.aquifer(lastX * 64, lastZ * 64, fluids) : Aquifer.createDisabled(fluids));'),
	('last.computeSubstance(x, y, z, d)', 'last.computeSubstance(new DensityFunction.SinglePointContext(x, y, z), d)'),
	('Skin.system(random, sea)', 'random.materialSystem()'),
	('new Skin(random.materialSystem(), random,', 'new Skin(new net.minecraft.world.level.levelgen.WorldGenerationContext(gen, level), random.materialSystem(), random,'),
	('new Skin(materials, random,', 'new Skin(new net.minecraft.world.level.levelgen.WorldGenerationContext(gen, level), materials, random,'),
	('.getCarvers()', '.getCarvers(net.minecraft.world.level.levelgen.GenerationStep.Carving.AIR)'),
	(R(r'\bWorldCarver>'), 'ConfiguredWorldCarver<?>>'),
	('private static boolean spares(Object carver) { return false; }', 'private static boolean spares(Object carver) { return (carver instanceof Holder<?> h ? h.value() : carver) instanceof ConfiguredWorldCarver<?> c && !c.config().replaceable.contains(net.minecraft.world.level.block.Blocks.GRASS_BLOCK.builtInRegistryHolder()); }'),
	('var context = VerticalAnchor.Context.from(gen, level);', 'var context = digger(x0, z0);'),
	('if (c instanceof CaveWorldCarver cave) {', 'if (c.worldCarver() instanceof CaveWorldCarver cave && c.config() instanceof net.minecraft.world.level.levelgen.carver.CaveCarverConfiguration how) {'),
	('digger.caves(cave, r -> cave.y().sample(r, context), dice, from);', 'digger.caves(cave, how, r -> how.y.sample(r, context), dice, from);'),
	(R(r'c\.carve\(context, dice, new ChunkPos\(tx, tz\), from, new CarverOutput\(\) \{.*?\}\);', re.S), 'c.carve(context, new Dug(new ChunkPos(tx, tz), level, level.registries().registryOrThrow(Registries.BIOME), (bx, by, bz) -> { if (by >= low && by <= high) digger.set(ox + (bx & 15), by, oz + (bz & 15)); }), p -> any, dice, Aquifer.createDisabled(fluids), from, new net.minecraft.world.level.chunk.CarvingMask(height, minY));'),
	('\tprivate static final int MOST_CARVERS = 8;', '''	private net.minecraft.world.level.levelgen.carver.CarvingContext digger(int x0, int z0) {
		var n = (NoiseBasedChunkGenerator) gen;
		return new net.minecraft.world.level.levelgen.carver.CarvingContext(n, level.registries(), level, null, random.mc, n.generatorSettings().value().surfaceRule());
	}

	private static final int MOST_CARVERS = 8;'''),
	(R(r'\t/\*\* For tests\. \*/\n\tpublic String why\(.*?\n\t\}\n', re.S), ''),
	(R(r'\t\tvar climate = random\.createClimateSampler\(context\(\)\);\n\t\tvar blocks = .*?\n\t\t\};', re.S), '\t\tvar r = random.biomes(source);\n\t\treturn (i, x, y, z) -> r.getNoiseBiome(x >> 2, (hasWater ? Math.max(y, sea) : y) >> 2, z >> 2);'),
	('var c = random.createClimateSampler(context());', 'var c = random.climate();'), (R(r'c\.(temperature|humidity|continentalness|erosion|weirdness)\(\)\.sampler\(\)'), r'c.\1()'),
	('tools.get().pool.garbageCollect();\n', ''),
	BIOMES,
]
PER['Guide.java'] = [
	('import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;\n', ''),
	(R(r'\t/\*\* Everything a function is made of\. \*/.*?\n\t\}\n\n', re.S), ''),
	('collect(density, parts);', 'RandomState.collect(density, parts);'), (' && f.domainAxes() == DensityFunction.ALL_AXES', ''),
]
PER['Digger.java'] = [
	('void caves(CaveWorldCarver c, ', 'void caves(CaveWorldCarver c, net.minecraft.world.level.levelgen.carver.CaveCarverConfiguration how, '),
	('int count = c.count().sample(dice);', 'int count = dice.nextInt(dice.nextInt(dice.nextInt(c.getCaveBound()) + 1) + 1);'),
	('c.horizontalRadiusMultiplier()', 'how.horizontalRadiusMultiplier'), ('c.verticalRadiusMultiplier()', 'how.verticalRadiusMultiplier'),
	('first = c.startVerticalRadiusMultiplier().sample(dice), floor = c.floorLevel().sample(dice)', 'first = c.getYScale(), floor = how.floorLevel.sample(dice)'),
	('c.roomVerticalRadiusMultiplier()', 'how.yScale'),
	('thick = c.thickness().sample(dice);\n\t\t\t\tif (c.weirdThicknessBias() && dice.nextInt(10) == 0) thick *= dice.nextFloat() * dice.nextFloat() * 3 + 1;', 'thick = c.getThickness(dice);'),
]
PER['Pillars.java'] = [('import net.minecraft.world.level.levelgen.synth.Noise;', 'import net.minecraft.world.level.levelgen.synth.NormalNoise;'), ('private final Noise needle', 'private final NormalNoise needle'),
	(R(r'(needle|needleRoof|needleSurface|berg|bergRoof|bergSurface)\.get\('), r'\1.getValue('), ('Slightly(new BlockPos(x, sea, z), sea)', 'Slightly(new BlockPos(x, sea, z))')]
PER['Buildings.java'] = [BIOMES,
	('net.fabricmc.loader.api.FabricLoader;', 'net.neoforged.fml.loading.FMLPaths;'), ('FabricLoader.getInstance().getGameDir()', 'FMLPaths.GAMEDIR.get()'),
	('p.postProcess(level, null, gen', 'p.postProcess(level, null, gen'),
	('startsForStructure(int cx, int cz, Predicate<Structure> which) {', 'startsForStructure(ChunkPos at, Predicate<Structure> which) {\n\t\t\tint cx = at.x, cz = at.z;'),
	('getStartForStructure(Structure s, StructureAccess in)', 'getStartForStructure(net.minecraft.core.SectionPos at, Structure s, StructureAccess in)'),
	('world.registries().lookupOrThrow(Registries.STRUCTURE_SET), world.random()', 'world.registries().lookupOrThrow(Registries.STRUCTURE_SET ), world.random().mc'),
	('Minecraft.getInstance().getFixerUpper(), world.registries().lookupOrThrow(Registries.BLOCK)', 'Minecraft.getInstance().getFixerUpper(), net.minecraft.core.registries.BuiltInRegistries.BLOCK.asLookup()'),
	('new Beardifier(b, j, all.inflatedBy(24))', 'new Beardifier(new it.unimi.dsi.fastutil.objects.ObjectArrayList<>(b).iterator(), new it.unimi.dsi.fastutil.objects.ObjectArrayList<>(j).iterator())'),
	(R(r'return s\.generate\(kind,.*?\);\n'), 'var start = s.generate(world.registries(), gen, gen.getBiomeSource(), world.random().mc, templates, world.seed(), chunk, 0, world, s.biomes()::contains);\n\t\t\treturn start.isValid() ? start : null;\n'),
	('BoundingBox.encapsulating(a, b)', 'BoundingBox.encapsulatingBoxes(List.of(a, b)).orElse(a)'),
]
PER['Flora.java'] = [
	('import net.minecraft.world.attribute.EnvironmentAttributeReader;\n', ''), ('import net.minecraft.world.level.chunk.PalettedContainerFactory;\n', ''), ('import net.minecraft.world.level.levelgen.placement.FeaturePlacer;\n', ''),
	('import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;', 'import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;\nimport net.minecraft.world.level.levelgen.feature.IceSpikeFeature;'),
	('private final PalettedContainerFactory palettes;', 'private final net.minecraft.core.Registry<Biome> palettes;'), ('PalettedContainerFactory.create(world.registries())', 'world.registries().registryOrThrow(net.minecraft.core.registries.Registries.BIOME)'),
	('tall(h.value())', 'tall(h.feature())'), ('h -> h.value() instanceof DiskFeature || h.value() instanceof LakeFeature', 'h -> h.feature() instanceof DiskFeature || h.feature() instanceof LakeFeature'),
	('boolean tall(Feature f) {\n\t\treturn ', 'boolean tall(Feature<?> f) {\n\t\treturn f instanceof IceSpikeFeature || '),
	('\t\tvar placer = new FeaturePlacer(level, gen);\n', ''), ('placer.placeWithBiomeCheck(data.features().get(index), random, origin);', 'data.features().get(index).placeWithBiomeCheck(level, gen, random, origin);'),
	('getBiome(int x, int y, int z) { return near.getBiome(x, y, z); }', 'getBiome(BlockPos p) { return near.getBiome(p); }'),
	('@Override public Holder<Biome> getUncachedBiome(int x, int y, int z) { return near.getBiome(x, y, z); }', '@Override public BiomeManager getBiomeManager() { return near; }\n\t\t@Override public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) { return biomeAt(x << 2, z << 2); }'),
	(R(r'\t\t@Override public EnvironmentAttributeReader .*?\n'), '\t\t@Override public float getShade(net.minecraft.core.Direction d, boolean shade) { return 1; }\n'),
	('playSound(Entity e,', 'playSound(Player e,'), ('levelEvent(Entity e,', 'levelEvent(Player e,'),
]
PER['Capture.java'] = [
	('import net.minecraft.client.renderer.block.BlockAndTintGetter;', 'import net.minecraft.world.level.BlockAndTintGetter;'),
	(R(r'\t@Override public CardinalLighting cardinalLighting\(\).*?\n'), '\t@Override public float getShade(Direction d, boolean shade) { return level.getShade(d, shade); }\n'),
	('var src = index < 0 ? null : colors.getTintSource(s, index);\n\t\treturn src == null ? 0xFFFFFF : src.colorInWorld(s, this, pos) & 0xFFFFFF;', 'return index < 0 ? 0xFFFFFF : colors.getColor(s, this, pos, index) & 0xFFFFFF;'),
	('n.isSolidRender()', 'n.isSolidRender(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO)'),
	(' || s.is(BlockTags.GRASS_BLOCKS) || s.is(BlockTags.MOSS_BLOCKS) || s.is(BlockTags.MUD) || s.is(BlockTags.SUBSTRATE_OVERWORLD)', ''), ('case "gravel", ', 'case "gravel", "mud", "moss_block", "grass_block", '),
	('Minecraft.getInstance().options.biomeBlendRadius()', 'Minecraft.getInstance().options.biomeBlendRadius()'),
]
SOLID = 's.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)'
PER['Form.java'] = [('s.isSolidRender()', SOLID), ('var models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();\n', ''), ('models.', 'dev.seedhorizon.look.Models.')]
PER['Looks.java'] = [('Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS)', 'dev.seedhorizon.look.Models.atlas()'), ('atlas.missingSprite()', 'dev.seedhorizon.look.Models.missing()'),
	('img.getPixel(probe', 'dev.seedhorizon.look.Models.pixel(img, probe'), ('probe.contents().originalImage', 'probe.contents().getOriginalImage()'),
	('Blocks.COARSE_DIRT, Blocks.PALE_MOSS_BLOCK,', 'Blocks.COARSE_DIRT,'), ('Blocks.CHERRY_LEAVES, Blocks.PALE_OAK_LEAVES, Blocks.ORANGE_POPLAR_LEAVES', 'Blocks.CHERRY_LEAVES'), (' || b == Blocks.PALE_MOSS_BLOCK', '')]
PER['Plants.java'] = [('!state.is(Blocks.LEAF_LITTER) && ', '')]
PER['Surface.java'] = [('\t\tif (n.contains("pale_garden")) return new Trees(.9f, Blocks.PALE_OAK_LEAVES, 8, 3, false);\n', ''), ('\t\tif (n.contains("dappled")) return new Trees(.6f, Blocks.ORANGE_POPLAR_LEAVES, 10, 2, false);\n', ''),
	(' || leaves == Blocks.PALE_OAK_LEAVES || leaves == Blocks.ORANGE_POPLAR_LEAVES || leaves == Blocks.RED_POPLAR_LEAVES || leaves == Blocks.YELLOW_POPLAR_LEAVES', '')]
PER['Config.java'] = [('net.fabricmc.loader.api.FabricLoader;', 'net.neoforged.fml.loading.FMLPaths;'), ('FabricLoader.getInstance().getConfigDir()', 'FMLPaths.CONFIGDIR.get()')]
PER['TileCache.java'] = [('net.fabricmc.loader.api.FabricLoader;', 'net.neoforged.fml.loading.FMLPaths;'), ('FabricLoader.getInstance().getGameDir()', 'FMLPaths.GAMEDIR.get()')]
PER['Zoom.java'] = [('import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;\n', ''), ('KeyMapping.Category.MISC', 'KeyMapping.CATEGORY_MISC'), ('\tstatic void init() { KeyMappingHelper.registerKeyMapping(KEY); }\n\n', ''), ('Minecraft.getInstance().gui.screen()', 'Minecraft.getInstance().screen')]
PER['Pace.java'] = [('import com.mojang.blaze3d.platform.FramerateLimitTracker;\n', ''), (' || mc.getFramerateLimitTracker().getThrottleReason() != FramerateLimitTracker.FramerateThrottleReason.NONE', ''), ('screen.currentMode()', 'screen.getCurrentMode()')]
PER['Warmup.java'] = [('mc.gui.overlay()', 'mc.getOverlay()')]
FILES.remove('Rules.java')
FILES.append('Joiner.java')
FILES.append('Foliage.java')
FILES += ['LodRenderer.java', 'Slab.java', 'ServerSeed.java', 'SettingsScreen.java']
COMMON += [
	(r'(\b\w+(?:\[\w+\])?)\.isSolidRender\(\)', r'\1.isSolidRender(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO)'),
	(r'\.propagatesSkylightDown\(\)', '.propagatesSkylightDown(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO)'),
	(r'\.getLightDampening\(\)', '.getLightBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO)'),
	(r'\bFarmlandBlock\b', 'FarmBlock'),
]
PER['SeedTerrain.java'] += [
	(R(r'\t\tvar more = sampled\(beard, v\);.*?more\.close\(\);\n', re.S), '\t\tfor (int z = 0; z < v.nz; z++) for (int x = 0; x < v.nx; x++) for (int y = 0; y < v.ny; y++) {\n\t\t\tdouble more = beard.compute(new DensityFunction.SinglePointContext(v.x + x * v.sx, v.y + y * v.sy, v.z + z * v.sz));\n\t\t\tint i = v.indexUnchecked(x, y, z);\n\t\t\tif (more != 0) buf.set(i, buf.get(i) + more);\n\t\t}\n'),
	('NoiseBiomeResolver biomes =', 'BiomeManager.NoiseBiomeSource biomes ='), ('reader.biomes.getBiome(wx, by, wz)', 'reader.biomes.getBiome(new BlockPos(wx, by, wz))'),
]
PER['Distant.java'] = [(R(r'\t\tString name = gen\.getClass\(\)\.getName\(\);\n\t\ttry \{.*?\n\t\t\}\n\t\treturn null;', re.S), '\t\treturn null;')]
PER['Digger.java'] += [('first = c.getYScale(), floor', 'first = c.getYScale(), floor')]
PER['Mesher.java'] = [('import com.mojang.renderpearl.api.GpuFormat;', 'import com.mojang.blaze3d.vertex.VertexFormatElement;'),
	('VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGBA16_SINT).build()', 'VertexFormat.builder().add("Position", VertexFormatElement.POSITION).build()'),
	(R(r'VertexFormat PACKED = VertexFormat\.builder\(0\).*?\.build\(\);', re.S), 'VertexFormat PACKED = null;'),
	('return f.contains(name) ? f.getElement(name).offset() : -1;', 'for (var e : f.getElements()) if (f.getElementName(e).equals(name)) return f.getOffset(e);\n\t\treturn -1;'),
	(R(r'\.getOffset\((\w+)\)'), r'.getOffset(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, \1)')]
PER['Flora.java'] += [('style.biome().getDryFoliageColor()', '0xA17448')]
PER['Buildings.java'] += [('getStructureTemplateManager()', 'getStructureManager()')]
PER['LodManager.java'] = [('import com.mojang.blaze3d.systems.RenderSystem;\n', ''), ('import com.mojang.renderpearl.api.buffers.GpuBuffer;', 'import dev.seedhorizon.gl.GpuBuffer;'),
	('\t\tif (!SeedHorizon.openGl()) return CardMemory.free();\n', ''), ('mc.getFramerateLimitTracker().getFramerateLimit()', 'mc.getWindow().getFramerateLimit()'),
	('new Slab.Span(RenderSystem.getDevice().createBuffer(() -> water ? "SeedHorizon water" : "SeedHorizon terrain", GpuBuffer.USAGE_VERTEX, data), null, 0, 0)', 'new Slab.Span(new GpuBuffer(data), null, 0, 0)')]
PER['Explored.java'] = [('Portals.without(c.build, cx << 4, cz << 4)', 'c.build')]
PER['TileCache.java'] = [('FabricLoader.getInstance()', 'net.neoforged.fml.ModList.get()')]
PER['Slab.java'] = [('import com.mojang.blaze3d.systems.RenderSystem;\n', ''), ('import com.mojang.renderpearl.api.buffers.GpuBuffer;', 'import dev.seedhorizon.gl.GpuBuffer;'),
	(R(r'vertices = RenderSystem.*?\n'), 'vertices = new GpuBuffer((long) pages * PAGE_BYTES);\n'), (R(r'places = RenderSystem.*?\n'), 'places = new GpuBuffer(PAGES * 16L);\n'),
	('\t\tvar encoder = RenderSystem.getDevice().createCommandEncoder();\n', ''), ('\t\twriting = true;\n', ''), ('\t\t\twriting = false;\n', ''), (R(r'\t/\*\* See VulkanCommandEncoderMixin\. \*/\n.*?\n'), ''),
	('encoder.writeToBuffer(s.vertices.slice((long) at * PAGE_BYTES, data.remaining()), data);', 's.vertices.write((long) at * PAGE_BYTES, data);'), ('encoder.writeToBuffer(s.places.slice(at * 16L, n * 16L), place.flip());', 's.places.write(at * 16L, place.flip());')]
PER['ServerSeed.java'] = [
	('return c.getBiome(x, y, z);', 'return level.getBiome(new net.minecraft.core.BlockPos(x, y, z));'),
	('return new BiomeManager(source, BiomeManager.obfuscateSeed(world.seed()))::getBiome;', 'var near = new BiomeManager(source, BiomeManager.obfuscateSeed(world.seed()));\n\t\treturn (x, y, z) -> near.getBiome(new net.minecraft.core.BlockPos(x, y, z));'), BIOMES,
]
PER['SettingsScreen.java'] = [(R(r'\t\t\t\ttoggle\("force_vulkan".*?\n'), ''), (R(r'\t\t\t\tif \(Config\.DIRECT\).*?\n'), ''), (R(r'\t\t\t\ttoggle\("portals".*?\n'), ''), (R(r'\t\t\t\ttoggle\("portal_shaders".*?\n'), ''),
	(R(r'\t\t\t\tcycle\("smooth".*?\n'), ''), ('CycleButton.builder(name, shown).withValues(values)', 'CycleButton.builder(name).withValues(values).withInitialValue(shown)'), ('minecraft.setScreenAndShow(parent)', 'minecraft.setScreen(parent)')]
PIPE = 'dev.seedhorizon.gl.Painter.Kind'
PER['LodRenderer.java'] = [
	(R(r'import dev\.seedhorizon\.compat\.IrisCompat;.*?import dev\.seedhorizon\.compat\.IrisFast;\n', re.S), 'import com.mojang.blaze3d.systems.RenderSystem;\nimport dev.seedhorizon.gl.CameraRenderState;\nimport dev.seedhorizon.gl.DynamicGpuData;\nimport dev.seedhorizon.gl.GpuBuffer;\nimport dev.seedhorizon.gl.Painter;\n'),
	('import dev.seedhorizon.compat.IrisPortal;\nimport java.nio.IntBuffer;\n', ''),
	('import net.fabricmc.loader.api.FabricLoader;\n', 'import net.neoforged.fml.ModList;\n'), ('FabricLoader.getInstance()', 'ModList.get()'),
	(R(r'import net\.minecraft\.client\.renderer\.(BindGroupLayouts|DynamicGpuData|MappableRingBuffer|chunk\.CompiledSectionMesh|pipeline\.RenderPipelines|state\.level\.CameraRenderState|texture\.TextureAtlas);\n'), ''),
	('import org.lwjgl.PointerBuffer;\nimport org.lwjgl.system.MemoryUtil;\n', ''),
	(R(r'\t/\*\* Stand-ins with the game\'s block format.*?private static final Matrix4f IDENTITY', re.S), '\tprivate static final Matrix4f IDENTITY'),
	(R(r'\tprivate static RenderPipeline pipeline\(.*?\n\t\}\n\n', re.S), ''), (R(r'\t/\*\* Compiles one shader per frame.*?\n\t\}\n\n', re.S), ''),
	(R(r'\t/\*\* The pass that draws translucent terrain right now\. \*/\n.*?\n'), ''),
	('GpuBufferSlice[]', 'DynamicGpuData.Transform[]'), ('new GpuBufferSlice[0]', 'new DynamicGpuData.Transform[0]'),
	('IrisCompat.bends()', 'false'), ('RenderSystem.getDynamicUniforms().writeTransforms(list.toArray(DynamicGpuData.Transform[]::new))', 'list.toArray(DynamicGpuData.Transform[]::new)'),
	('\t\tif (fast && cover == null) commands();\n', ''), (R(r'\t\tif \(most > 0\) \{\n\t\t\tvar indices = .*?\n\t\t\}\n', re.S), ''),
	(R(r'\t/\*\* What to draw, in the form the card reads by itself\..*?(?=\tprivate static double|\tstatic double|\t/\*\* About as many)', re.S), ''),
	(R(r'\t/\*\* For tests: called right before and after the draws.*?\n.*?\n'), ''),
	(R(r'\t/\*\* Whether shader packs draw something with this\. \*/.*?(?=\t/\*\* The game\'s own frustum ends)', re.S), '''	public static void draw(boolean water) {
		boolean fades = Config.INSTANCE.fog == Config.Fog.FADE || Config.INSTANCE.fog == Config.Fog.FOG_AND_FADE;
		if (water) {
			draw(Painter.Kind.WATER, WATER_DRAWS);
			return;
		}
		draw(Painter.Kind.OPAQUE_FADE, LEAVES);
		draw(fades ? Painter.Kind.OPAQUE_FADE : Painter.Kind.OPAQUE, OPAQUE_DRAWS);
		draw(Painter.Kind.OPAQUE_FADE, DISSOLVING);
		draw(Painter.Kind.PLANTS, PLANT_DRAWS);
	}

	private static GpuBuffer[] faces = {}, places = {};

	private static void draw(Painter.Kind kind, Draws draws) {
		int n = draws.size;
		if (faces.length < n) {
			faces = new GpuBuffer[n * 2];
			places = new GpuBuffer[n * 2];
		}
		for (int i = 0; i < n; i++) {
			faces[i] = draws.span[i].vertices();
			places[i] = draws.span[i].slab().places;
		}
		Painter.draw(kind, n, draws.transform, faces, places, draws.first, draws.quads, transforms);
		// Otherwise buffers that are gone would be kept.
		Arrays.fill(faces, 0, n, null);
		Arrays.fill(places, 0, n, null);
	}

'''),
	(R(r'\t\tvar area = Minecraft\.getInstance\(\)\.levelRenderer\.viewArea\(\);.*?getNode\(section\) != null;', re.S), '''		var renderer = Minecraft.getInstance().levelRenderer;
		var area = renderer.viewArea;
		if (dx * dx + dz * dz >= rd * rd || area == null) return false;
		var section = area.getRenderSectionAt(new BlockPos(cx * 16 + 8, y, cz * 16 + 8));
		return section != null && section.getCompiled() != net.minecraft.client.renderer.chunk.SectionRenderDispatcher.CompiledSection.UNCOMPILED;'''),
	('gameRenderer.mainCamera().position()', 'gameRenderer.getMainCamera().getPosition()'),
	('mc.options.cutoutLeaves().get()', 'Minecraft.useFancyGraphics()'),
]
PER['ServerSeed.java'] = [x for x in PER['ServerSeed.java'] if x is not BIOMES] + [('world.gen().getBiomeSource().createUncachedResolver(world.random())', 'world.random().biomes(world.gen().getBiomeSource())')]
PER['SeedTerrain.java'] += [('step, level, random);', 'step, level, random.mc);'), ('buf.set(i, buf.get(i) + more);', 'buf.set(i, (float) (buf.get(i) + more));'),
	('BiomeManager.NoiseBiomeSource biomes =', 'net.minecraft.world.level.biome.BiomeManager.NoiseBiomeSource biomes ='), ('new BlockPos(wx, by, wz)', 'new net.minecraft.core.BlockPos(wx, by, wz)')]
PER['Digger.java'] += [('Mth.sin(1.5707963705062866)', 'Mth.sin(1.5707964F)')]
PER['Capture.java'] += [(R(r'import [\w.]+\.CardinalLighting;\n'), '')]
PER['Mesher.java'] = [x for x in PER['Mesher.java'] if 'getOffset' not in str(x[0])] + [(R(r'\.getOffset\((?=at\.|pos)'), '.getOffset(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, ')]
PER['LodRenderer.java'] += [('ModList.get().isModLoaded', 'ModList.get().isLoaded'), (R(r'\t/\*\* How far packs think one can see\..*?(?=\t/\*\* The part by which land is moved)', re.S), ''), ('FarView.drawing || ', ''), ('level.getMaxY()', 'level.getMaxBuildHeight()')]
PER['TileCache.java'] = [('import net.fabricmc.loader.api.FabricLoader;\n', ''), (R(r'FabricLoader\.getInstance\(\)\.getAllMods\(\)\.stream\(\)\.map\(.*?\)\.sorted\(\)'), 'net.neoforged.fml.ModList.get().getMods().stream().map(m -> m.getModId() + m.getVersion()).sorted()')]
PER['ServerSeed.java'] += [('c.getPos().pack()', 'c.getPos().toLong()')]
FILES += ['compat/SodiumMenu.java']
PER['compat/SodiumMenu.java'] = [('public final class SodiumMenu', '@net.caffeinemc.mods.sodium.api.config.ConfigEntryPointForge("seedhorizon")\npublic final class SodiumMenu'),
	('import net.caffeinemc.mods.sodium.api.config.option.OptionFlag;\n', ''),
	(R(r'\n\t+\.addOption\(choice\("smooth".*?(?=\n)'), ''),
	# find_seed stays
	(R(r'\n\t+\.addOption\(toggle\("force_vulkan".*?\n.*?direct_present.*?(?=\n)'), '))'),
	(R(r', b\.createOptionGroup\(\)\n\t+\.addOption\(toggle\("portals".*?(?=\n\t\})', re.S), '));'),
]
COMMON += [(r'\.climateSettings\b(?!\()', '.getModifiedClimateSettings()')]

PER['FixedRegion.java'] = [
	('c.markUnsaved()', 'c.setUnsaved(true)'),
	(R(r'import net\.fabricmc[^\n]*\n'), ''),
	('import net.minecraft.world.level.material.FluidState;\n', 'import net.minecraft.world.level.material.FluidState;\nimport net.neoforged.neoforge.attachment.AttachmentType;\nimport net.neoforged.neoforge.registries.NeoForgeRegistries;\nimport net.neoforged.neoforge.registries.RegisterEvent;\n'),
	('AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath("seedhorizon", "decorated"), Log.CODEC);', 'AttachmentType.<Log>builder(() -> new Log(0, List.of(), IntStream.empty())).serialize(Log.CODEC).build();'),
	('static void init() {}', 'static void init(RegisterEvent e) { e.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Identifier.fromNamespaceAndPath("seedhorizon", "decorated"), () -> LOG); }'),
	('var target = (AttachmentTarget) c;', 'var target = c;'),
	('target.getAttached(LOG)', 'target.getExistingDataOrNull(LOG)'),
	('target.setAttached(', 'target.setData('),
	('((AttachmentTarget) c).removeAttached(LOG)', 'c.removeData(LOG)'),
]
PER.setdefault('Flora.java', []).append(('world.registries().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE)', 'world.registries().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE)'))
PER['LodRenderer.java'] = [x for x in PER['LodRenderer.java'] if 'How far packs' not in getattr(x[0], 'pattern', '')]
PER['LodRenderer.java'] += [('boolean fast = !(cover == null ? SeedHorizon.shadersActive() : PortalRenderer.packed());', 'boolean fast = true;'), ('if (fast && cover == null && lods.zoom() > 8) anchor(', 'if (cover == null && lods.zoom() > 8 && !SeedHorizon.shadersActive()) anchor(')]
# streams of mods
PER['Flora.java'] += [('BuiltInRegistries.FEATURE_TYPE.getKey(h.value().codec())', 'BuiltInRegistries.FEATURE.getKey(h.feature())'), ('new FeaturePlacer(level, gen).placeWithBiomeCheck(steps.get(s).features().get(i), random, new BlockPos(', 'steps.get(s).features().get(i).placeWithBiomeCheck(level, gen, random, new BlockPos(')]
FILES += ['Rivers.java']
# Lists that serve for several pictures belong to the way the main version draws; here everything is chosen anew each time.
PER['LodRenderer.java'] = [
	('boolean holds = fast && cover == null && !everything && !narrow, again = holds && Held.fits(lods, camera, now);', 'boolean holds = false, again = false;'),
	(R(r'\t\tstatic boolean fits\(LodManager now, CameraRenderState camera, long time\) \{.*?(?=\t\tstatic void drop\(\) \{)', re.S), '\t\tstatic float wider(CameraRenderState camera) { return 1; }\n\n\t\tstatic void keep(LodManager from, CameraRenderState camera, long time, int longest) {}\n\n'),
	('\t\tprivate static MappableRingBuffer commands;\n', ''),
] + PER['LodRenderer.java']

# Plants of mods. Nested features have no name here, so the one of the whole placement counts.
PER['Flora.java'] += [
	(R(r'\t\treturn f\.getFeatures\(\)\.anyMatch\(h -> !h\.value\(\)\.getClass\(\).*?;\n', re.S), '''\t\tboolean own = f.feature().unwrapKey().map(k -> !k.identifier().getNamespace().equals("minecraft")).orElse(true);
		return f.getFeatures().anyMatch(h -> !h.feature().getClass().getName().startsWith("net.minecraft.") || own && !small(h.feature()));
'''),
	('boolean small(Feature f)', 'boolean small(Feature<?> f)'),
	('skin.top(near.getBiome(x, y, z), x, y + 1, z,', 'skin.top(near.getBiome(new BlockPos(x, y, z)), x, y + 1, z,'),
]
PER['Flora.java'] += [('@Override public BlockState setBlockState(BlockPos p, BlockState s, int flags) {', '@Override public BlockState setBlockState(BlockPos p, BlockState s, boolean moving) {'), ('Stage.this.setBlock(q, s, flags, 0);', 'Stage.this.setBlock(q, s, 0, 0);')]
PER['Flora.java'] += [
	('small(f.value().feature().value()) ? " small"', 'small(f.value().feature().value().feature()) ? " small"'),
	('skin.at(near.getBiome(x, y, z), x, y + 1, z,', 'skin.at(near.getBiome(new BlockPos(x, y, z)), x, y + 1, z,'),
]
PER['SeedTerrain.java'] += [('climates.at(c.sample(x, y, z))', 'climates.at(random.sampler().sample(x, y, z))')]

PER['Foliage.java'] = [('s.isSolidRender()', 's.isSolidRender(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO)')]

PER['Config.java'] = PER.get('Config.java', []) + [(re.compile(r'\t/\*\* With Vulkan on Windows.*?OS\.WINDOWS;\n', re.S), '')]

FILES += ['Journal.java', 'Import.java', 'Rocks.java', 'Sqlite.java', 'Unpack.java', 'Beams.java', 'Moulds.java']
PER['Journal.java'] = [('cutout leaves %s,', 'graphics %s,'), ('o.cutoutLeaves().get()', 'o.graphicsMode().get()')]
PER['Pace.java'].append((re.compile(r'\t\tif \(mc\.getFramerateLimitTracker\(\)\.getThrottleReason\(\) != .*?\n'), ''))

# Here weighted models draw their number another way.
PER['Mesher.java'] += [('return random.nextInt(5);', 'return Math.abs((int) random.nextLong()) % 5;')]

# 0.11.0
PER['Import.java'] = [('s.is(net.minecraft.tags.BlockTags.GRASS_BLOCKS)', 's.is(Blocks.GRASS_BLOCK)'), ('mc.player.sendSystemMessage(Component.translatable("seedhorizon.import." + what, with))', 'mc.player.displayClientMessage(Component.translatable("seedhorizon.import." + what, with), false)')]
PER['Beams.java'] = [('here.x()', 'here.x'), ('here.z()', 'here.z'), ('import net.minecraft.client.renderer.SubmitNodeCollector;', 'import net.minecraft.client.renderer.MultiBufferSource;'), ('SubmitNodeCollector to', 'MultiBufferSource to'),
	('import net.minecraft.world.level.block.entity.BeaconBeamOwner;', 'import net.minecraft.world.level.block.entity.BeaconBlockEntity;'), (R(r'\bBeaconBeamOwner\b'), 'BeaconBlockEntity'),
	('mc.options.getEffectiveRenderDistance()', 'mc.options.getEffectiveRenderDistance()'), ('float time = Math.floorMod(level.getGameTime(), 40) + mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);', 'float part = mc.getTimer().getGameTimeDeltaPartialTick(true);'),
	('BeaconRenderer.submitBeaconBeam(pose, to, BeaconRenderer.BEAM_LOCATION, 1, time, at,', 'BeaconRenderer.renderBeaconBeam(pose, to, BeaconRenderer.BEAM_LOCATION, part, 1, level.getGameTime(), at,'),
	('BeaconRenderer.SOLID_BEAM_RADIUS', '.2f'), ('BeaconRenderer.BEAM_GLOW_RADIUS', '.25f')]
# There is no collecting yet: whatever is drawn asks for a buffer by the picture it needs.
PER['Moulds.java'] = [(R(r'import net\.minecraft\.client\.(model\.Model|model\.geom\.ModelPart|renderer\.SubmitNodeCollector|renderer\.blockentity\.state\.\w+|renderer\.rendertype\.RenderType|renderer\.state\.level\.\w+|resources\.model\.sprite\.\w+);\n'), ''),
	('import java.lang.reflect.Proxy;\n', ''), ('import net.minecraft.world.phys.Vec3;\n', ''), ('import net.minecraft.client.renderer.texture.TextureAtlasSprite;', 'import net.minecraft.client.renderer.texture.TextureAtlas;\nimport net.minecraft.client.renderer.texture.TextureAtlasSprite;'),
	('import java.util.regex.Pattern;', 'import dev.seedhorizon.look.Models;\nimport java.util.regex.Pattern;'),
	(R(r'\tprivate static <E extends BlockEntity, S extends.*?\tprivate static Picture of\(TextureAtlasSprite s\)', re.S), '''	private static <E extends BlockEntity> void draw(BlockEntityRenderer<E> by, E thing, List<Quad> out) {
		if (by != null) by.render(thing, 0, new PoseStack(), type -> new Corners(out, type.toString()), 0, 0);
	}

	private static Picture of(TextureAtlasSprite s)'''),
	('s.contents().originalImage', 's.contents().getOriginalImage()'),
	('int c = image.getPixel(i % w, i / w);', 'int c = Models.pixel(image, i % w, i / w);'),
	('mc.getModelManager().getBlockStateModelSet().getParticleMaterial(s).sprite()', 'Models.getParticleMaterial(s).sprite()'),
	(R(r'(\t\tprivate final List<Quad> out;\n)\t\tprivate final Picture on;\n\t\tprivate final int tint;\n'), r'\1\t\tprivate final String type;\n\t\tprivate int tint = -1;\n'),
	(R(r'\t\tCorners\(List<Quad> out, Picture on, int tint\) \{.*?\n\t\t\}\n', re.S), '''		Corners(List<Quad> out, String type) {
			this.out = out;
			this.type = type;
		}

		/** Many pictures lie together on a big one. Which of them it is shows by the place. */
		private void quad() {
			var m = FILE.matcher(type);
			if (!m.find()) return;
			var at = Minecraft.getInstance().getTextureManager().getTexture(ResourceLocation.fromNamespaceAndPath(m.group(1), m.group(2)));
			if (!(at instanceof TextureAtlas atlas)) {
				var on = of(type);
				if (on != null) out.add(new Quad(some, on, tint));
				return;
			}
			float u = 0, v = 0;
			for (var c : some) {
				u += c.u / 4;
				v += c.v / 4;
			}
			for (var s : atlas.getTextures().values()) {
				if (u <= s.getU0() || u >= s.getU1() || v <= s.getV0() || v >= s.getV1()) continue;
				var there = new Corner[4];
				for (int i = 0; i < 4; i++) there[i] = new Corner(some[i].x, some[i].y, some[i].z, (some[i].u - s.getU0()) / (s.getU1() - s.getU0()), (some[i].v - s.getV0()) / (s.getV1() - s.getV0()));
				out.add(new Quad(there, of(s), tint));
				return;
			}
		}
'''),
	('out.add(new Quad(some, on, tint));\n\t\t\t\tsome', 'quad();\n\t\t\t\tsome'),
	('@Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }', '@Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(a << 24 | r << 16 | g << 8 | b); }'),
	('@Override public VertexConsumer setColor(int c) { return this; }', '@Override public VertexConsumer setColor(int c) {\n\t\t\ttint = c;\n\t\t\treturn this;\n\t\t}'),
	(R(r'\t\t@Override public VertexConsumer (setUv3|setLineWidth)\(.*?\n'), '')]
PER['Import.java'] += [('s.getStringOr("Name", s.getStringOr("id", ""))', 's.contains("Name") ? s.getString("Name") : s.getString("id")'), (R(r'tag\.getStringOr\(("\w+"), ""\)'), r'tag.getString(\1)'), ('s.getCompoundOrEmpty(list)', 's.getCompound(list)'),
	('w.level.getMaxY()', '(w.level.getMaxBuildHeight() - 1)'), ('p.keySet()', 'p.getAllKeys()'), ('p.getStringOr(n, "")', 'p.getString(n)'), ('level.registryAccess().lookupOrThrow(Registries.BIOME)', 'level.registryAccess().lookupOrThrow((net.minecraft.resources.ResourceKey<net.minecraft.core.Registry<Biome>>) Registries.BIOME)')]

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
