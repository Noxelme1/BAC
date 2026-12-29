package dev.seedhorizon.mixin;

import dev.seedhorizon.SeedHorizon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Options.class)
public class OptionsMixin {
	@Unique private static final OptionInstance<Double> seedhorizon$noFade = new OptionInstance<>("seedhorizon.no_fade", OptionInstance.noTooltip(),
		(c, v) -> Component.empty(), OptionInstance.UnitDouble.INSTANCE, 0.0, v -> {});

	/** New chunks normally fade in from the sky. With distant terrain already there that looks like holes. Menus still see the real setting. */
	@Inject(method = "chunkSectionFadeInTime", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$noFade(CallbackInfoReturnable<OptionInstance<Double>> cir) {
		if (SeedHorizon.lodRange() > 0 && Minecraft.getInstance().screen == null) cir.setReturnValue(seedhorizon$noFade);
	}
}
