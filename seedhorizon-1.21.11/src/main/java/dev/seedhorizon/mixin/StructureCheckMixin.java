package dev.seedhorizon.mixin;

import dev.seedhorizon.Preview;
import net.minecraft.world.entity.variant.SpawnContext;
import net.minecraft.world.entity.variant.StructureCheck;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The cat of a witch's hut looks for its hut in the real world. Waiting for a chunk there blocks a thread, for ever if the world is being left. */
@Mixin(StructureCheck.class)
public class StructureCheckMixin {
	@Inject(method = "test(Lnet/minecraft/world/entity/variant/SpawnContext;)Z", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$no(SpawnContext context, CallbackInfoReturnable<Boolean> cir) {
		if (context.level() instanceof Preview) cir.setReturnValue(false);
	}
}
