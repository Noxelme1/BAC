package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.seedhorizon.compat.IrisFar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Notes which program of a pack is being read, see IrisDefinesMixin. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.programs.ProgramSet", remap = false)
public class IrisSourceMixin {
	@Inject(method = "readProgramSource*", at = @At("HEAD"), require = 0)
	private static void seedhorizon$begin(CallbackInfoReturnable<?> cir, @Local(argsOnly = true) String program) { if (IrisFar.ON) IrisFar.READING.set(program); }

	@Inject(method = "readProgramSource*", at = @At("RETURN"), require = 0)
	private static void seedhorizon$end(CallbackInfoReturnable<?> cir) { IrisFar.READING.remove(); }
}
