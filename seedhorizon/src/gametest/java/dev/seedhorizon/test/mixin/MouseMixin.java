package dev.seedhorizon.test.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Whoever sits at the machine keeps the mouse, and does not turn the view of a test. */
@Mixin(MouseHandler.class)
public class MouseMixin {
	@Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$leave(CallbackInfo ci) { ci.cancel(); }
}
