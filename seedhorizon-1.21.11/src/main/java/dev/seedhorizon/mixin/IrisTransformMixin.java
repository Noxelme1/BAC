package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.seedhorizon.compat.PackShaders;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Teaches the terrain shaders of packs to read our tiles. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.TransformPatcher", remap = false)
public class IrisTransformMixin {
	@Inject(method = "patchVanilla", at = @At("RETURN"), cancellable = true, require = 0)
	private static void seedhorizon$tiles(CallbackInfoReturnable<Map<Object, String>> cir, @Local(argsOnly = true, ordinal = 0) String name) {
		if (cir.getReturnValue() != null) cir.setReturnValue(PackShaders.terrain(name, cir.getReturnValue()));
	}
}
