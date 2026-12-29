package dev.seedhorizon;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;

/** The world behind a portal as shader packs ask for it: its kind, time and weather, and light and biomes around the far portal. Has no blocks. */
final class PortalLevel extends ClientLevel {
	final Portals.Link link;

	PortalLevel(Minecraft mc, Portals.Link l) {
		super(mc.getConnection(), new ClientLevelData(mc.level.getDifficulty(), false, false), l.to,
			mc.getConnection().registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(l.type.unwrapKey().orElseThrow()), 2, 2, mc.levelExtractor, l.sea);
		link = l;
	}

	@Override public int getBrightness(LightLayer type, BlockPos p) { return link == null ? 0 : link.scene.getBrightness(type, p); }

	@Override public Holder<Biome> getUncachedBiome(int x, int y, int z) {
		var b = link == null ? null : link.scene.biome(x >> 2, y >> 2, z >> 2);
		return b == null ? super.getUncachedBiome(x, y, z) : b;
	}
}
