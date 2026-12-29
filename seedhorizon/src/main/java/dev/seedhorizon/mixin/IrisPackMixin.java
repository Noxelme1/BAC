package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** IrisPortal reads the programs of the other dimension on another thread. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.ShaderPack", remap = false)
public class IrisPackMixin {
	@WrapMethod(method = "getProgramSet", require = 0)
	private ProgramSet seedhorizon$oneAtATime(NamespacedId dimension, Operation<ProgramSet> read) {
		synchronized (this) {
			return read.call(dimension);
		}
	}
}
