package dev.seedhorizon.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ocean monuments, ruins, huts and mansions bring their mobs along while they are built. In a stand-in for a world on a server there is no level to put them in, and the rest of the building would be missing. */
@Mixin(EntityType.class)
public class EntityTypeMixin {
	@Inject(method = "create(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/EntitySpawnReason;)Lnet/minecraft/world/entity/Entity;", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$withoutLevel(Level level, EntitySpawnReason reason, CallbackInfoReturnable<Entity> cir) {
		if (level == null) cir.setReturnValue(null);
	}
}
