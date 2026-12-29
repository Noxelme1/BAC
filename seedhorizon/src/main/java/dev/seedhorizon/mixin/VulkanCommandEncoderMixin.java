package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.seedhorizon.CardMemory;
import dev.seedhorizon.Slab;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/**
 * The game writes into a buffer in the middle of a frame and lets the card finish everything else for it, which cost half of
 * the frame rate while flying. Land goes the way of new buffers instead: all together, before the frame starts.
 */
@Mixin(targets = "com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder")
public abstract class VulkanCommandEncoderMixin {
	@Shadow @Final private VulkanDevice device;
	@Shadow abstract VkCommandBuffer objectInitCommandBuffer();

	@WrapOperation(method = "writeToBuffer", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;commandBuffer()Lorg/lwjgl/vulkan/VkCommandBuffer;"))
	private VkCommandBuffer seedhorizon$early(@Coerce Object self, Operation<VkCommandBuffer> original) {
		if (!Slab.writing) return original.call(self);
		var buffer = objectInitCommandBuffer();
		CardMemory.found(buffer.getDevice().getPhysicalDevice(), device.vma());
		return buffer;
	}

	@WrapOperation(method = "writeToBuffer", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V"))
	private void seedhorizon$noWait(@Coerce Object self, MemoryStack stack, Operation<Void> original) {
		if (!Slab.writing) original.call(self, stack);
	}
}
