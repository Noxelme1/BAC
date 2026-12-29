package dev.seedhorizon.mixin;

import dev.seedhorizon.Config;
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

/** Options are read before the graphics device is created, so this already counts for the current start. */
@Mixin(Options.class)
public class OptionsMixin {
	@Shadow @Final private OptionInstance<PreferredGraphicsApi> preferredGraphicsBackend;
	@Shadow @Final @Mutable private PreferredGraphicsApi preferredGraphicsBackendFromStartup;

	@org.spongepowered.asm.mixin.Unique private static final OptionInstance<Double> seedhorizon$noFade = new OptionInstance<>("seedhorizon.no_fade", OptionInstance.noTooltip(),
		(c, v) -> net.minecraft.network.chat.Component.empty(), OptionInstance.UnitDouble.INSTANCE, 0.0, v -> {});

	/** New chunks normally fade in from the sky. With distant terrain already there that looks like holes. Menus still see the real setting. */
	@Inject(method = "chunkSectionFadeInTime", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$noFade(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<OptionInstance<Double>> cir) {
		if (dev.seedhorizon.SeedHorizon.lodRange() > 0 && net.minecraft.client.Minecraft.getInstance().gui.screen() == null) cir.setReturnValue(seedhorizon$noFade);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void seedhorizon$useVulkan(CallbackInfo ci) {
		if (Config.INSTANCE.leaveVulkan && preferredGraphicsBackend.get() == PreferredGraphicsApi.VULKAN) {
			preferredGraphicsBackend.set(PreferredGraphicsApi.DEFAULT);
			preferredGraphicsBackendFromStartup = PreferredGraphicsApi.DEFAULT;
		}
		if (!Config.INSTANCE.forceVulkan) return;
		preferredGraphicsBackend.set(PreferredGraphicsApi.VULKAN);
		preferredGraphicsBackendFromStartup = PreferredGraphicsApi.VULKAN;
	}
}
