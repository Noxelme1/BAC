package dev.seedhorizon.gubby;

import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.vertices.ImmediateState;
import org.joml.Vector3f;

/** Iris gives every face of a mob one direction only, which is right for boxes. A rabbit is round. */
final class GubbyIris {
	private static final boolean THERE = FabricLoader.getInstance().isModLoaded("iris");

	private GubbyIris() {}

	static void round(Runnable writing) {
		if (THERE) Only.round(writing); else writing.run();
	}

	static boolean shadow() { return THERE && Only.shadow(); }

	/** Where the light comes from, for the shadows. */
	static Vector3f light() { return Only.light(); }

	private static final class Only {
		static Vector3f light() { return ShadowRenderer.MODELVIEW.positiveZ(new Vector3f()); }

		static boolean shadow() { return IrisApi.getInstance().isRenderingShadowPass(); }

		static void round(Runnable writing) {
			boolean level = ImmediateState.isRenderingLevel;
			ImmediateState.isRenderingLevel = false;
			try { writing.run(); } finally { ImmediateState.isRenderingLevel = level; }
		}
	}
}
