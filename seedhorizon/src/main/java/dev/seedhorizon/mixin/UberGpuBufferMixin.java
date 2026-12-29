package dev.seedhorizon.mixin;

import com.mojang.blaze3d.vertex.UberGpuBuffer;
import dev.seedhorizon.Nearby;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every mesh comes by here before it gets its place on the card, a new place or none. */
@Mixin(UberGpuBuffer.class)
public class UberGpuBufferMixin {
	@Inject(method = "freeAllocation", at = @At("HEAD"))
	private void seedhorizon$changed(Object mesh, CallbackInfo ci) { Nearby.changed(mesh); }
}
