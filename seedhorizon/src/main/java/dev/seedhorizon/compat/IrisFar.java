package dev.seedhorizon.compat;

import dev.seedhorizon.SeedHorizon;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import net.irisshaders.iris.shaderpack.properties.ProgramDirectives;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Many packs bring programs of their own for the far land of Distant Horizons, simpler than those for real blocks. Here ours is drawn with
 * them. They expect land without pictures and in a depth buffer of its own; both is adapted, so that everything else of the pack stays as it is.
 */
public final class IrisFar {
	/** Only in the second edition of the mod, which has that file. */
	public static final boolean ON = Boolean.getBoolean("seedhorizon.farshaders") || IrisFar.class.getResource("/assets/seedhorizon/far_shaders") != null;

	/** Set while a pack is loaded again without its programs for far land. */
	public static boolean usual;

	/** Which program Iris reads on this thread right now. */
	public static final ThreadLocal<String> READING = new ThreadLocal<>();

	private IrisFar() {}

	public static boolean reading() {
		String name = READING.get();
		return ON && name != null && name.startsWith("dh_");
	}

	/** The pack's program for far land, made to fit ours. */
	public static ProgramSource adapt(ProgramSource s, boolean holes) throws ReflectiveOperationException {
		String v = s.getVertexSource().orElseThrow(), f = s.getFragmentSource().orElseThrow();
		var make = ProgramSource.class.getDeclaredConstructor(String.class, String.class, String.class, String.class, String.class, String.class, ProgramDirectives.class, ProgramSet.class);
		make.setAccessible(true);
		return make.newInstance(s.getName(), vertex(v), null, null, null, fragment(f, v, holes), s.getDirectives(), s.getParent());
	}

	private static final Pattern SNAP = Pattern.compile("(?m)^[ \\t]*([\\w.]+)\\s*=\\s*floor\\s*\\(\\s*\\1\\s*\\+\\s*(\\w+)\\s*\\+\\s*0?\\.5f?\\s*\\)\\s*-\\s*\\2\\s*;");
	private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)\\s*\\{");
	private static final Pattern COLOR = Pattern.compile("\\b(\\w+)\\s*(?:\\.\\s*(?:rgba?|xyzw?)\\s*)?=\\s*gl_Color\\b");
	private static final Pattern DECLARED = Pattern.compile("(?m)^[ \\t]*uniform\\s+((?:lowp|mediump|highp)\\s+)?(\\w+)\\s+([^;{]+);");

	static String vertex(String s) {
		boolean colored = COLOR.matcher(s).find();
		// Land of Distant Horizons is made of whole blocks, and some move it onto them. Ours has flowers and stairs, and bends.
		s = without(SNAP.matcher(s).replaceAll(""), "dhProjection").replaceAll("\\bdhProjection\\b", "gl_ProjectionMatrix");
		s = common(s);
		s = s.replaceAll("\\bdhMaterialId\\b", "int(mc_Entity.x)");
		String in = modern(s) ? "in" : "attribute", out = modern(s) ? "out" : "varying";
		String head = (s.matches("(?s).*\\bvec4\\s+mc_Entity\\s*;.*") ? "" : in + " vec4 mc_Entity;\n") + out + " vec2 seedhorizon_uv0;\n";
		if (!colored) SeedHorizon.LOG.info("This pack hides what it does with the colours of far land");
		return start(top(s, head), "seedhorizon_uv0 = gl_MultiTexCoord0.xy;");
	}

	static String fragment(String s, String vertex, boolean holes) {
		// What is before the first and the second depth buffer counts as covered by real blocks. Ours are in there, too, so it must seem empty.
		s = common(empty(s)).replaceAll("\\bdiscard\\s*;\\s*return\\s*;", "discard;");
		String picture = null;
		for (String name : new String[]{"gtexture", "tex", "texture"}) if (picture == null && has(s, name)) picture = name;
		String head = (modern(s) ? "in" : "varying") + " vec2 seedhorizon_uv0;\nvec4 seedhorizon_texel = vec4(1.0);\n";
		if (picture == null) head += "uniform sampler2D " + (picture = "gtexture") + ";\n";
		boolean asks = s.contains("dh_sampleTexture");
		if (asks) head += "bool dh_hasTexture() { return true; }\nvec4 dh_sampleTexture() { return vec4(seedhorizon_texel.rgb * 0.5, 1.0); }\n";
		String begin = "seedhorizon_texel = texture2D(" + picture + ", seedhorizon_uv0);" + (holes ? "\nif (seedhorizon_texel.a < 0.5) discard;" : "");
		if (!asks && !Pattern.compile("\\btexture(?:2D)?\\s*\\(\\s*" + picture + "\\s*,").matcher(s).find()) {
			// The colour from the corners is all these know, so it gets the picture before they see it.
			var m = COLOR.matcher(vertex);
			String name = m.find() ? m.group(1) : null;
			var d = name == null ? null : Pattern.compile("(?m)^[ \\t]*(?:(?:flat|smooth|centroid|noperspective)\\s+)*(?:in|varying)\\s+(?:(?:lowp|mediump|highp)\\s+)?vec([34])\\s+" + name + "\\s*;").matcher(s);
			if (d != null && d.find()) {
				String type = "vec" + d.group(1), rest = s.substring(d.end()).replaceAll("\\b" + name + "\\b", "seedhorizon_tint");
				s = s.substring(0, d.end()) + "\n" + type + " seedhorizon_tint;" + rest;
				begin += "\nseedhorizon_tint = " + name + ";\nseedhorizon_tint.rgb *= seedhorizon_texel.rgb;";
			}
		}
		return start(top(s, head), begin);
	}

	/** What both halves of a program ask for although it is Distant Horizons that has it. */
	private static String common(String s) {
		// Near land is ours as well, so nothing may fade out before the end of the real chunks. How far one sees has to be the same as in
		// the rest of the pack, though, which stores distances as parts of it.
		s = s.replaceAll("\\bfar\\b", "seedhorizon_far").replaceAll("\\bdhRenderDistance\\b", "seedhorizon_reach");
		s = without(without(s, "seedhorizon_far"), "seedhorizon_reach").replaceAll("\\bseedhorizon_reach\\b", "int(far)");
		s = top(s, "const float seedhorizon_far = 1.0;\nuniform float far;\n");
		for (String end : new String[]{"dhNearPlane", "dhFarPlane"}) if (has(s, end))
			s = top(without(s, end), "const float " + end + (end.equals("dhNearPlane") ? " = 0.05;" : " = " + (1 << 24) + ".0;") + "\n");
		s = same(same(same(s, "dhDepthTex0", "depthtex0"), "dhDepthTex1", "depthtex1"), "dhDepthTex", "depthtex0");
		// There is one view for all land. Some packs give theirs the usual name themselves.
		for (String end : new String[]{"PreviousProjection", "ProjectionInverse", "Projection"})
			if (!Pattern.compile("\\bmat4\\s+gbuffer" + end + "\\s*=").matcher(s).find()) s = same(s, "dh" + end, "gbuffer" + end);
		return s;
	}

	private static boolean modern(String s) {
		var m = Pattern.compile("(?m)^\\s*#version\\s+(\\d+)").matcher(s);
		return m.find() && Integer.parseInt(m.group(1)) >= 130;
	}

	private static boolean has(String s, String uniform) {
		for (var m = DECLARED.matcher(s); m.find();) for (String n : m.group(3).split(",")) if (n.trim().equals(uniform)) return true;
		return false;
	}

	/** Without the line that says where a value comes from, or without its name in there. */
	private static String without(String s, String uniform) {
		return DECLARED.matcher(s).replaceAll(m -> {
			var left = new StringBuilder();
			boolean found = false;
			for (String n : m.group(3).split(",")) {
				if (n.trim().equals(uniform)) found = true;
				else left.append(left.isEmpty() ? "" : ", ").append(n.trim());
			}
			return Matcher.quoteReplacement(!found ? m.group() : left.isEmpty() ? "" : "uniform " + (m.group(1) == null ? "" : m.group(1)) + m.group(2) + " " + left + ";");
		});
	}

	private static String same(String s, String from, String to) {
		if (has(s, from) && has(s, to)) s = without(s, from);
		return s.replaceAll("\\b" + from + "\\b", to);
	}

	/** Below the lines that have to come first. */
	private static String top(String s, String what) {
		int at = 0;
		for (var m = Pattern.compile("(?m)^\\s*#(?:version|extension)\\b.*$").matcher(s); m.find();) at = m.end();
		return s.substring(0, at) + "\n" + what + s.substring(at);
	}

	private static final Pattern DEPTH = Pattern.compile("\\b(?:texture2D(?:Lod)?|texture(?:Lod)?|texelFetch)\\s*\\(\\s*depthtex[01]\\b");

	private static String empty(String s) {
		var out = new StringBuilder();
		int from = 0;
		for (var m = DEPTH.matcher(s); m.find(from); ) {
			int open = 1, at = m.end();
			for (; at < s.length() && open > 0; at++) open += s.charAt(at) == '(' ? 1 : s.charAt(at) == ')' ? -1 : 0;
			out.append(s, from, m.start()).append("vec4(1.0)");
			from = at;
		}
		return out.append(s, from, s.length()).toString();
	}

	private static String start(String s, String what) {
		var m = MAIN.matcher(s);
		int at = -1;
		while (m.find()) at = m.end();
		if (at < 0) throw new IllegalArgumentException("no main");
		return s.substring(0, at) + "\n" + what + "\n" + s.substring(at);
	}

	/** Distant Horizons knows only a few kinds of blocks. The numbers are part of what packs are written for. */
	public static ToIntFunction<BlockState> kinds() { return new Kinds(IrisCompat.materialIds()); }

	private static final Pattern CLEAR = Pattern.compile("(?:frosted_)?ice|.*stained_glass.*|tinted_glass|slime_block|honey_block|nether_portal");

	/** What is clear keeps the numbers of the pack. Its program is the usual one: with that for far water, one sees where the real chunks end. */
	private record Kinds(ToIntFunction<BlockState> usual) implements ToIntFunction<BlockState> {
		@Override public int applyAsInt(BlockState s) {
			int kind = kind(s);
			return kind == 12 || CLEAR.matcher(BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath()).matches() ? usual.applyAsInt(s) : kind;
		}
	}

	private static final Map<BlockState, Integer> KNOWN = new ConcurrentHashMap<>();
	private static final Pattern PLANT = Pattern.compile("(?:short|tall|sea)_?grass|.*(?:fern|bush|vines?|sapling|roots|sprouts|moss.*|lily_pad|sugar_cane|kelp|kelp_plant|bamboo|cactus|wheat|carrots|potatoes|beetroots|stem|litter|petals)");
	private static final Pattern METAL = Pattern.compile(".*(?:copper|iron_(?:block|bars|door|trapdoor)|gold_block|netherite_block|anvil|chain|hopper|cauldron).*");
	private static final Pattern NETHER = Pattern.compile(".*(?:netherrack|nylium|blackstone|basalt|nether_brick).*");
	private static final Pattern SOIL = Pattern.compile("gravel|clay|mud|dirt_path|farmland");

	private static int kind(BlockState s) { return KNOWN.computeIfAbsent(s, IrisFar::look); }

	private static int look(BlockState s) {
		if (s.is(BlockTags.LEAVES)) return 1;
		if (s.is(Blocks.LAVA)) return 6;
		if (s.liquid()) return 12;
		if (s.getLightEmission() > 0) return 15;
		String name = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
		// Whatever grows is as green as the ground.
		if (name.equals("grass_block") || s.is(BlockTags.FLOWERS) || PLANT.matcher(name).matches()) return 13;
		if (name.contains("deepslate")) return 7;
		if (name.contains("snow")) return 8;
		if (s.is(BlockTags.SAND)) return 9;
		if (name.contains("terracotta")) return 10;
		if (METAL.matcher(name).matches()) return 4;
		if (NETHER.matcher(name).matches()) return 11;
		if (s.is(BlockTags.DIRT) || SOIL.matcher(name).matches()) return 5;
		if (s.is(BlockTags.LOGS) || s.is(BlockTags.PLANKS) || s.is(BlockTags.MINEABLE_WITH_AXE)) return 3;
		return s.is(BlockTags.MINEABLE_WITH_PICKAXE) ? 2 : 0;
	}
}
