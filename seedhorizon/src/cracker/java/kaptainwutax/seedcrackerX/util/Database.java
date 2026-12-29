package kaptainwutax.seedcrackerX.util;

import net.minecraft.network.chat.Component;

/** The original loads a public list of seeds from Google at every start and can add to it. This one never uses the internet. */
public class Database {
	public static void fetchSeeds() {}
	public static Long getSeed(String connection, long hashedSeed) { return null; }
	public static Component joinFakeServerForAuth() { return null; }
	public static void handleDatabaseCall(Long seed) {}
}
