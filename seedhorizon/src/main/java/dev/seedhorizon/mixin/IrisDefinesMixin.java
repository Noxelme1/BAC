package dev.seedhorizon.mixin;

import dev.seedhorizon.compat.IrisFar;
import java.util.ArrayList;
import net.irisshaders.iris.helpers.StringPair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Tells only the programs for far land that there is some. All others would look for it in a second depth buffer. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.preprocessor.JcppProcessor", remap = false)
public class IrisDefinesMixin {
	@ModifyVariable(method = "glslPreprocessSource*", at = @At("HEAD"), argsOnly = true, require = 0)
	private static Iterable<StringPair> seedhorizon$far(Iterable<StringPair> known) {
		if (!IrisFar.reading()) return known;
		var all = new ArrayList<StringPair>();
		for (var p : known) if (!p.key().startsWith("DISTANT_HORIZONS")) all.add(p);
		all.add(new StringPair("DISTANT_HORIZONS", ""));
		all.add(new StringPair("DISTANT_HORIZONS_TEXTURES", ""));
		return all;
	}
}
