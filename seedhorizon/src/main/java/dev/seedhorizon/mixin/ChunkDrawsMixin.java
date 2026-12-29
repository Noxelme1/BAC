package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.Nearby;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Real chunks without Sodium, see Nearby. */
@Mixin(LevelRenderer.class)
public class ChunkDrawsMixin {
	@Shadow private SectionRenderDispatcher sectionRenderDispatcher;
	@Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;
	@Shadow @Final private OptionsRenderState optionsRenderState;
	@Shadow @Final private LevelRenderState levelRenderState;

	@WrapOperation(method = "prepareChunkRendersIndirect", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;extractSectionDrawGroups(ZLjava/util/List;Ljava/util/Map;)I"), require = 0)
	private int seedhorizon$collect(LevelRenderer self, boolean ordered, List<DynamicGpuData.ChunkSectionInfo> infos, Map<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> groups, Operation<Integer> original) {
		if (Nearby.off || sectionRenderDispatcher == null) return original.call(self, ordered, infos, groups);
		return Nearby.extract(sectionRenderDispatcher, visibleSections, optionsRenderState.chunkSectionFadeInTime, levelRenderState.cameraRenderState.pos, ordered, infos, groups);
	}
}
