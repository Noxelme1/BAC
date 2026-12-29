package dev.seedhorizon.probe.mixin;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Test runs open on the second monitor, and leave the keyboard to whoever has it. */
@Mixin(value = Window.class, priority = 2000)
public class WindowMixin {
	@Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwGetPrimaryMonitor()J", remap = false))
	private long seedhorizon$secondMonitor() {
		var all = GLFW.glfwGetMonitors();
		return all != null && all.limit() > 1 ? all.get(1) : GLFW.glfwGetPrimaryMonitor();
	}

	@Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwDefaultWindowHints()V", remap = false))
	private void seedhorizon$quiet() {
		GLFW.glfwDefaultWindowHints();
		GLFW.glfwWindowHint(0x2000E, 2660);
		GLFW.glfwWindowHint(0x2000F, 100);
		GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW, 0);
		GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED, 0);
	}
}
