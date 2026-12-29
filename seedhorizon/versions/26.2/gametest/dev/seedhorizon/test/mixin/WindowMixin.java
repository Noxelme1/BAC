package dev.seedhorizon.test.mixin;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Test runs open on the second monitor, and leave the keyboard to whoever has it. */
@Mixin(Window.class)
public class WindowMixin {
	private static final boolean BIG = Boolean.getBoolean("lodtest.full") || Boolean.getBoolean("lodtest.big");
	private static final int X = 2560 + (BIG ? 0 : 200), Y = BIG ? 0 : 200, W = BIG ? 2560 : 1600, H = BIG ? 1440 : 900;

	@ModifyVariable(method = "createGlfwWindow", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private static int seedhorizon$wide(int w) { return W; }

	@ModifyVariable(method = "createGlfwWindow", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private static int seedhorizon$high(int h) { return H; }

	@ModifyVariable(method = "createGlfwWindow", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private static long seedhorizon$noFullScreen(long monitor) { return 0; }

	/** Sodium has its hands on the call that makes the window, so this comes right before. */
	@Inject(method = "createGlfwWindow", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/GpuBackend;setWindowHints()V", shift = At.Shift.AFTER))
	private static void seedhorizon$secondMonitor(CallbackInfoReturnable<Long> cir) {
		GLFW.glfwWindowHint(0x2000E, X);
		GLFW.glfwWindowHint(0x2000F, Y);
		GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW, 0);
		GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED, 0);
		if (BIG) GLFW.glfwWindowHint(GLFW.GLFW_DECORATED, 0);
	}

	/** The game moves the window back to where it thinks it belongs. */
	@Redirect(method = "setMode", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwSetWindowMonitor(JJIIIII)V", remap = false))
	private void seedhorizon$stay(long window, long monitor, int x, int y, int w, int h, int rate) { GLFW.glfwSetWindowMonitor(window, 0, X, Y, W, H, -1); }
}
