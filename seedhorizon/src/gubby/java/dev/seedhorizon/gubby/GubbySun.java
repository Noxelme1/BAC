package dev.seedhorizon.gubby;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import dev.seedhorizon.SeedHorizon;
import java.io.IOException;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

/** The sun is a rabbit. It is drawn after everything else, also after what a shader pack does, but only where there is nothing but sky. */
public final class GubbySun {
	private static final VertexFormat FORMAT = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGB32_FLOAT).addAttribute("Normal", GpuFormat.RGB32_FLOAT).addAttribute("UV0", GpuFormat.RG32_FLOAT).addAttribute("Color", GpuFormat.RGBA8_UNORM).build();
	private static final int BYTES = 36;
	private static final float SIZE = 19, GLOW = 42, SECONDS = 14;
	private static final RenderPipeline BODY = pipeline("body", BlendFunction.TRANSLUCENT, true), HALO = pipeline("halo", BlendFunction.ADDITIVE, false);

	private static GpuBuffer model;
	private static int corners;
	private static boolean shown;
	/** Whether the world is being drawn, and not a menu. */
	static boolean drawing;
	private static final Vector3f at = new Vector3f();
	private static float strength;

	private GubbySun() {}

	private static RenderPipeline pipeline(String name, BlendFunction blend, boolean body) {
		return RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withLocation(SeedHorizon.id("pipeline/gubby_" + name))
			.withVertexShader(SeedHorizon.id("core/gubby"))
			.withFragmentShader(SeedHorizon.id("core/gubby"))
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0)
			.withVertexBinding(0, FORMAT)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(new ColorTargetState(blend))
			.withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, body))
			.withCull(false)
			.withShaderDefine(body ? "BODY" : "HALO")
			.build();
	}

	/** A new frame. The view through a portal has a sky of its own, which does not count. */
	public static void begin() {
		shown = false;
		drawing = true;
	}

	/** Instead of the sun, whose place depends on the shader pack as well. */
	public static void sun(Matrix4fc pose, float brightness) {
		var up = pose.transformDirection(new Vector3f(0, 1, 0));
		if (brightness < 0.02f || up.y < -0.35f) return;
		RenderSystem.getModelViewStack().mul(pose, new Matrix4f()).transformPosition(at.set(0, 100, 0));
		strength = brightness;
		shown = true;
	}

	public static void end() {
		drawing = false;
		if (!shown || at.z > 40) return;
		shown = false;
		if (model == null) load();
		if (corners <= 6) return;
		// It always stands upright on the screen and looks around, but never so far that its face is gone.
		float turn = (float) Math.sin(System.nanoTime() / 1e9 % SECONDS / SECONDS * Math.PI * 2);
		var glow = RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f().translate(at).scale(GLOW), new Vector4f(1, 1, 1, strength));
		var body = RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f().translate(at).rotateX(0.15f).rotateY(turn).scale(SIZE), new Vector4f(1, 1, 1, strength));
		var face = Minecraft.getInstance().getTextureManager().getTexture(SeedHorizon.id("textures/gubby.png")).getTextureView();
		var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Gubby", main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty())) {
			for (int i = 0; i < 2; i++) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(i == 0 ? HALO : BODY));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setUniform("DynamicTransforms", i == 0 ? glow : body);
				pass.setUniform("Sampler0", face, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
				pass.setVertexBuffer(0, model.slice());
				pass.draw(i == 0 ? 6 : corners - 6, 1, i == 0 ? 0 : 6, 0);
			}
		}
	}

	/** The file has the corners just as the graphics card wants them: place, direction, place in the picture, colour. */
	private static void load() {
		byte[] file = {};
		try (var in = GubbySun.class.getResourceAsStream("/assets/seedhorizon/gubby.mesh")) {
			if (in != null) file = in.readAllBytes();
		} catch (IOException e) {
			SeedHorizon.LOG.warn("No rabbit today", e);
		}
		corners = 6 + file.length / BYTES;
		var b = MemoryUtil.memAlloc(corners * BYTES);
		try {
			for (int c : new int[]{0, 1, 2, 2, 1, 3}) b.putFloat((c & 1) * 2 - 1).putFloat((c >> 1) * 2 - 1).putFloat(0).putFloat(0).putFloat(0).putFloat(1).putFloat(-9).putFloat(-9).putInt(-1);
			b.put(file, 0, (corners - 6) * BYTES).flip();
			model = RenderSystem.getDevice().createBuffer(() -> "Gubby", GpuBuffer.USAGE_VERTEX, b);
		} finally {
			MemoryUtil.memFree(b);
		}
	}
}
