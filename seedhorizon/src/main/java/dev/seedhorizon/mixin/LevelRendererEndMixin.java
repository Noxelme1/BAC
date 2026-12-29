package dev.seedhorizon.mixin;

import dev.seedhorizon.PortalRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Comes after Iris, which finishes its picture at the same place. */
@Mixin(value = LevelRenderer.class, priority = 2000)
public class LevelRendererEndMixin {
	@Inject(method = "render", at = @At("RETURN"))
	private void seedhorizon$portalOnTop(CallbackInfo ci) { PortalRenderer.after(); }
}
