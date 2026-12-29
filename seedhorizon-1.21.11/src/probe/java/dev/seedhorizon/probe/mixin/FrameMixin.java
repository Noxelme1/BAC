package dev.seedhorizon.probe.mixin;

import dev.seedhorizon.probe.Speed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class FrameMixin {
	@Inject(method = "render", at = @At("HEAD"))
	private void seedhorizon$before(CallbackInfo ci) { Speed.before(Minecraft.getInstance()); }

	@Inject(method = "render", at = @At("RETURN"))
	private void seedhorizon$after(CallbackInfo ci) { Speed.after(Minecraft.getInstance()); }
}
