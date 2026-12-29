package dev.seedhorizon.test;

import net.irisshaders.iris.Iris;

/** Only loaded in runs with -Pshaders. */
final class Shaders {
	static void use(String pack) {
		try {
			Iris.getIrisConfig().setShaderPackName(pack);
			Iris.getIrisConfig().setShadersEnabled(true);
			Iris.getIrisConfig().save();
			Iris.reload();
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	static String state() {
		return Iris.getCurrentPackName() + ", loaded " + Iris.getCurrentPack().isPresent() + ", fallback " + Iris.isFallback() + ", error " + Iris.getStoredError().map(Object::toString).orElse("none");
	}
}
