package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.seedhorizon.Quiet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Large trees of Big Globe wait until the chunks around are loaded. In our preview nothing ever is, see BigGlobe.place. */
@Pseudo
@Mixin(targets = {"builderb0y.bigglobe.features.NaturalTreeFeature", "builderb0y.bigglobe.features.ScriptedFeature"}, remap = false)
public class GlobeTreeMixin {
	@ModifyExpressionValue(method = "place", at = @At(value = "INVOKE", target = "Lbuilderb0y/bigglobe/features/ScriptedFeature$DelayPolicy;shouldDelay(I)Z"), require = 0)
	private boolean seedhorizon$now(boolean waits) { return waits && !Quiet.ours(); }
}
