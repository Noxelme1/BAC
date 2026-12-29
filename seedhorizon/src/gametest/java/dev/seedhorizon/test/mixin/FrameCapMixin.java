package dev.seedhorizon.test.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.platform.FramerateLimitTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Without a limit a test takes the whole graphics card, and videos and streams on the other screen stutter. Measuring needs -Plodtest.cap=260. */
@Mixin(FramerateLimitTracker.class)
public class FrameCapMixin {
	private static final int CAP = Integer.getInteger("lodtest.cap", 30);

	@ModifyReturnValue(method = "getFramerateLimit", at = @At("RETURN"))
	private int seedhorizon$modest(int limit) { return Math.min(limit, CAP); }
}
