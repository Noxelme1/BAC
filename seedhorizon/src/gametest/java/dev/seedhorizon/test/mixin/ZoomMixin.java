package dev.seedhorizon.test.mixin;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Stands in for a zoom mod. */
@Mixin(value = Camera.class, priority = 900)
public class ZoomMixin {
	@ModifyVariable(method = "setupPerspective", at = @At("HEAD"), argsOnly = true, ordinal = 2)
	private float seedhorizon$zoom(float fov) { return fov / Float.parseFloat(System.getProperty("lodtest.zoom", "1")); }
}
