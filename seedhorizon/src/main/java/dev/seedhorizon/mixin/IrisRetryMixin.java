package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.compat.IrisFar;
import net.irisshaders.iris.gl.buffer.ShaderStorageBufferHolder;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** A pack whose programs for far land do not fit ours is used the usual way. Iris would turn off all shaders. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.Iris", remap = false)
public class IrisRetryMixin {
	@WrapOperation(method = "createPipeline", at = @At(value = "NEW", target = "net/irisshaders/iris/pipeline/IrisRenderingPipeline"), require = 0)
	private static IrisRenderingPipeline seedhorizon$again(ProgramSet programs, Operation<IrisRenderingPipeline> make) {
		if (!IrisFar.ON) return make.call(programs);
		try {
			return make.call(programs);
		} catch (Exception e) {
			dev.seedhorizon.SeedHorizon.LOG.warn("The programs of this pack for far land do not fit, so it is drawn like near land", e);
			ShaderStorageBufferHolder.forceDeleteBuffers();
			IrisFar.usual = true;
			try {
				return make.call(programs);
			} finally {
				IrisFar.usual = false;
			}
		}
	}
}
