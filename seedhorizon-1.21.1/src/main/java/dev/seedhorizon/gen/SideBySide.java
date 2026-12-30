package dev.seedhorizon.gen;

import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import net.minecraft.Util;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;
import net.minecraft.world.level.levelgen.carver.WorldCarver;
import net.neoforged.fml.ModList;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.slf4j.LoggerFactory;

/**
 * The game gives chunks their surface and digs their caves one chunk after the other, on a single thread. Both only touch the
 * chunk itself, so several can go at once, with the very same result. If another mod has a hand in it, the game keeps its own way.
 * The idea and the list of harmless parts are from Known Ground by Naka (MIT, LICENSE_knownground).
 */
public final class SideBySide {
	private SideBySide() {}

	/** For tests: the game's own way. */
	public static volatile boolean off;

	/** Parts of other mods known to be fine, as long as they remember nothing. */
	private static final Set<String> PARTS = Set.of("terrablender.worldgen.surface.NamespacedSurfaceRuleSource", "biomesoplenty.worldgen.carver.OriginCaveWorldCarver",
		"net.hibiscus.naturespirit.world.carver.ReplaceableCaveCarver", "net.hibiscus.naturespirit.world.carver.ReplaceableRavineCarver", "com.github.alexthe666.citadel.server.generation.CitadelSurfaceRuleWrapper",
		"com.teamabnormals.blueprint.core.registry.BlueprintSurfaceRules$TransientMergedRuleSource");
	/** Lithostitched, which comes with Terralith. It fills a table with the first chunk and only reads afterwards. */
	private static final Pattern LITHO = Pattern.compile("dev\\.worldgen\\.lithostitched\\.((impl\\.)?worldgen\\.surface\\.(rule\\.(Bandlands|Reference|TransientMerged)Rule|condition\\.(AllOf|AnyOf|Biome|SampleDensity|Slope)Condition)|mixin\\.common\\.(SurfaceRulesContextMixin|bandlands\\.(NoiseBasedChunkGenerator|SurfaceSystem)Mixin))");
	private static final List<String> MIXINS = List.of("dev.seedhorizon.", "org.embeddedt.modernfix.common.mixin.perf.", "io.github.steveplays28.noisium.mixin.");
	private static final Pattern MERGED = Pattern.compile("MixinMerged\\(.*?mixin=\"([^\"]+)\"");

	private static final class Ways {
		final boolean surface, caves;
		/** The first chunk goes the usual way, alone. What the game or a mod prepares only once is there for the others then. */
		volatile boolean surfaceBegun, cavesBegun;

		Ways(boolean surface, boolean caves) {
			this.surface = surface;
			this.caves = caves;
		}
	}

	private static final Map<ChunkGenerator, Ways> WAYS = Collections.synchronizedMap(new WeakHashMap<>());
	private static final ThreadLocal<Boolean> INSIDE = new ThreadLocal<>();

	/** Does a step on a thread of its own. Null: the game is to do it. */
	public static CompletableFuture<ChunkAccess> start(boolean caves, WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> around, ChunkAccess chunk) {
		if (off || INSIDE.get() != null) return null;
		var ways = WAYS.get(context.generator());
		if (ways == null) WAYS.put(context.generator(), ways = decide(context));
		if (!(caves ? ways.caves : ways.surface)) return null;
		if (!(caves ? ways.cavesBegun : ways.surfaceBegun)) {
			if (caves) ways.cavesBegun = true;
			else ways.surfaceBegun = true;
			return null;
		}
		return CompletableFuture.supplyAsync(() -> {
			INSIDE.set(true);
			try {
				return step.task().doWork(context, step, around, chunk);
			} finally {
				INSIDE.remove();
			}
		}, Util.backgroundExecutor()).thenCompose(f -> f);
	}

	private static Ways decide(WorldGenContext context) {
		String world = context.level().dimension().location().toString();
		var surface = new TreeSet<String>();
		var caves = new TreeSet<String>();
		var gen = context.generator();
		if (ModList.get().isLoaded("c2me")) surface.add("C2ME");
		else if (gen.getClass() != NoiseBasedChunkGenerator.class) surface.add(gen.getClass().getName());
		else try {
			rules(((NoiseBasedChunkGenerator) gen).generatorSettings().value().surfaceRule(), surface, new IdentityHashMap<>());
			mixins(SurfaceSystem.class, surface);
			mixins(SurfaceRules.class, surface);
			for (var c : SurfaceRules.class.getDeclaredClasses()) mixins(c, surface);
			mixins(ChunkStatusTasks.class, surface, "generatesurface", "method_57608");
			mixins(ChunkStatusTasks.class, caves, "generatecarvers", "method_57609");
			mixins(NoiseBasedChunkGenerator.class, surface, "surface", "method_12110", "method_41538");
			mixins(NoiseBasedChunkGenerator.class, caves, "carver", "method_12108");
			mixins(ProtoChunk.class, surface, "blockstate", "method_8320", "method_12010", "method_66480", "postprocessing", "method_12039");
			mixins(ProtoChunk.class, caves, "carvingmask", "method_12025", "method_28510", "method_12307");
			for (var c : new Class<?>[]{WorldCarver.class, ConfiguredWorldCarver.class, CarvingContext.class, CarvingMask.class}) mixins(c, caves);
			for (var biome : gen.getBiomeSource().possibleBiomes()) for (var carver : biome.value().getGenerationSettings().getCarvers(net.minecraft.world.level.levelgen.GenerationStep.Carving.AIR))
				for (Class<?> c = carver.value().worldCarver().getClass(); c != Object.class; c = c.getSuperclass()) {
					if (ours(c) || known(c)) mixins(c, caves);
					else caves.add(c.getName());
				}
		} catch (LinkageError | StackOverflowError | RuntimeException e) {
			LoggerFactory.getLogger("BigAhhhChunks").warn("{}: chunks are made as usual, as it is not clear what has a part in it", world, e);
			return new Ways(false, false);
		}
		caves.addAll(surface);
		LoggerFactory.getLogger("BigAhhhChunks").info("{}: surfaces {}, caves {}", world, tell(surface), tell(caves));
		return new Ways(surface.isEmpty(), caves.isEmpty());
	}

	private static String tell(Set<String> others) { return others.isEmpty() ? "side by side" : "one after the other because of " + String.join(", ", others.stream().limit(3).toList()); }

	private static boolean ours(Class<?> c) {
		var l = c.getClassLoader();
		return c.getName().startsWith("net.minecraft.") && l == SurfaceRules.class.getClassLoader();
	}

	/** A part on the list which writes to no field after it was made. */
	private static boolean known(Class<?> c) {
		return known(c.getClassLoader(), c.getName());
	}

	private static boolean known(ClassLoader from, String name) {
		if (!PARTS.contains(name) && !LITHO.matcher(name).matches()) return false;
		var node = read(from, name, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
		if (node == null) return false;
		for (var m : node.methods) if (!m.name.startsWith("<")) for (var i : m.instructions) if (i instanceof FieldInsnNode && (i.getOpcode() == Opcodes.PUTFIELD || i.getOpcode() == Opcodes.PUTSTATIC)) return false;
		return true;
	}

	private static void rules(Object rule, Set<String> found, Map<Object, Boolean> seen) {
		if (rule == null || seen.put(rule, true) != null) return;
		if (rule instanceof Collection<?> all) all.forEach(o -> rules(o, found, seen));
		else if (rule instanceof Map<?, ?> all) all.values().forEach(o -> rules(o, found, seen));
		else if (rule instanceof HolderSet<?> all) all.forEach(o -> rules(o.value(), found, seen));
		else if (rule instanceof Holder<?> one) rules(one.value(), found, seen);
		else if (rule instanceof SurfaceRules.RuleSource || rule instanceof SurfaceRules.ConditionSource) {
			var c = rule.getClass();
			if (c.getNestHost() != SurfaceRules.class && !known(c)) found.add(c.getName());
			else if (rule instanceof Record) for (var part : c.getRecordComponents()) try {
				var f = c.getDeclaredField(part.getName());
				f.setAccessible(true);
				rules(f.get(rule), found, seen);
			} catch (ReflectiveOperationException e) {
				found.add(c.getName());
			}
		}
	}

	/** Mixins of other mods in a class. With words only those into methods named so. */
	private static void mixins(Class<?> type, Set<String> found, String... words) {
		var seen = new TreeSet<String>();
		for (var m : type.getDeclaredMethods()) for (Annotation a : m.getDeclaredAnnotations()) {
			var name = MERGED.matcher(a.toString());
			if (name.find() && MIXINS.stream().noneMatch(name.group(1)::startsWith)) seen.add(name.group(1));
		}
		for (var s : seen) if (touches(s, words) && !known(SideBySide.class.getClassLoader(), s)) found.add(s);
	}

	private static boolean touches(String mixin, String... words) {
		if (words.length == 0) return true;
		var node = read(SideBySide.class.getClassLoader(), mixin, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
		if (node == null) return true;
		for (var m : node.methods) {
			var marks = new ArrayList<AnnotationNode>();
			if (m.visibleAnnotations != null) marks.addAll(m.visibleAnnotations);
			if (m.invisibleAnnotations != null) marks.addAll(m.invisibleAnnotations);
			for (var a : marks) {
				Object names = value(a, "method");
				if (a.desc.endsWith("/Overwrite;")) names = m.name;
				else if (names == null && value(a, "target") != null) return true;
				for (Object o : names instanceof List<?> l ? l : names == null ? List.of() : List.of(names)) {
					String n = o.toString().toLowerCase(java.util.Locale.ROOT);
					// Patterns, and the numbered pieces of methods, which could belong to any.
					if (n.contains("*") || n.startsWith("/") || n.startsWith("@") || n.startsWith("lambda$")) return true;
					for (var w : words) if (n.contains(w)) return true;
				}
			}
		}
		return false;
	}

	private static Object value(AnnotationNode a, String name) {
		for (int i = 0; a.values != null && i + 1 < a.values.size(); i += 2) if (name.equals(a.values.get(i))) return a.values.get(i + 1);
		return null;
	}

	private static ClassNode read(ClassLoader from, String name, int flags) {
		try (InputStream in = from.getResourceAsStream(name.replace('.', '/') + ".class")) {
			if (in == null) return null;
			var node = new ClassNode();
			new ClassReader(in).accept(node, flags);
			return node;
		} catch (java.io.IOException | RuntimeException e) {
			return null;
		}
	}
}
