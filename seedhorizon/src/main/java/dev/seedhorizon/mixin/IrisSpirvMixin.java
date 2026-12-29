package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.seedhorizon.compat.ShaderCache;
import java.nio.ByteBuffer;
import java.util.List;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** The same for what the graphics card gets with Vulkan. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanShaderCompiler", remap = false)
public class IrisSpirvMixin {
	@WrapMethod(method = "compile", require = 0)
	private ByteBuffer seedhorizon$known(String name, PatchShaderType type, String source, Operation<ByteBuffer> compile) {
		var question = List.of(type, source);
		var known = ShaderCache.findBytes("spirv", question);
		if (known != null && known.length > 0) return MemoryUtil.memAlloc(known.length).put(known).flip();
		var made = compile.call(name, type, source);
		var bytes = new byte[made.remaining()];
		made.get(made.position(), bytes);
		ShaderCache.keepBytes("spirv", question, bytes);
		return made;
	}
}
