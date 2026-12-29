package dev.seedhorizon.compat;

import dev.seedhorizon.ServerSeed;
import java.util.List;
import java.util.Set;
import kaptainwutax.seedcrackerX.api.SeedCrackerAPI;
import kaptainwutax.seedcrackerX.config.Config;

/** SeedCrackerX watches for structures and hands over what it makes of them. */
public final class SeedCracker implements SeedCrackerAPI {
	@Override public void pushWorldSeed(long seed) { ServerSeed.suggest(seed); }

	/** Its search costs time, so it only runs while a seed is wanted. */
	public static void run(boolean on) { Config.get().active = on; }

	public static Set<Long> structureSeeds() {
		var machine = kaptainwutax.seedcrackerX.SeedCracker.get().getDataStorage().getTimeMachine();
		return machine.isRunning ? Set.of() : Set.copyOf(List.copyOf(machine.structureSeeds));
	}
}
