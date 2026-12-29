package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.compat.ShaderCache;
import java.util.Map;
import java.util.function.Function;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Iris remembers translated shaders only until the game ends. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.TransformPatcher", remap = false)
public class IrisCacheMixin {
	@WrapOperation(method = {"transform", "transformCompute"}, at = @At(value = "INVOKE", target = "Ljava/util/Map;containsKey(Ljava/lang/Object;)Z"), require = 0)
	private static boolean seedhorizon$known(Map<Object, Object> known, Object key, Operation<Boolean> has) {
		if (has.call(known, key)) return true;
		var v = ShaderCache.find("text", key);
		if (v != null) known.put(key, v);
		return v != null;
	}

	@WrapOperation(method = {"transform", "transformCompute"}, at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"), require = 0)
	private static Object seedhorizon$keep(Map<Object, Object> known, Object key, Object v, Operation<Object> put) {
		if (v != null) ShaderCache.keep("text", key, v);
		return put.call(known, key, v);
	}

	@WrapOperation(method = "patchProgram", at = @At(value = "INVOKE", target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"), require = 0)
	private static Object seedhorizon$program(Map<Object, Object> known, Object key, Function<Object, Object> make, Operation<Object> compute) {
		if (!known.containsKey(key)) {
			var v = ShaderCache.find("program", key);
			if (v != null) {
				known.put(key, v);
				return v;
			}
			v = compute.call(known, key, make);
			if (v != null) ShaderCache.keep("program", key, v);
			return v;
		}
		return compute.call(known, key, make);
	}
}
