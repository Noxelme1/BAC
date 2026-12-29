package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import dev.seedhorizon.CardMemory;
import dev.seedhorizon.Slab;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The game lets the card finish everything else after every single write into a buffer. This version has no list of commands that
 * comes before those of the frame, so all writes of land share one such wait, right before anything is drawn.
 */
@Mixin(targets = "com.mojang.blaze3d.vulkan.VulkanCommandEncoder")
public abstract class VulkanCommandEncoderMixin {
	@Shadow @Final private VulkanDevice device;
	@Shadow private void memoryBarrier(MemoryStack stack) {}
	@Unique private boolean seedhorizon$wrote;

	@WrapOperation(method = "writeToBuffer", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V"))
	private void seedhorizon$noWait(@Coerce Object self, MemoryStack stack, Operation<Void> original) {
		if (Slab.writing) seedhorizon$wrote = true;
		else {
			seedhorizon$wrote = false;
			original.call(self, stack);
		}
	}

	@WrapOperation(method = "writeToBuffer", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;commandBuffer()Lorg/lwjgl/vulkan/VkCommandBuffer;"))
	private VkCommandBuffer seedhorizon$memory(@Coerce Object self, Operation<VkCommandBuffer> original) {
		var buffer = original.call(self);
		if (Slab.writing) CardMemory.found(buffer.getDevice().getPhysicalDevice(), device.vma());
		return buffer;
	}

	@Inject(method = "createRenderPass", at = @At("HEAD"))
	private void seedhorizon$wait(CallbackInfoReturnable<RenderPassBackend> cir) {
		if (!seedhorizon$wrote) return;
		seedhorizon$wrote = false;
		try (var stack = MemoryStack.stackPush()) { memoryBarrier(stack); }
	}
}
