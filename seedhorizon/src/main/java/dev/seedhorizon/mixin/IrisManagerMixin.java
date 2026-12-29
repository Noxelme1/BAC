package dev.seedhorizon.mixin;

import dev.seedhorizon.compat.IrisPortal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Iris throws away the shaders of all dimensions whenever the player changes to another one, and compiles them anew, which takes seconds. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.PipelineManager", remap = false)
public class IrisManagerMixin {
	@Inject(method = "destroyPipeline", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$keep(CallbackInfo ci) { if (IrisPortal.keeps()) ci.cancel(); }
}
