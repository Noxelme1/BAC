package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.seedhorizon.compat.IrisCompat;
import dev.seedhorizon.compat.IrisPull;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Packs fade chunks in with mc_chunkFade. Iris sets it to -1 for everything that Sodium does not draw, and some packs
 * (Complementary) then hide the geometry completely. Our tiles use the vanilla terrain programs, so make those fully visible.
 * They also learn to lay every single corner onto the ball, see between.glsl.
 * The one with holes also learns to dissolve like LodRenderer.DISSOLVE. The place in the texture matrix has no effect otherwise.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.TransformPatcher", remap = false)
public class IrisTransformMixin {
	@Inject(method = "patchVanilla", at = @At("RETURN"), cancellable = true, require = 0)
	private static void seedhorizon$visibleTerrain(CallbackInfoReturnable<Map<Object, String>> cir, @Local(argsOnly = true, ordinal = 0) String name) {
		if (cir.getReturnValue() == null) return;
		String which = name.toLowerCase(java.util.Locale.ROOT);
		boolean pull = which.startsWith(IrisPull.PREFIX);
		if (pull) which = which.substring(IrisPull.PREFIX.length());
		if (!which.startsWith("terrain_")) return;
		var out = new java.util.HashMap<>(cir.getReturnValue());
		out.replaceAll((k, v) -> v == null ? null : v.replaceAll("mc_chunkFade\\s*=\\s*-\\s*1\\.0", "mc_chunkFade = 1.0"));
		if (pull && !which.equals("terrain_translucent")) {
			boolean solid = which.equals("terrain_solid");
			out.replaceAll((k, v) -> v == null || !String.valueOf(k).equals("FRAGMENT") ? v : IrisPull.whole(v, solid));
		}
		if (which.equals("terrain_cutout")) out.replaceAll((k, v) -> v == null || !String.valueOf(k).equals("FRAGMENT") || !v.contains("} iris_transforms;") ? v : v.replaceFirst("void main\\(\\s*\\)\\s*\\{",
			"void main() {\nfloat seedhorizon_noise = fract(52.9829189f * fract(dot(gl_FragCoord.xy, vec2(0.06711056f, 0.00583715f))));\n"
			+ "if (iris_transforms.TextureMat[2].w >= 1.0f && seedhorizon_noise >= iris_transforms.TextureMat[2].w - 1.0f || iris_transforms.TextureMat[2].w <= -1.0f && seedhorizon_noise < -1.0f - iris_transforms.TextureMat[2].w) discard;"));
		// See LodRenderer.sink.
		boolean water = which.equals("terrain_translucent");
		String program = which;
		// The first mention is where it comes from the buffer, and that name has to stay.
		out.replaceAll((k, v) -> {
			if (v == null || !String.valueOf(k).equals("VERTEX")) return v;
			int at = v.indexOf("} iris_transforms;");
			boolean bends = at > 0 && v.lastIndexOf("in vec3 iris_Position;", at) >= 0;
			if (pull) IrisPull.learnt(program, bends);
			else IrisCompat.bent(program, bends);
			at += "} iris_transforms;".length();
			return bends ? ((pull ? IrisPull.vertex(v.substring(0, at)) + "\n" + IrisCompat.PULL_PLACE : v.substring(0, at) + "\n" + IrisCompat.BETWEEN) + (pull ? IrisPull.inputs(v.substring(at)) : v.substring(at)).replaceAll("\\biris_Position\\b", "seedhorizon_position"))
				// Iris turns the depth around twice, and far away hardly anything is left of it then. The game's own way is exact.
				.replaceAll("gl_Position\\.z\\s*=\\s*0?\\.50*f?\\s*\\*\\s*\\(\\s*gl_Position\\.w\\s*-\\s*gl_Position\\.z\\s*\\)\\s*;",
					"$0\nif (iris_transforms.TextureMat[2].x != 0.0f && iris_ProjMat[2].w == -1.0f) gl_Position.z = iris_ProjMat[3].z" + (water ? "" : " * gl_Position.w / (gl_Position.w + seedhorizon_sunk)") + " - iris_ProjMat[2].z * gl_Position.w;") : v;
		});
		cir.setReturnValue(out);
	}
}
