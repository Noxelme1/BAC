package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The game draws nobody whose chunk has not been built yet. Whoever flies ahead of the chunks would not see themselves above the distant land. */
@Mixin(LevelRenderer.class)
public class EntityVisibleMixin {
	@ModifyExpressionValue(method = "extractVisibleEntities", at = {
		@At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z"),
		@At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiledAndVisible(Lnet/minecraft/core/BlockPos;)Z")
	})
	private boolean seedhorizon$self(boolean seen, @Local Entity e) {
		var p = Minecraft.getInstance().player;
		return seen || p != null && (e == p || e.hasIndirectPassenger(p));
	}
}
