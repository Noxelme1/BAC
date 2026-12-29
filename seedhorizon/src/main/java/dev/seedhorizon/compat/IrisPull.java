package dev.seedhorizon.compat;

import dev.seedhorizon.LodRenderer;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderKey;

/**
 * A second set of a pack's terrain programs that read whole faces from a buffer, see pull.glsl. The usual ones stay as they are for
 * everything else. Without these a big part of the time went into looking after a buffer for every single tile, and the land took
 * so much memory that it did not fit onto most cards.
 */
public final class IrisPull {
	/** The names of these programs start with that. */
	public static final String PREFIX = "seedhorizon_";
	private static final ShaderKey[] KEYS = {ShaderKey.TERRAIN_SOLID, ShaderKey.TERRAIN_CUTOUT, ShaderKey.TERRAIN_TRANSLUCENT};
	/** What TransformPatcher made of each program since the last set was complete. */
	private static final Map<String, Boolean> LEARNT = new ConcurrentHashMap<>();
	private static final Map<Object, Map<ShaderKey, ExtendedShader>> SETS = new WeakHashMap<>();
	/** Sets that come from what a pack has for far land, see IrisFar. */
	private static final Map<Object, Boolean> FAR = new WeakHashMap<>();

	private IrisPull() {}

	/** Has Iris make one of its programs under another name. */
	public interface Maker { ExtendedShader make(String name, ShaderKey key) throws Exception; }

	public static void learnt(String name, boolean can) { LEARNT.put(name, can); }

	/** While Iris sets up the programs of a pack. */
	public static void make(Object pipeline, Maker far, Maker maker) {
		if (IrisFar.ON && !IrisFar.usual && make(pipeline, far)) FAR.put(pipeline, true);
		else make(pipeline, maker);
	}

	private static boolean make(Object pipeline, Maker maker) {
		LEARNT.clear();
		var set = new java.util.EnumMap<ShaderKey, ExtendedShader>(ShaderKey.class);
		try {
			for (var k : KEYS) {
				var shader = maker.make(PREFIX + k.getName(), k);
				if (shader == null || !LEARNT.getOrDefault(k.getName(), false)) return false;
				set.put(k, shader);
			}
			SETS.put(pipeline, set);
			return true;
		} catch (Exception e) {
			dev.seedhorizon.SeedHorizon.LOG.warn("This pack or Iris version does not take our faster way to draw land", e);
			return false;
		}
	}

	private static final Pattern INPUT = Pattern.compile("(?m)^\\s*(?:layout\\s*\\([^)]*\\)\\s*)?in\\s+(\\w+)\\s+(\\w+)\\s*;");
	/** Where what a pack reads from every corner comes from instead, with all four parts. */
	private static final Map<String, String> FROM = Map.of("iris_Position", "vec4(seedhorizon_block, 1.0f)", "iris_Normal", "seedhorizon_normal", "iris_Color", "seedhorizon_color", "iris_UV2", "ivec4(seedhorizon_light, 0, 1)",
		"iris_UV0", "seedhorizon_picture", "iris_LineWidth", "vec4(1.0f)", "mc_Entity", "ivec4(seedhorizon_entity, 0, 1)", "mc_midTexCoord", "seedhorizon_middle", "at_tangent", "seedhorizon_tangent");

	/** The beginning of a vertex shader, up to what is needed for the place of a corner. */
	public static String vertex(String head) {
		var m = INPUT.matcher(head);
		if (!m.find()) return head;
		return head.substring(0, m.start()) + "\n" + IrisCompat.PULL + inputs(head.substring(m.start()));
	}

	/** Turns what came from the buffer of corners into plain variables. */
	public static String inputs(String text) {
		return INPUT.matcher(text).replaceAll(m -> {
			String type = m.group(1), from = FROM.getOrDefault(m.group(2), "vec4(0.0f)");
			int n = Character.isDigit(type.charAt(type.length() - 1)) ? type.charAt(type.length() - 1) - '0' : 1;
			return type + " " + m.group(2) + " = " + type + "((" + from + ")." + "xyzw".substring(0, n) + ");";
		});
	}

	private static final Pattern DISCARD = Pattern.compile("\\bdiscard\\s*;"), CLEAR = Pattern.compile("\\.[aw]\\b|alpha", Pattern.CASE_INSENSITIVE);

	/**
	 * Some packs leave out pixels of distant blocks, such as thin snow above the camera. For them that is a cover, but for us it is the
	 * ground, and one could look through the hills. Only holes in pictures stay, and solid land has none: without any the card can also
	 * sort out hidden pixels before all their light is worked out.
	 */
	public static String whole(String s, boolean solid) {
		var out = new StringBuilder();
		int from = 0;
		for (var m = DISCARD.matcher(s); m.find(); from = m.end()) {
			// What it depends on: everything since the last statement.
			int at = m.start() - 1;
			while (at > 0 && Character.isWhitespace(s.charAt(at)) || s.charAt(at) == '{') at--;
			int end = at + 1;
			while (at >= 0 && ";{}".indexOf(s.charAt(at)) < 0) at--;
			out.append(s, from, m.start()).append(solid ? ";" : CLEAR.matcher(s.substring(at + 1, end)).find() ? m.group() : ";");
		}
		return out.append(s, from, s.length()).toString();
	}

	static boolean ready(Collection<Object> pipelines) { return !Boolean.getBoolean("seedhorizon.nopull") && SETS.keySet().containsAll(pipelines); }

	static boolean far(Collection<Object> pipelines) { return FAR.keySet().containsAll(pipelines); }

	/** The program for one of our pipelines, or null. */
	public static ExtendedShader find(Object pipeline, Object source) {
		int which = LodRenderer.pulled(source);
		var set = which < 0 ? null : SETS.get(pipeline);
		return set == null ? null : set.get(KEYS[which]);
	}
}
