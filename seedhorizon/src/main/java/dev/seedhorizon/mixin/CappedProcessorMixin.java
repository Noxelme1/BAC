package dev.seedhorizon.mixin;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.CappedProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hides a few suspicious blocks in ruins and asks the level for its seed to choose them. In a stand-in for a world on a server there is none, so the ruin stays as it is. */
@Mixin(CappedProcessor.class)
public class CappedProcessorMixin {
	@Inject(method = "finalizeProcessing", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$withoutLevel(ServerLevelAccessor level, BlockPos pos, BlockPos pivot, List<StructureTemplate.StructureBlockInfo> before, List<StructureTemplate.StructureBlockInfo> after, StructurePlaceSettings settings, CallbackInfoReturnable<List<StructureTemplate.StructureBlockInfo>> cir) {
		if (level.getLevel() == null) cir.setReturnValue(after);
	}
}
