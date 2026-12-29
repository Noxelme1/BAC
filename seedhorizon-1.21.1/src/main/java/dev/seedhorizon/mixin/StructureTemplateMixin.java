package dev.seedhorizon.mixin;

import dev.seedhorizon.Preview;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Nobody sees villagers and cats in the distance, and creating them asks the real world for chunks. */
@Mixin(StructureTemplate.class)
public class StructureTemplateMixin {
	@Inject(method = "addEntitiesToWorld", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$none(CallbackInfo ci, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) ServerLevelAccessor level) {
		if (level instanceof Preview) ci.cancel();
	}
}
