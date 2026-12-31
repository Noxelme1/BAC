package dev.seedhorizon;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.util.Map;
import java.util.function.ToLongFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.ChunkGenerator;

/** While this mod runs scripts of another one: catches what goes wrong, as the player would be told, and stands in for the server. */
public final class Quiet {
	private static final ThreadLocal<Quiet> HERE = new ThreadLocal<>();
	final ChunkGenerator gen;
	/** Seeds for what grows later, by place. */
	final ToLongFunction<BlockPos> random;
	/** What waits until everything else stands. */
	final Map<BlockPos, Runnable> later = new Object2ObjectOpenHashMap<>();
	/** The first of them. */
	Throwable error;

	Quiet(ChunkGenerator gen, ToLongFunction<BlockPos> random) {
		this.gen = gen;
		this.random = random;
	}

	void run(Runnable what) {
		HERE.set(this);
		try {
			what.run();
		} finally {
			HERE.remove();
		}
	}

	static Quiet here() { return HERE.get(); }

	/** Whether it is this mod that runs the scripts of this thread. */
	public static boolean ours() { return HERE.get() != null; }

	/** Whether this mod ran the script. Being told to stop matters more than anything else. */
	public static boolean took(Throwable e) {
		var q = HERE.get();
		if (q == null) return false;
		if (q.error == null || e instanceof java.util.concurrent.CancellationException) q.error = e;
		return true;
	}
}
