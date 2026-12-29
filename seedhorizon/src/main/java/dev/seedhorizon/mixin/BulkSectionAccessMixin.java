package dev.seedhorizon.mixin;

import dev.seedhorizon.Preview;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.BulkSectionAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ores lock the sections of chunks. A stand-in world has none, and mods do put ores in between their trees. */
@Mixin(BulkSectionAccess.class)
abstract class BulkSectionAccessMixin {
	@Shadow @Final private LevelAccessor level;

	@Inject(method = "getSection", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$none(BlockPos pos, CallbackInfoReturnable<LevelChunkSection> cir) {
		if (level instanceof Preview) cir.setReturnValue(null);
	}
}
