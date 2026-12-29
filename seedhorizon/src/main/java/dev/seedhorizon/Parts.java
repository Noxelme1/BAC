package dev.seedhorizon;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Leaves out what another mod does already. */
public final class Parts implements IMixinConfigPlugin {
	/** Real chunks: Sodium draws them in its own way. */
	private static final Set<String> CHUNKS = Set.of("SectionCompilerMixin", "MeshDataMixin", "CompiledSectionMeshMixin", "UberGpuBufferMixin", "RenderSectionMixin", "ChunkDrawsMixin");

	@Override public boolean shouldApplyMixin(String target, String mixin) {
		String name = mixin.substring(mixin.lastIndexOf('.') + 1);
		if (CHUNKS.contains(name)) return !there("sodium");
		// In some versions this one hooks into the game itself.
		if (name.equals("IrisOverrideMixin")) return there("iris");
		return !name.equals("ThreadingDetectorMixin") || !there("ferritecore");
	}

	private static boolean there(String mod) { return FabricLoader.getInstance().isModLoaded(mod); }

	@Override public void onLoad(String at) {}
	@Override public String getRefMapperConfig() { return null; }
	@Override public void acceptTargets(Set<String> mine, Set<String> others) {}
	@Override public List<String> getMixins() { return null; }
	@Override public void preApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
	@Override public void postApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
}
