package dev.seedhorizon.look;

import java.util.List;
import net.minecraft.core.Direction;

@FunctionalInterface
public interface BlockStateModelPart {
	/** Null for faces no neighbour hides. */
	List<BakedQuad> getQuads(Direction d);
}
