package dev.seedhorizon.mixin;

import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.compat.IrisPortal;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Minecraft.class, priority = 900)
public class MinecraftMixin {
	/** While a world opens the game draws its loading screen but does not tick, so ticks come too late to prepare anything. */
	@Inject(method = "renderFrame", at = @At("HEAD"))
	private void seedhorizon$prepareWorld(CallbackInfo ci) {
		SeedHorizon.beforeFrame((Minecraft) (Object) this);
	}

	/** Comes before Iris looks at the new dimension. */
	@Inject(method = "updateLevelInEngines", at = @At("HEAD"))
	private void seedhorizon$keepShaders(ClientLevel level, CallbackInfo ci) {
		if (level != null && SeedHorizon.shadersActive()) IrisPortal.change();
	}

	@Inject(method = "updateLevelInEngines", at = @At("RETURN"))
	private void seedhorizon$changed(ClientLevel level, CallbackInfo ci) { if (level != null && SeedHorizon.shadersActive()) IrisPortal.changed(); }
}
