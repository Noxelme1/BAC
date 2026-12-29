package kaptainwutax.seedcrackerX.render;

import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

/** SeedCrackerX (MIT, KaptainWutax and 19MisterX98) adapted to Minecraft 26.2 for BigAhhhChunks: the outline of a find shows through walls. */
public final class NoDepthLayer {
	public static final RenderType LINES_NO_DEPTH_LAYER = RenderType.create("seedcrackerx_no_depth", RenderSetup.builder(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath("seedcrackerx", "pipeline/lines_no_depth")).withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false)).build())
		.setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING).createRenderSetup());
	private NoDepthLayer() {}
}
