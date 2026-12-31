package dev.seedhorizon.mixin;

import dev.seedhorizon.Quiet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Big Globe writes what goes wrong in its scripts into the chat. What our preview does with them is nothing the player has to know. */
@Pseudo
@Mixin(targets = "builderb0y.bigglobe.scripting.ScriptErrorCatcher", remap = false)
public interface GlobeErrorMixin {
	@Inject(method = "onError(Ljava/lang/Throwable;)V", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$quiet(Throwable e, CallbackInfo ci) {
		if (Quiet.took(e)) ci.cancel();
	}
}
