package dev.seedhorizon.mixin;

import dev.seedhorizon.FarView;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Iris builds all chunks anew when it uses a pack in a dimension for the first time. Those around the player do not change by looking through a portal. */
@Mixin(LevelExtractor.class)
public class LevelExtractorMixin {
	@Inject(method = "allChanged", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$keep(CallbackInfo ci) { if (FarView.drawing) ci.cancel(); }
}
