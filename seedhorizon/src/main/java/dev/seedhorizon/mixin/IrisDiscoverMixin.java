package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.compat.ShaderCache;
import java.util.Map;
import java.util.function.Function;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Like IrisCacheMixin, for the look at what a shader uses. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.vulkan.VulkanShaderPatcher", remap = false)
public class IrisDiscoverMixin {
	@WrapOperation(method = "discover", at = @At(value = "INVOKE", target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"), require = 0)
	private static Object seedhorizon$known(Map<Object, Object> known, Object key, Function<Object, Object> make, Operation<Object> compute) {
		if (known.containsKey(key)) return compute.call(known, key, make);
		var v = ShaderCache.find("discover", key);
		if (v != null) {
			known.put(key, v);
			return v;
		}
		v = compute.call(known, key, make);
		if (v != null) ShaderCache.keep("discover", key, v);
		return v;
	}
}
