package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import net.minecraft.client.Minecraft;

/** With -Plodtest.mine: the settings the player really uses. */
final class Mine {
	static void use(Minecraft mc) {
		if (!Boolean.getBoolean("lodtest.mine")) return;
		var c = Config.INSTANCE;
		c.distance = Config.BORDER;
		c.pixels = Float.parseFloat(System.getProperty("lodtest.sharpness", "5.33"));
		c.refine = false;
		c.sharp = 64;
		c.radius = 10_000;
		c.curvature = Config.Curvature.OWN;
		c.auto = false;
		mc.options.renderDistance().set(12);
		mc.options.simulationDistance().set(12);
		mc.options.enableVsync().set(false);
		mc.options.framerateLimit().set(Integer.getInteger("lodtest.cap", 260));
		mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
	}
}
