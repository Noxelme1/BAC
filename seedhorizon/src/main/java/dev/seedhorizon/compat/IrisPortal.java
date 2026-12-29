package dev.seedhorizon.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import dev.seedhorizon.FarView;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.caffeinemc.mods.sodium.client.util.GameRendererStorage;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.backend.CompileTask;
import net.irisshaders.iris.gl.IrisRenderSystem;
import net.irisshaders.iris.helpers.MatrixUtils;
import net.irisshaders.iris.opengl.GlRenderBackend;
import net.irisshaders.iris.opengl.GlShaderBindings;
import net.irisshaders.iris.pipeline.GraphicsBackend;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.PipelineManager;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderMap;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.shadows.ShadowCompositeRenderer;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.ImmediateState;
import net.irisshaders.iris.vulkan.VulkanRenderBackend;
import net.irisshaders.iris.vulkan.VulkanShaderCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.KHRParallelShaderCompile;

/** Runs a shader pack from beginning to end for the world behind a portal, as Iris does it for the one the player is in. */
public final class IrisPortal {
	/** What there is to draw. The shadows are given the view of the sun and how far they reach. */
	public interface Scene {
		void sky();
		void shadows(Matrix4f view, float reach, boolean water);
		void solid();
		void water();
	}

	/** Iris keeps a few settings of the pipeline made last for all of them. Real chunks are built by those. By dimension, for the pack in use. */
	private static final Map<Object, Map<Field, Object>> SETTINGS = new HashMap<>();
	private static Map<Field, Object> settings() throws IllegalAccessException {
		var out = new HashMap<Field, Object>();
		for (var f : WorldRenderingSettings.class.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers())) {
			f.setAccessible(true);
			out.put(f, f.get(WorldRenderingSettings.INSTANCE));
		}
		return out;
	}

	private static void settings(Map<Field, Object> values) throws IllegalAccessException {
		for (var e : values.entrySet()) e.getKey().set(WorldRenderingSettings.INSTANCE, e.getValue());
	}

	/** The finished picture is in the main render target afterwards. False if the pack does nothing in that dimension. */
	public static boolean draw(ClientLevel level, Matrix4fc view, Vector3f fogColor, GpuBufferSlice fog, Scene scene) throws ReflectiveOperationException {
		var mc = Minecraft.getInstance();
		var state = CapturedRenderingState.INSTANCE;
		var manager = Iris.getPipelineManager();
		var own = mc.level;
		var ownFog = RenderSystem.getShaderFog();
		var ownColor = new Vector3d(state.getFogColor());
		var before = settings();
		var stack = RenderSystem.getModelViewStack();
		stack.pushMatrix();
		mc.level = level;
		FarView.drawing = true;
		// Vertices are only as big as the pack wants them while this is set.
		boolean inLevel = ImmediateState.isRenderingLevel;
		ImmediateState.isRenderingLevel = true;
		try {
			stack.mul(view);
			state.setGbufferModelView(view);
			state.setGbufferProjection(MatrixUtils.undoRevZ(new Matrix4f(((GameRendererStorage) mc.gameRenderer).sodium$getProjectionMatrix())));
			state.setTickDelta(mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
			state.setFogColor(fogColor.x, fogColor.y, fogColor.z);
			if (!(manager.preparePipeline(Iris.getCurrentDimension()) instanceof IrisRenderingPipeline p)) return false;
			p.beginLevelRendering();
			p.setPhase(WorldRenderingPhase.NONE);
			p.onBeginClear();
			RenderSystem.setShaderFog(fog);
			scene.sky();
			p.setPhase(WorldRenderingPhase.NONE);
			shadows(p, scene);
			p.setPhase(WorldRenderingPhase.TERRAIN_CUTOUT);
			scene.solid();
			p.setPhase(WorldRenderingPhase.NONE);
			p.beginHand();
			p.beginTranslucents();
			p.setPhase(WorldRenderingPhase.TERRAIN_TRANSLUCENT);
			scene.water();
			p.setPhase(WorldRenderingPhase.NONE);
			p.finalizeLevelRendering();
			return true;
		} finally {
			stack.popMatrix();
			FarView.drawing = false;
			ImmediateState.isRenderingLevel = inLevel;
			mc.level = own;
			RenderSystem.setShaderFog(ownFog);
			state.setFogColor((float) ownColor.x, (float) ownColor.y, (float) ownColor.z);
			settings(before);
			manager.preparePipeline(Iris.getCurrentDimension());
		}
	}

	private static boolean keep, compiling, starting;

	/** Whether Iris must not throw away anything now. If it may, nothing remembered counts any more. */
	public static boolean keeps() {
		if (!keep) {
			SETTINGS.clear();
			compiling = false;
		}
		return keep;
	}

	/** Whether the pipeline being made may finish while the game goes on. */
	public static boolean later() { return starting; }

	private static Map<?, ?> pipelines() throws ReflectiveOperationException { return get(PipelineManager.class, Iris.getPipelineManager(), "pipelinesPerDimension"); }

	/** The player has just got to another dimension, and Iris has not noticed yet. Shaders are kept for two dimensions at once. */
	public static void change() {
		try {
			var from = Iris.lastDimension;
			var to = Iris.getCurrentDimension();
			var there = pipelines();
			if (from == null || from.equals(to) || !there.containsKey(from) || !there.containsKey(to) && there.size() > 1) return;
			if (compiling) Iris.getRenderBackend().finishCompilation();
			compiling = false;
			SETTINGS.put(from, settings());
			if (SETTINGS.containsKey(to)) settings(SETTINGS.get(to));
			keep = true;
		} catch (ReflectiveOperationException | RuntimeException e) {
			SeedHorizon.LOG.warn("Could not keep the shaders of the other dimension", e);
		}
	}

	public static void changed() { keep = false; }

	/** Whether the shaders for the other world are compiled. Starts that if need be. */
	public static boolean ready(ClientLevel level) throws ReflectiveOperationException {
		var mc = Minecraft.getInstance();
		var own = mc.level;
		mc.level = level;
		var far = Iris.getCurrentDimension();
		mc.level = own;
		if (!pipelines().containsKey(far)) {
			if (!read(far)) return false;
			var manager = Iris.getPipelineManager();
			var before = settings();
			long t = System.nanoTime();
			mc.level = level;
			FarView.drawing = starting = true;
			ShaderCache.note();
			try {
				manager.preparePipeline(far);
				SETTINGS.put(far, settings());
				compiling = true;
				since = t;
				SeedHorizon.LOG.info("The shader pack starts for the other dimension, {} ms, {} shaders from the cache, {} new", (System.nanoTime() - t) / 1_000_000, ShaderCache.HITS, ShaderCache.MISSES);
			} finally {
				ShaderCache.noted(what(far));
				FarView.drawing = starting = false;
				mc.level = own;
				settings(before);
				manager.preparePipeline(Iris.getCurrentDimension());
			}
			return false;
		}
		if (compiling && compiled(pipelines().get(far))) {
			compiling = false;
			SeedHorizon.LOG.info("The shader pack is ready for the other dimension after {} ms", (System.nanoTime() - since) / 1_000_000);
		}
		return !compiling;
	}

	private static long since;
	private static String what(Object far) { return Iris.getCurrentPackName() + " " + far; }

	private static Object readPack, readFar;
	private static Future<?> reading;

	/** Reading the files of the pack for that dimension needs no graphics, so it happens on another thread. IrisPackMixin lets only one thread do it. */
	private static boolean read(NamespacedId far) {
		var pack = Iris.getCurrentPack().orElse(null);
		if (pack == null) return true;
		if (pack != readPack || !far.equals(readFar)) {
			readPack = pack;
			readFar = far;
			reading = WARMER.submit(() -> {
				ShaderCache.ahead(what(far));
				pack.getProgramSet(far);
			});
		}
		return reading.isDone();
	}

	private static final ExecutorService WARMER = Executors.newFixedThreadPool(3, r -> {
		var t = new Thread(r, "SeedHorizon shader warmer");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY + 1);
		return t;
	});
	private static final Map<Object, List<Future<?>>> WARM = new WeakHashMap<>();

	/**
	 * With Vulkan every shader still has to be compiled for each kind of thing it draws. Iris does that in an endless queue, and right in the middle of a frame
	 * for whatever is not done yet, up to a second each. What this mod draws is made here instead, on other threads.
	 */
	private static boolean warmed(Object pipeline) throws ReflectiveOperationException {
		var jobs = WARM.get(pipeline);
		if (jobs == null) {
			WARM.put(pipeline, jobs = new ArrayList<>());
			ShaderMap map = get(IrisRenderingPipeline.class, pipeline, "shaderMap");
			ExtendedShader[] shaders = get(ShaderMap.class, map, "shaders");
			var seen = Collections.newSetFromMap(new IdentityHashMap<>());
			for (var s : shaders) if (s != null && seen.add(s)) {
				Map<?, ExtendedShader.Variant> variants = get(ExtendedShader.class, s, "variants");
				for (var v : variants.values()) {
					Map<?, ?> made = get(ExtendedShader.Variant.class, v, "pipelines");
					for (var e : made.entrySet()) {
						Object of = get(e.getKey().getClass(), e.getKey(), "pipeline");
						if (!LodRenderer.forPacks(of) || !e.getValue().getClass().getName().contains("Vulkan")) continue;
						CompletableFuture<?> work = get(e.getValue().getClass(), e.getValue(), "compilation");
						if (work != null && !work.isDone()) jobs.add(WARMER.submit(() -> {
							if (work instanceof CompileTask<?> c) c.run();
						}));
					}
				}
			}
			SeedHorizon.LOG.info("{} shader variants to make for the distance", jobs.size());
		}
		for (var j : jobs) if (!j.isDone()) return false;
		return true;
	}

	/** Whether the distance can be drawn without stopping the game to compile. */
	public static boolean drawable() {
		try {
			return !GraphicsBackend.isVulkan() || !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline p) || warmed(p);
		} catch (ReflectiveOperationException | RuntimeException e) {
			if (!unknown) SeedHorizon.LOG.warn("This version of Iris cannot prepare its shaders ahead", e);
			unknown = true;
			return true;
		}
	}

	private static boolean unknown;

	private static boolean compiled(Object far) throws ReflectiveOperationException {
		var backend = Iris.getRenderBackend();
		if (backend instanceof VulkanRenderBackend) {
			VulkanShaderCache cache = get(VulkanRenderBackend.class, backend, "shaderCache");
			Set<CompletableFuture<?>> pending = get(VulkanShaderCache.class, cache, "pending");
			for (var f : pending) if (!f.isDone()) return false;
			if (!warmed(far)) return false;
			backend.finishCompilation();
			return true;
		}
		// OpenGL says for each program whether it is done, if it can. Asking for anything else would wait for it.
		var can = GL.getCapabilities();
		boolean asks = can.GL_KHR_parallel_shader_compile || can.GL_ARB_parallel_shader_compile;
		Map<?, GlShaderBindings> all = get(GlRenderBackend.class, backend, "shaders");
		long t = System.nanoTime();
		for (var s : all.values()) {
			if (get(GlShaderBindings.class, s, "ready")) continue;
			if (System.nanoTime() - t > 3_000_000 || asks && GL20C.glGetProgrami(s.program, KHRParallelShaderCompile.GL_COMPLETION_STATUS_KHR) == 0) return false;
			s.finishCompilation();
		}
		return true;
	}

	private static final Map<String, Field> FIELDS = new HashMap<>();

	@SuppressWarnings("unchecked")
	private static <T> T get(Class<?> of, Object from, String name) throws ReflectiveOperationException {
		var f = FIELDS.get(of.getName() + name);
		if (f == null) {
			f = of.getDeclaredField(name);
			f.setAccessible(true);
			FIELDS.put(of.getName() + name, f);
		}
		return (T) f.get(from);
	}

	/** Iris would draw the real chunks around the player here. */
	private static void shadows(IrisRenderingPipeline p, Scene scene) throws ReflectiveOperationException {
		ShadowRenderer r = get(IrisRenderingPipeline.class, p, "shadowRenderer");
		if (r != null && (boolean) get(ShadowRenderer.class, r, "shouldRenderTerrain")) {
			float reach = get(ShadowRenderer.class, r, "halfPlaneLength"), near = get(ShadowRenderer.class, r, "nearPlane"), far = get(ShadowRenderer.class, r, "farPlane");
			ShadowRenderTargets targets = get(ShadowRenderer.class, r, "targets");
			var stack = RenderSystem.getModelViewStack();
			stack.pushMatrix();
			ShadowRenderer.ACTIVE = true;
			try {
				ShadowRenderer.RESOLUTION = get(ShadowRenderer.class, r, "resolution");
				ShadowRenderer.MODELVIEW = new Matrix4f(ShadowRenderer.createShadowModelView(get(ShadowRenderer.class, r, "sunPathRotation"), get(ShadowRenderer.class, r, "intervalSize"), near, far).last().pose());
				ShadowRenderer.PROJECTION = ShadowRenderer.createShadowProjection(reach, near, far, get(ShadowRenderer.class, r, "fov"));
				stack.set(ShadowRenderer.MODELVIEW);
				IrisRenderSystem.setShadowProjection(ShadowRenderer.PROJECTION);
				p.setPhase(WorldRenderingPhase.TERRAIN_CUTOUT);
				scene.shadows(ShadowRenderer.MODELVIEW, reach, false);
				p.setPhase(WorldRenderingPhase.NONE);
				targets.copyPreTranslucentDepth();
				if (get(ShadowRenderer.class, r, "shouldRenderTranslucent")) {
					p.setPhase(WorldRenderingPhase.TERRAIN_TRANSLUCENT);
					scene.shadows(ShadowRenderer.MODELVIEW, reach, true);
					p.setPhase(WorldRenderingPhase.NONE);
				}
				IrisRenderSystem.restorePlayerProjection();
				var mips = ShadowRenderer.class.getDeclaredMethod("generateMipmaps");
				mips.setAccessible(true);
				mips.invoke(r);
				p.removePhaseIfNeeded();
				ShadowCompositeRenderer composite = get(ShadowRenderer.class, r, "compositeRenderer");
				composite.renderAll();
			} finally {
				ShadowRenderer.ACTIVE = false;
				stack.popMatrix();
			}
		}
		net.irisshaders.iris.pipeline.CompositeRenderer prepare = get(IrisRenderingPipeline.class, p, "prepareRenderer");
		prepare.renderAll();
	}
}
