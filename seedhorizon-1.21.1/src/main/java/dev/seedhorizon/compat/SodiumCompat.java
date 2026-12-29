package dev.seedhorizon.compat;

import dev.seedhorizon.SeedHorizon;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Asks Sodium which chunks it has built. By name, so that nothing of it is needed to build this. */
public final class SodiumCompat {
	private static MethodHandle instance, ready;
	static {
		try {
			var c = Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
			var l = MethodHandles.publicLookup();
			instance = l.unreflect(c.getMethod("instanceNullable")).asType(MethodType.methodType(Object.class));
			ready = l.unreflect(c.getMethod("isSectionReady", int.class, int.class, int.class)).asType(MethodType.methodType(boolean.class, Object.class, int.class, int.class, int.class));
		} catch (ReflectiveOperationException | LinkageError e) {
			SeedHorizon.LOG.warn("This version of Sodium does not tell which chunks are built", e);
		}
	}

	public static boolean ready(int x, int y, int z) {
		if (ready == null) return true;
		try {
			Object r = (Object) instance.invokeExact();
			return r != null && (boolean) ready.invokeExact(r, x, y, z);
		} catch (Throwable e) {
			ready = null;
			SeedHorizon.LOG.warn("Cannot ask Sodium which chunks are built", e);
			return true;
		}
	}
}
