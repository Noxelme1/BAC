c = out['common']
def pk(names, to):
	for n in names.split(): c.append([r'com\.mojang\.renderpearl\.api\.(?:\w+\.)?' + n + r'\b', 'com.mojang.blaze3d.' + to + n])
pk('GpuFormat IndexType PrimitiveTopology', '')
pk('GpuBufferSlice GpuBuffer', 'buffers.')
pk('RenderPass', 'systems.')
pk('BindGroupLayout BlendFunction ColorTargetState DepthStencilState RenderPipeline', 'pipeline.')
pk('CompareOp', 'platform.')
pk('UniformType', 'shaders.')
pk('FilterMode GpuTextureView GpuTexture', 'textures.')
pk('VertexFormat', 'vertex.')
c += [
	[r'com\.mojang\.renderpearl\.backend\.vulkan\.', 'com.mojang.blaze3d.vulkan.'],
	[r'com/mojang/renderpearl/backend/vulkan/', 'com/mojang/blaze3d/vulkan/'],
	[r'\bDynamicGpuData\b', 'DynamicUniforms'],
	[LV + r'densityfunction\.(DensityVolume|DensitySampler|ScopedDensityBuffer)', 'dev.seedhorizon.df.$1'],
	[LV + r'densityfunction\.DensityFunction\b', 'net.minecraft.world.level.levelgen.DensityFunction'],
	[r'import ' + LV + r'densityfunction\..*\n', ''],
	[r'import ' + LV + r'RandomState;', 'import dev.seedhorizon.df.RandomState;'],
]
r = out['replace']
for f in 'SeedTerrain Guide Digger Pillars Buildings Flora Rules ServerSeed'.split(): r[f + '.java'] = port(f + '.java')
out['leaveOut'] += ['PerlinNoiseMixin.java', 'LerpSamplerMixin.java', 'ShiftedNoiseMixin.java', 'SmearedPerlinNoiseMixin.java', 'PipelineCacheMixin.java', 'Noises.java']
out['classtweakerWithout'] += ['synth/GradientNoise', 'SmearedPerlinNoise', 'NoiseStack', 'densityfunction/', 'levelgen/material/', 'renderpearl']
out['classtweaker'] += [l.strip().replace(' ', '\t') for l in open('../seedhorizon-1.21.11/src/main/resources/seedhorizon.accesswidener', encoding='utf8') if re.search(r'levelgen/(DensityFunctions|Surface|carver)|biomeZoomSeed|mutable field net/minecraft/world/level/chunk/ChunkGenerator', l)]
def cut(f, *words): r[f] = [x for x in r[f] if not any(w in x[0] for w in words)]
cut('Buildings.java', 'p.postProcess', 'return s'); cut('Digger.java', 'first = c.getYScale(), floor')
cut('Flora.java', 'getBiome(int x, int y', 'getUncachedBiome('); cut('Rules.java', 'createForGenerator')
cut('SeedTerrain.java', 'NoiseBiomeResolver', 'Skin.system(random, sea)', 'new Skin(', '.getCarvers()', 'VerticalAnchor.Context.from', 'BiomeManager.NoiseBiomeSource biomes =')
cut('ServerSeed.java', 'return c.getBiome', 'return new BiomeManager')
r['Buildings.java'] += [['world.random().createClimateSampler(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED), world.random(), templates', 'world.random().mc, templates']]
r['Rules.java'] += [['return RandomState.create(registries.lookupOrThrow(Registries.NOISE), seed, ((net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator) gen).generatorSettings().value());', 'var n = gen instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator b ? b : null;\n\t\treturn RandomState.create(registries.lookupOrThrow(Registries.NOISE), seed, n == null ? net.minecraft.world.level.levelgen.NoiseGeneratorSettings.dummy() : n.generatorSettings().value(), n != null);']]
r['SeedTerrain.java'] += [['Skin.system(random, filler, sea)', 'random.materialSystem()'], ['random.surfaceSystem()', 'random.materialSystem()'],
	['var context = new net.minecraft.world.level.levelgen.WorldGenerationContext(gen, level);', 'var context = digger(x0, z0);'], ['BiomeResolver biomes =', 'net.minecraft.world.level.biome.BiomeManager.NoiseBiomeSource biomes ='], ['import net.minecraft.world.level.biome.BiomeResolver;\n', '']]
out['leaveOut'] += ['IrisDrawMixin.java', 'ChunkDrawsMixin.java', 'CompiledSectionMeshMixin.java', 'MeshDataMixin.java', 'RenderSectionMixin.java', 'SectionCompilerMixin.java', 'UberGpuBufferMixin.java', 'Faces.java',
	# These have to do with the way newer versions of Iris compile.
	'IrisDiscoverMixin.java', 'IrisSpirvMixin.java', 'IrisCacheMixin.java', 'ShaderCache.java']
c += [
	[r'pass\.setPipeline\(RenderSystem\.getCompiledPipeline\(([^()]*(?:\?[^()]*)?)\)\)', 'pass.setPipeline($1)'],
	[r'pass\.setUniform\((NAMES\[i\]|"Sampler\d"|"\w+Sampler")', 'pass.bindTexture($1'],
	[r'indices\.requestIndexCount\((\w+ \* 6)\);\n\s*indices\.resizeToRequestedIndexCount\(\);', 'indices.getBuffer($1);'],
	[r'indices\.getBuffer\(\)', 'indices.getBuffer(0)'],
	[r'RenderSystem\.getCompiledPipelineNullable\(', 'RenderSystem.getDevice().precompilePipeline('],
	[r', Blocks\.ORANGE_POPLAR_LEAVES\b', ''],
	[r' \|\| leaves == Blocks\.\w+_POPLAR_LEAVES', ''],
]
for l in r['Flora.java']: l[1] = l[1].replace('h.feature()', 'h.value().feature()').replace('import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;\nimport net.minecraft.world.level.levelgen.feature.IceSpikeFeature;', 'import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;').replace('f instanceof IceSpikeFeature || ', '')
r['Flora.java'] = [l for l in r['Flora.java'] if l[0] != l[1]]
for l in r['Buildings.java']: l[1] = l[1].replace('at.x, cz = at.z', 'at.x(), cz = at.z()')
cut('ServerSeed.java', 'getPos().pack()')
for l in r['Rules.java']: l[1] = re.sub(r'RegistryDataLoader\.load\((.*)\);', r'RegistryDataLoader.load(\1, Runnable::run).join();', l[1])
r['SeedTerrain.java'] += [[r'return f instanceof net\.minecraft\.world\.level\.levelgen\.densityfunction\.op\.InterpolatedFunction i .*?;', 'return f;', 'regex']]
r.setdefault('Surface.java', []).append([r'\t\tif \(n\.contains\("dappled"\)\)[^\n]*\n', '', 'regex'])
r['Portals.java'] = [['	private static Vector3f copy(Vector3fc v) { return new Vector3f(v); }', '	private static Vector3f copy(int c) { return new Vector3f((c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f); }']]
r['PortalScene.java'] = [[r'\t\t@Override public com\.mojang\.blaze3d\.vertex\.VertexConsumer setUv3[^\n]*\n', '', 'regex']]
r['PortalRenderer.java'] = [['main.width, main.height, main.getColorTexture().getFormat(), main.getDepthTexture().getFormat())', 'main.width, main.height, true, main.getColorTexture().getFormat())'],
	['		sky.render(RenderSystem.getShaderFog(), state);', '''		// This version does it one by one in LevelRenderer.
		var stack = new com.mojang.blaze3d.vertex.PoseStack();
		if (state.skybox == net.minecraft.world.level.dimension.DimensionType.Skybox.END) {
			sky.renderEndSky();
			if (state.endFlashIntensity > 1e-5f) sky.renderEndFlash(stack, state.endFlashIntensity, state.endFlashXAngle, state.endFlashYAngle);
			return;
		}
		sky.renderSkyDisc(state.skyColor);
		sky.renderSunriseAndSunset(stack, state.sunAngle, state.sunriseAndSunsetColor);
		sky.renderSunMoonAndStars(stack, state.sunAngle, state.moonAngle, state.starAngle, state.moonPhase, state.rainBrightness, state.starBrightness);
		if (state.shouldRenderDarkDisc) sky.renderDarkDisc();'''],
	['static boolean packed() { return Config.INSTANCE.portalShaders && !broken && SeedHorizon.shadersActive(); }', 'static boolean packed() { return false; }']]
r['SeedHorizon.java'] = [['l.getChunkSource().getGenerator().getOrigin(l.getChunkSource().randomState()).getWorldPosition()', 'l.getChunkSource().randomState().sampler().findSpawnPosition()'],
	[r'\t\tLevelRenderEvents\.AFTER_OPAQUE_TERRAIN\.register.*?(?=\t\tClientTickEvents)', '''		// No pass is open at these times in this version, so there is one of our own.
		LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register(c -> {
			try (var pass = LodRenderer.open()) {
				if (active()) LodRenderer.draw(pass, false);
				PortalRenderer.standIn(pass, false);
				PortalRenderer.window(pass);
			}
		});
		LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN.register(c -> {
			try (var pass = LodRenderer.open()) {
				if (active()) LodRenderer.draw(pass, true);
				PortalRenderer.standIn(pass, true);
			}
		});
''', 'regex']]
r['LodRenderer.java'] = [['	public static void draw(RenderPass pass, boolean water) {', '''	static RenderPass open() {
		var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		return RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "SeedHorizon", main.getColorTextureView(), java.util.Optional.empty(), main.getDepthTextureView(), java.util.OptionalDouble.empty());
	}

	public static void draw(RenderPass pass, boolean water) {''']]
r['LevelRendererMixin.java'] = [[r'\n\t@Inject\(method = \{"executeSolid", "executeClassicTransparency"\}, at = @At\("HEAD"\)\).*?\n}', '}', 'regex']]
r['IrisCompat.java'] = [['IrisVertexFormats.extend(LodRenderer.SCENE, DefaultVertexFormat.BLOCK)', 'IrisVertexFormats.TERRAIN']]
r['IrisPipelineMixin.java'] = [['import net.irisshaders.iris.backend.RenderBackend;\n', ''], [r'\n\t@WrapOperation\(method = "<init>", at = @At\(value = "INVOKE", target = "Lnet/irisshaders/iris/backend.*?\n}', '}', 'regex'],
	['Set<ExtendedShader> loadedShaders', 'Set<com.mojang.blaze3d.opengl.GlProgram> loadedShaders'], ['Consumer<ExtendedShader> made', 'Consumer<com.mojang.blaze3d.opengl.GlProgram> made'],
	['			loadedShaders.add(shader);\n			return shader;', '			loadedShaders.add(shader);\n			return (ExtendedShader) shader;']]
out['leaveOut'] += ['IrisMatrixMixin.java']
cut('ServerSeed.java', 'getPos().pack()', 'p.sendSystemMessage')
c += [[r'withUniform\(("?\w+"?), UniformType\.COMBINED_IMAGE_SAMPLER\)', 'withSampler($1)']]
out['classtweaker'] += ['accessible\tmethod\tnet/minecraft/world/level/levelgen/structure/placement/StructurePlacement\tsalt\t()I', 'accessible\tmethod\tnet/minecraft/world/level/levelgen/SurfaceRules$Context\tupdateY\t(IIII)V']
out['classtweakerWithout'] += ['AbstractSpreadingStructurePlacement', 'ChunkDrawGroup']
out['classtweaker'] = [l for l in out['classtweaker'] if 'updateY\t(IIIIII)V' not in l and 'biomeNameTest' not in l and 'BlockRuleSource' not in l and 'Context\tbiome\t' not in l]
# The tests.
c += [[r'com\.mojang\.renderpearl\.api\.commands\.GpuQueryPool', 'com.mojang.blaze3d.systems.GpuQueryPool'], [r'(new OptionsScreen\(new TitleScreen\(\), [^()]*\(\)\.options)\)', '$1, false)'], [r'ChunkStatus\.TERRAIN\b', 'ChunkStatus.CARVERS'],
	[r'\n[^\n]*dev\.seedhorizon\.Noises\.off[^\n]*', ''], [r'\n[^\n]*\b(?:t|terrain)\.why\([^\n]*', '']]
out['leaveOut'] += ['WindowMixin.java']
r['LoadingTest.java'] = [[r'\t\t\t\t\tvar buf = net\.minecraft.*?(?=\t\t\t\t\tr\[way\] =)', '', 'regex'], ['r[way] = new float[v.size()];', 'r[way] = new float[1];'], ['r[way][k] = buf.get(k);', 'r[way][k] = 0;']]
r['LodTest.java'] = [[r'\t\t\t\trandom\.getSampler\([^\n]*\n', '', 'regex']]
r['ChunkGeneratorMixin.java'] = [[r'import net\.minecraft\.world\.level\.levelgen\.RandomState;\n', '', 'regex'], [r'\bRandomState random\b', 'net.minecraft.world.level.levelgen.RandomState random', 'regex']]
out['classtweaker'] += ['accessible\tfield\tnet/minecraft/world/level/levelgen/RandomState\tnoises\tLnet/minecraft/core/HolderGetter;']
r['LandBench.java'] = [['.openResources(', '.openFull('], ['if (pack != null) new File', 'if (pack != null) packs.add(new File'], ['List.of())).forEach(packs::add);', 'List.of())));'], ['.fullResources()', ''], ['RegistryDataLoader.WORLD_REGISTRIES', 'RegistryDataLoader.WORLDGEN_REGISTRIES'], ['getBaseColumn(x, z, height, random)', 'getBaseColumn(x, z, height, random.mc)'], ['import net.minecraft.world.level.levelgen.RandomState;', 'import dev.seedhorizon.df.RandomState;']]
out['classtweaker'] = [l.replace('Ljava/util/function/Function;Lnet/minecraft/core/Registry;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;)V', 'Ljava/util/function/Function;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;Ljava/util/Set;)V') if 'SurfaceRules$Context\t<init>' in l else l for l in out['classtweaker']]
# Big Globe: what a feature is made of lies beside it, not in it.
r['BigGlobe.java'] = r.get('BigGlobe.java', []) + [['import net.minecraft.world.level.levelgen.feature.Feature;', 'import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;'], [r'\(Feature\) \(\(Holder', '(ConfiguredFeature<?, ?>) ((Holder', 'regex'], ['boolean waits(Feature f)', 'boolean waits(ConfiguredFeature<?, ?> f)'],
	['var kind = f.getClass();', 'var kind = f.feature().getClass();'], ['kind.getMethod("getSizedDelayedConfig").invoke(f)', 'f.config()']]
r['Moulds.java'] = r.get('Moulds.java', []) + [['		@Override public VertexConsumer setUv3(float u, float v) { return this; }\n', '']]
