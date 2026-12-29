package dev.seedhorizon.mixin;

import dev.seedhorizon.Nearby;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionRenderDispatcher.RenderSection.class)
public class RenderSectionMixin {
	@Inject(method = "setSectionMesh", at = @At("RETURN"))
	private void seedhorizon$replaced(SectionMesh mesh, CallbackInfoReturnable<SectionMesh> cir) { Nearby.changed(null); }

	@Inject(method = "reset", at = @At("RETURN"))
	private void seedhorizon$reset(CallbackInfo ci) { Nearby.changed(null); }

	/** It lies somewhere else from now on. */
	@Inject(method = "setSectionNode", at = @At("RETURN"))
	private void seedhorizon$moved(long node, CallbackInfo ci) { Nearby.changed(null); }
}
