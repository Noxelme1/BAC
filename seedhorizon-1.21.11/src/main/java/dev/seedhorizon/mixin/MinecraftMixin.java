package dev.seedhorizon.mixin;

import dev.seedhorizon.SeedHorizon;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Minecraft.class, priority = 900)
public class MinecraftMixin {
	/** While a world opens the game draws its loading screen but does not tick, so ticks come too late to prepare anything. */
	@Inject(method = "runTick", at = @At("HEAD"))
	private void seedhorizon$prepareWorld(CallbackInfo ci) { SeedHorizon.beforeFrame((Minecraft) (Object) this); }
}
