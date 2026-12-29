package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.opengl.GlProgram;
import com.mojang.blaze3d.opengl.Uniform;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.shaders.UniformType;
import dev.seedhorizon.compat.IrisPull;
import java.util.ArrayList;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Iris only connects what its own programs read. Those of IrisPull also read two buffers of ours. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.programs.ExtendedShader", remap = false)
public class IrisLayoutMixin {
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlProgram;setupBindGroupLayouts(Ljava/util/List;)V"))
	private List<BindGroupLayout> seedhorizon$buffers(List<BindGroupLayout> all, @Local(argsOnly = true, ordinal = 0) String name) {
		if (!name.startsWith(IrisPull.PREFIX)) return all;
		var more = new ArrayList<>(all);
		more.add(BindGroupLayout.builder().withUniform("seedhorizon_Places", UniformType.UNIFORM_BUFFER).withUniform("seedhorizon_Faces", UniformType.TEXEL_BUFFER, GpuFormat.RG32_UINT).build());
		return more;
	}

	/** Iris looks for everything under a name of its own, where ours are not found. */
	@Inject(method = "iris$getBlockIndex", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$ourName(int program, CharSequence name, CallbackInfoReturnable<Integer> cir) {
		if (name.toString().startsWith(IrisPull.PREFIX)) cir.setReturnValue(org.lwjgl.opengl.GL31C.glGetUniformBlockIndex(program, name));
	}

	/** The last place for a texture, as Iris counts from the first one. */
	@Inject(method = "<init>", at = @At("RETURN"))
	private void seedhorizon$apart(CallbackInfo ci) {
		var all = ((GlProgram) (Object) this).getUniforms();
		if (all.get("seedhorizon_Faces") instanceof Uniform.Utb faces) all.put("seedhorizon_Faces", new Uniform.Utb(faces.location(), net.irisshaders.iris.gl.sampler.SamplerLimits.get().getMaxTextureUnits() - 1, faces.format(), faces.texture()));
	}
}
