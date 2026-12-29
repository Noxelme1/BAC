package dev.seedhorizon.test.mixin;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.PreferredGraphicsApi;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** For runs without the mod, which would do the same. Options are read before the graphics device is created, so this already counts for the current start. */
@Mixin(Options.class)
public class BareMixin {
	@Shadow @Final private OptionInstance<PreferredGraphicsApi> preferredGraphicsBackend;
	@Shadow @Final @Mutable private PreferredGraphicsApi preferredGraphicsBackendFromStartup;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void seedhorizon$useVulkan(CallbackInfo ci) {
		if (!Boolean.getBoolean("lodtest.vulkan")) return;
		preferredGraphicsBackend.set(PreferredGraphicsApi.VULKAN);
		preferredGraphicsBackendFromStartup = PreferredGraphicsApi.VULKAN;
	}
}
