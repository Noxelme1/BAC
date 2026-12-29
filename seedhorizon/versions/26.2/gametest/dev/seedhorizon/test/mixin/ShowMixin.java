package dev.seedhorizon.test.mixin;

import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The window stays hidden until it certainly is on the second monitor. */
@Mixin(Minecraft.class)
public class ShowMixin {
	@Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwShowWindow(J)V", remap = false))
	private void seedhorizon$check(long window) {
		int[] x = new int[1], y = new int[1];
		GLFW.glfwGetWindowPos(window, x, y);
		System.out.println("LODTEST window was at " + x[0] + " " + y[0]);
		if (x[0] < 2560) GLFW.glfwSetWindowPos(window, 2760, 200);
		GLFW.glfwGetWindowPos(window, x, y);
		if (x[0] < 2560) {
			System.out.println("LODTEST window will not go to the second monitor, stopped");
			Runtime.getRuntime().halt(1);
		}
		GLFW.glfwShowWindow(window);
		GLFW.glfwGetWindowPos(window, x, y);
		System.out.println("LODTEST window shown at " + x[0] + " " + y[0]);
	}
}
