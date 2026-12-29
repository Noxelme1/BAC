package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The game draws nobody whose chunk has not been built yet. Whoever flies ahead of the chunks would not see themselves above the distant land. */
@Mixin(LevelExtractor.class)
public class EntityVisibleMixin {
	@Inject(method = "isEntityVisible", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$self(CallbackInfoReturnable<Boolean> ci, @Local(argsOnly = true) Entity e) {
		var p = Minecraft.getInstance().player;
		if (p != null && (e == p || e.hasIndirectPassenger(p))) ci.setReturnValue(true);
	}
}
