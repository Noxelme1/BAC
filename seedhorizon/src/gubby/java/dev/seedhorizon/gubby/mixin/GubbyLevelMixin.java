package dev.seedhorizon.gubby.mixin;

import dev.seedhorizon.gubby.GubbySun;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Comes after LevelRendererMixin at the beginning, and after Iris at the end. */
@Mixin(value = LevelRenderer.class, priority = 2100)
public class GubbyLevelMixin {
	@Inject(method = "render", at = @At("HEAD"))
	private void gubby$begin(CallbackInfo ci) { GubbySun.begin(); }

	@Inject(method = "render", at = @At("RETURN"))
	private void gubby$end(CallbackInfo ci) { GubbySun.end(); }
}
