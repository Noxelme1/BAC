package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Camera.class)
public class CameraMixin {
	@ModifyReturnValue(method = "calculateFov", at = @At("RETURN"))
	private float seedhorizon$zoom(float fov) { return Zoom.fov(fov); }

	/** Arguments are near, far, fov, width, height. */
	@ModifyVariable(method = "setupPerspective", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private float seedhorizon$extendFarPlane(float far) { return Math.max(far, SeedHorizon.farPlane()); }
}
