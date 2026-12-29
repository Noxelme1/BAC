package kaptainwutax.seedcrackerX.finder;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import kaptainwutax.seedcrackerX.config.Config;
import kaptainwutax.seedcrackerX.render.Cuboid;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** SeedCrackerX's queue (MIT, KaptainWutax and 19MisterX98) with the events of Fabric API for Minecraft 26.4. */
public class FinderQueue {
	private static final Logger LOG = LoggerFactory.getLogger(FinderQueue.class);
	private static final FinderQueue INSTANCE = new FinderQueue();
	private static final RenderStateDataKey<Set<Cuboid>> CUBOIDS = RenderStateDataKey.create(() -> "SeedCrackerX cuboid set");

	private final ExecutorService service = Executors.newFixedThreadPool(5, Thread.ofPlatform().daemon().factory());
	public FinderControl finderControl = new FinderControl();

	public static FinderQueue get() { return INSTANCE; }

	public static void registerEvents() {
		LevelExtractionEvents.END_EXTRACTION.register(c -> get().extract(c.levelState(), c.camera()));
		LevelRenderEvents.COLLECT_SUBMITS.register(c -> get().renderCuboids(c.submitNodeCollector(), c.poseStack(), c.levelState()));
	}

	public void onChunkData(Level level, ChunkPos pos) {
		if (!Config.get().active) return;
		for (var type : getActiveFinderTypes()) service.submit(() -> {
			try {
				for (Finder f : type.finderBuilder.build(level, pos)) if (f.isValidDimension(level.dimensionType())) {
					f.findInChunk();
					finderControl.addFinder(type, f);
				}
			} catch (Exception e) {
				LOG.warn("Finder {} failed", type, e);
			}
		});
	}

	private void extract(LevelRenderState state, Camera camera) {
		var out = new HashSet<Cuboid>();
		if (Config.get().render != Config.RenderType.OFF) for (Finder f : finderControl.getActiveFinders()) if (f.shouldRender()) for (Cuboid c : f.cuboids) out.add(c.offset(camera));
		state.setData(CUBOIDS, out);
	}

	public void renderCuboids(SubmitNodeCollector collector, PoseStack pose, LevelRenderState state) {
		var all = state.getData(CUBOIDS);
		if (all != null) for (Cuboid c : all) c.render(pose, collector);
	}

	public List<Finder.Type> getActiveFinderTypes() { return Arrays.stream(Finder.Type.values()).filter(t -> t.enabled.get()).toList(); }

	public void clear() { finderControl = new FinderControl(); }
}
