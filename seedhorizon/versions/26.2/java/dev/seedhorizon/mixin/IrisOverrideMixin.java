package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import com.mojang.blaze3d.opengl.GlRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.compat.IrisPull;
import net.irisshaders.iris.Iris;
import org.spongepowered.asm.mixin.Mixin;

/** Gives our pipelines the programs of IrisPull. Everything else is up to Iris. */
@Mixin(targets = "com.mojang.blaze3d.opengl.GlDevice")
public class IrisOverrideMixin {
	@WrapMethod(method = "getOrCompilePipeline")
	private GlRenderPipeline seedhorizon$pull(RenderPipeline pipeline, Operation<GlRenderPipeline> original) {
		if (LodRenderer.pulled(pipeline) < 0) return original.call(pipeline);
		var shader = IrisPull.find(Iris.getPipelineManager().getPipelineNullable(), pipeline);
		return shader == null ? original.call(pipeline) : new GlRenderPipeline(pipeline, shader);
	}
}
