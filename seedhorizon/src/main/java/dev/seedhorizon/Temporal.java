package dev.seedhorizon;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.Optional;
import java.util.function.ObjIntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Smoothing over time. Every picture of the world is moved by a part of a pixel, always another one, and mixed with the last
 * ones, which are shifted to where their land is now. So each pixel shows the mean of everything that lies in it, and what is
 * smaller than a pixel no longer flickers. The hand, menus and texts come later and stay as they are. Not with shader packs.
 */
public final class Temporal {
	private static final GpuFormat FORMAT = GpuFormat.RGBA16_FLOAT;
	private static final RenderPassLayout KEPT = RenderPassLayout.simple("SeedHorizon temporal", FORMAT);
	/** Places in the pixel until they come again. */
	private static final int PLACES = 16;
	private static final RenderPipeline MIX = RenderPipeline.builder()
		.withLocation(SeedHorizon.id("pipeline/temporal"))
		.withVertexShader(SeedHorizon.id("core/depth"))
		.withFragmentShader(SeedHorizon.id("core/temporal"))
		.withBindGroupLayout(BindGroupLayout.builder().withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("BeforeSampler", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("Moved", UniformType.UNIFORM_BUFFER).build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_ALL))
		.build();
	private static final RenderPipeline SHOW = RenderPipeline.builder()
		.withLocation(SeedHorizon.id("pipeline/temporal_show"))
		.withVertexShader(SeedHorizon.id("core/depth"))
		.withFragmentShader(SeedHorizon.id("core/temporal_show"))
		.withShaderDefine("SHARP", .12F)
		.withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_COLOR))
		.build();

	private static final GpuTexture[] kept = new GpuTexture[2];
	private static final GpuTextureView[] keptView = new GpuTextureView[2];
	private static MappableRingBuffer moved;
	private static int frame, newest;
	/** Whether this picture was moved, and whether there is one before it. */
	private static boolean shifted, known;
	private static float x, y;
	private static final Matrix4d now = new Matrix4d(), before = new Matrix4d();
	private static Vec3 pos = Vec3.ZERO, posBefore = Vec3.ZERO;
	private static Object level;

	/** For tests: called when the work begins and when it is done. */
	public static ObjIntConsumer<RenderPass> timer;

	private Temporal() {}

	/** Before the game hands out the projection of a picture: moves it a little. */
	public static void shift(Matrix4f projection, CameraRenderState camera) {
		if (FarView.drawing) return;
		shifted = false;
		if (Config.INSTANCE.smooth != Config.Smoothing.TEMPORAL || SeedHorizon.shadersActive() || camera.isPanoramicMode) {
			if (kept[0] != null) forget();
			return;
		}
		var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		if (main.getDepthTexture() == null) return;
		before.set(now);
		posBefore = pos;
		now.set(projection).mul(new Matrix4d(camera.viewRotationMatrix));
		pos = camera.pos;
		frame = frame % PLACES + 1;
		x = (part(frame, 2) - .5F) * 2 / main.width;
		y = (part(frame, 3) - .5F) * 2 / main.height;
		projection.translateLocal(x, y, 0);
		shifted = true;
	}

	/** Numbers between 0 and 1 that fill the gaps between the earlier ones. */
	private static float part(int i, int base) {
		float r = 0, f = 1;
		for (; i > 0; i /= base) r += (f /= base) * (i % base);
		return r;
	}

	/** After the world and before the hand, with no pass open. */
	public static void mix() {
		if (FarView.drawing || !shifted) return;
		shifted = false;
		var mc = Minecraft.getInstance();
		var main = mc.gameRenderer.mainRenderTarget();
		var device = RenderSystem.getDevice();
		if (kept[0] == null || kept[0].getWidth(0) != main.width || kept[0].getHeight(0) != main.height) {
			forget();
			for (int i = 0; i < 2; i++) {
				kept[i] = device.createTexture("SeedHorizon temporal", GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, FORMAT, main.width, main.height, 1, 1);
				keptView[i] = device.createTextureView(kept[i]);
			}
		}
		if (level != mc.level) known = false;
		level = mc.level;
		if (moved == null) moved = new MappableRingBuffer(() -> "SeedHorizon temporal", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 80);
		moved.rotate();
		// From a place in this picture to the same land in the one before.
		var back = new Matrix4f(new Matrix4d(before).translate(pos.x - posBefore.x, pos.y - posBefore.y, pos.z - posBefore.z).mul(now.invert(new Matrix4d())));
		try (var map = moved.currentBuffer().map(false, true)) {
			long to = MemoryUtil.memAddress(map.data());
			for (int i = 0; i < 16; i++) MemoryUtil.memPutFloat(to + i * 4L, back.get(i >> 2, i & 3));
			MemoryUtil.memPutFloat(to + 64, x);
			MemoryUtil.memPutFloat(to + 68, y);
			MemoryUtil.memPutFloat(to + 72, known ? 1 : 0);
			MemoryUtil.memPutFloat(to + 76, 0);
		}
		int old = newest;
		newest ^= 1;
		known = true;
		var encoder = device.createCommandEncoder();
		var cache = RenderSystem.getSamplerCache();
		var exact = cache.getClampToEdge(FilterMode.NEAREST);
		try (var pass = encoder.createRenderPass(() -> "SeedHorizon temporal", KEPT, keptView[newest], Optional.empty())) {
			if (timer != null) timer.accept(pass, 0);
			pass.setPipeline(RenderSystem.getCompiledPipeline(MIX, pass.activeSubpass()));
			pass.setUniform("InSampler", main.getColorTextureView(), exact);
			pass.setUniform("DepthSampler", main.getDepthTextureView(), exact);
			pass.setUniform("BeforeSampler", keptView[old], cache.getClampToEdge(FilterMode.LINEAR));
			pass.setUniform("Moved", moved.currentBuffer());
			pass.draw(3, 1, 0, 0);
		}
		try (var pass = encoder.createRenderPass(() -> "SeedHorizon temporal", RenderPassLayouts.COLOR_ONLY, main.getColorTextureView(), Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(SHOW, pass.activeSubpass()));
			pass.setUniform("InSampler", keptView[newest], exact);
			pass.draw(3, 1, 0, 0);
			if (timer != null) timer.accept(pass, 1);
		}
	}

	private static void forget() {
		known = false;
		for (int i = 0; i < 2; i++) if (kept[i] != null) {
			keptView[i].close();
			kept[i].close();
			kept[i] = null;
			keptView[i] = null;
		}
	}
}
