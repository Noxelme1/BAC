package dev.seedhorizon;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPassLayouts;

/** Smooths the stairs along edges in the finished picture of the world, before the game puts its menus and texts on it. */
public final class Smooth {
	private static final RenderPipeline FAST = pipeline("smooth_fast", 6), NICE = pipeline("smooth_nice", 16);
	private static GpuTexture copy;
	private static GpuTextureView view;

	private Smooth() {}

	private static RenderPipeline pipeline(String name, int reach) {
		return RenderPipeline.builder()
			.withLocation(SeedHorizon.id("pipeline/" + name))
			.withVertexShader(SeedHorizon.id("core/depth"))
			.withFragmentShader(SeedHorizon.id("core/smooth"))
			.withShaderDefine("REACH", reach)
			.withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.build();
	}

	/** With no pass open. */
	public static void run() {
		var how = Config.INSTANCE.smooth;
		if (how == Config.Smoothing.OFF || how == Config.Smoothing.TEMPORAL) {
			if (copy != null) forget();
			return;
		}
		var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		var from = main.getColorTexture();
		var device = RenderSystem.getDevice();
		if (copy == null || copy.getWidth(0) != main.width || copy.getHeight(0) != main.height || copy.getFormat() != from.getFormat()) {
			if (copy != null) forget();
			copy = device.createTexture("SeedHorizon smooth", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, from.getFormat(), main.width, main.height, 1, 1);
			view = device.createTextureView(copy);
		}
		var encoder = device.createCommandEncoder();
		encoder.copyTextureToTexture(from, copy, 0, 0, 0, 0, 0, main.width, main.height);
		try (var pass = encoder.createRenderPass(() -> "SeedHorizon smooth", RenderPassLayouts.COLOR_ONLY, main.getColorTextureView(), Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(how == Config.Smoothing.FAST ? FAST : NICE, pass.activeSubpass()));
			pass.setUniform("InSampler", view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
	}

	private static void forget() {
		view.close();
		copy.close();
		view = null;
		copy = null;
	}
}
