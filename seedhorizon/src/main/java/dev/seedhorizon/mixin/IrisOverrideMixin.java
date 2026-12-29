package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import dev.seedhorizon.compat.IrisPull;
import java.util.List;
import net.irisshaders.iris.mixinterface.FrontendRenderPipelineAccess;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/** Gives land that lies in shared buffers its own programs, see IrisPull. They have no vertex format, which Iris does not expect. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.WorldRenderPass", remap = false)
public class IrisOverrideMixin {
	@Shadow @Final private IrisRenderingPipeline iris;

	@WrapMethod(method = "overridePipeline", require = 0)
	private FrontendRenderPipeline seedhorizon$pull(FrontendRenderPipeline pipeline, Operation<FrontendRenderPipeline> original) {
		var source = pipeline.backendRenderPipeline() instanceof net.irisshaders.iris.pipeline.IrisRenderPipeline p ? p.source() : ((FrontendRenderPipelineAccess) (Object) pipeline).iris$getSource();
		var shader = IrisPull.find(iris, source);
		return shader == null ? original.call(pipeline) : shader.override(source, pipeline, List.of());
	}
}
