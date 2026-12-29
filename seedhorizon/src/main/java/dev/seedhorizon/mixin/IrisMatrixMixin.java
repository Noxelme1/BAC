package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.seedhorizon.compat.ShaderCache;
import java.util.List;
import java.util.Map;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Like IrisCacheMixin, for the matrices and what a shader reads from every corner. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.WorldShaderTransformer", remap = false)
public class IrisMatrixMixin {
	@SuppressWarnings("unchecked")
	@WrapMethod(method = "patchMatrices", require = 0)
	private static Map<PatchShaderType, String> seedhorizon$known(Map<PatchShaderType, String> sources, boolean intensity, Operation<Map<PatchShaderType, String>> patch) {
		var question = List.of(sources, intensity);
		var v = ShaderCache.find("matrices", question);
		if (v != null) return (Map<PatchShaderType, String>) v;
		var made = patch.call(sources, intensity);
		if (made != null) ShaderCache.keep("matrices", question, made);
		return made;
	}

	@WrapMethod(method = "attributes", require = 0)
	private static List<?> seedhorizon$attributes(String source, List<?> formats, Operation<List<?>> look) {
		var question = List.of(source, formats);
		if (ShaderCache.find("attributes", question) instanceof List<?> l) return l;
		var made = look.call(source, formats);
		if (made != null) ShaderCache.keep("attributes", question, made);
		return made;
	}
}
