package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.seedhorizon.Config;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

/** Windows is handed the pictures by DirectX, the way the game can do itself but only does when told to. With the drivers' own way for Vulkan the main thread waits for milliseconds in each picture. The game still checks whether the card can do it. */
@Mixin(Minecraft.class)
public class DirectPresentMixin {
	@ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE", target = "Ljava/lang/Boolean;booleanValue()Z", ordinal = 0),
		slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/client/Options;preferDXGIPresent()Lnet/minecraft/client/OptionInstance;")), require = 0)
	private boolean seedhorizon$directPresent(boolean chosen) { return System.getProperty("lodtest.nodirect") == null && (chosen || Config.INSTANCE.directPresent); }
}
