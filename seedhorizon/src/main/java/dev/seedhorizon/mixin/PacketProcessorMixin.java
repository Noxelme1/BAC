package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.seedhorizon.PortalRenderer;
import net.minecraft.network.PacketProcessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Right after stepping through a portal the chunks come in small portions, in their usual order: what they show is on screen already. */
@Mixin(PacketProcessor.class)
public class PacketProcessorMixin {
	@Unique private long seedhorizon$since;

	@Inject(method = "processQueuedPackets", at = @At("HEAD"))
	private void seedhorizon$begin(CallbackInfo ci) { seedhorizon$since = System.nanoTime(); }

	@ModifyExpressionValue(method = "processQueuedPackets", at = @At(value = "INVOKE", target = "Ljava/util/Queue;isEmpty()Z"))
	private boolean seedhorizon$portion(boolean empty) { return empty || RenderSystem.isOnRenderThread() && PortalRenderer.busy(seedhorizon$since); }
}
