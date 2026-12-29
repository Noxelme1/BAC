package dev.seedhorizon.compat;

import dev.seedhorizon.SeedHorizon;
import java.lang.reflect.Method;

/** Whether a shader pack is in use. By name, as nothing else of Iris is needed. */
public final class IrisCompat {
	private static Object api;
	private static Method inUse;
	static {
		try {
			var c = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
			api = c.getMethod("getInstance").invoke(null);
			inUse = c.getMethod("isShaderPackInUse");
		} catch (ReflectiveOperationException | LinkageError e) {
			SeedHorizon.LOG.warn("This version of Iris does not tell whether a shader pack is in use", e);
		}
	}

	public static boolean active() {
		try {
			return inUse != null && (boolean) inUse.invoke(api);
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}
}
