package dev.seedhorizon.compat;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.Mesher;
import dev.seedhorizon.SeedHorizon;
import java.util.function.ToIntFunction;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import net.minecraft.world.level.block.state.BlockState;

/** Only loaded when Iris is installed. */
public final class IrisCompat {
	/** Draws LODs with the pack's own terrain and water programs, so a pack needs no LOD support of its own. */
	public static void init() {
		IrisApi.getInstance().assignPipeline(LodRenderer.OPAQUE, IrisProgram.TERRAIN_SOLID);
		IrisApi.getInstance().assignPipeline(LodRenderer.DISSOLVE, IrisProgram.TERRAIN_CUTOUT);
		IrisApi.getInstance().assignPipeline(LodRenderer.PLANTS, IrisProgram.TERRAIN_CUTOUT);
		IrisApi.getInstance().assignPipeline(LodRenderer.WATER, IrisProgram.TRANSLUCENT);
		IrisApi.getInstance().assignPipeline(LodRenderer.SCENE, IrisProgram.TERRAIN_CUTOUT);
		IrisApi.getInstance().assignPipeline(LodRenderer.SCENE_WATER, IrisProgram.TRANSLUCENT);
	}

	/** What goes into the terrain shaders of packs. */
	public static final String BETWEEN = read("between"), PULL = read("pull"), PULL_PLACE = BETWEEN.substring(0, BETWEEN.indexOf("// See LodRenderer.sink.")) + read("pull_place");

	private static String read(String name) {
		try (var in = IrisCompat.class.getResourceAsStream("/assets/seedhorizon/" + name + ".glsl")) {
			return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	private static final java.util.Map<String, Boolean> BENT = new java.util.concurrent.ConcurrentHashMap<>();
	/** Per set of shaders, whether all of those for terrain can lay land onto the ball by themselves. */
	private static final java.util.Map<Object, Boolean> BENDS = new java.util.WeakHashMap<>();

	public static void bent(String shader, boolean can) { BENT.merge(shader, can, Boolean::logicalAnd); }

	public static void built(Object pipeline) {
		BENDS.put(pipeline, java.util.stream.Stream.of("terrain_solid", "terrain_cutout", "terrain_translucent").allMatch(s -> BENT.getOrDefault(s, false)));
		BENT.clear();
	}

	/** Packs without own terrain shaders cannot. */
	public static boolean bends() { return !BENDS.isEmpty() && !BENDS.containsValue(false); }

	/** Whether the shaders in use read the faces themselves. Then all land lies in a few buffers and goes to the card in a few calls. */
	public static boolean pulls() { return !BENDS.isEmpty() && bends() && IrisPull.ready(BENDS.keySet()); }

	public static boolean active() { return IrisApi.getInstance().isShaderPackInUse(); }

	public static Mesher.Layout layout(int skyLight) { return new Mesher.Layout(pulls() ? Mesher.PULLED : Mesher.PACKED, false, bakedShade(), skyLight, pulls() && IrisPull.far(BENDS.keySet()) ? IrisFar.kinds() : materialIds()); }

	/** Asks Iris for its bigger format directly: the pipeline itself only tells while Iris is drawing the world. */
	public static Mesher.Layout scene(int skyLight) {
		return new Mesher.Layout(IrisVertexFormats.extend(LodRenderer.SCENE, DefaultVertexFormat.BLOCK), false, bakedShade(), skyLight, materialIds());
	}

	/** Old packs expect the light of each side baked into the colours. */
	public static boolean bakedShade() {
		try {
			return !WorldRenderingSettings.INSTANCE.shouldDisableDirectionalShading();
		} catch (LinkageError e) {
			return false;
		}
	}

	/** The pack's block.properties ids, e.g. to recognise water. Changes identity with the pack. */
	public static ToIntFunction<BlockState> materialIds() {
		try {
			var ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
			if (ids != null) return new Ids(ids);
		} catch (LinkageError e) {
			SeedHorizon.LOG.warn("This Iris version hides its block ids; shaders will treat LODs as generic terrain", e);
		}
		return new Ids(null);
	}

	private record Ids(it.unimi.dsi.fastutil.objects.Object2IntMap<BlockState> map) implements ToIntFunction<BlockState> {
		@Override public int applyAsInt(BlockState s) { return map == null ? -1 : map.getInt(s); }
		@Override public boolean equals(Object o) { return o instanceof Ids i && i.map == map; }
		@Override public int hashCode() { return System.identityHashCode(map); }
	}
}
