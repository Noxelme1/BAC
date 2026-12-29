package dev.seedhorizon.compat;

import dev.seedhorizon.SeedHorizon;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The terrain shaders of packs, once Iris has made them fit the game. They get a second way to come by their corners and pixels:
 * our tiles. Everything a pack does with these stays as it is, so it needs no support of its own for distant land.
 */
public final class PackShaders {
	private PackShaders() {}

	private static final String VERTEX = read("pack.vsh"), FRAGMENT = read("pack.fsh");
	/** What a corner is made of, and where that comes from in our tiles. */
	private static final Map<String, String> CORNER = Map.of("iris_Position", "vec4(seedhorizon_position, 1.0)", "iris_Color", "seedhorizon_color", "iris_UV0", "vec4(seedhorizon_corner, 0.0, 1.0)",
		"iris_UV2", "vec4(vec2(seedhorizon_light), 0.0, 1.0)", "iris_Normal", "vec4(seedhorizon_normal, 0.0)", "mc_midTexCoord", "vec4(seedhorizon_center, 0.0, 1.0)", "at_tangent", "seedhorizon_tangent",
		"mc_Entity", "vec4(float(seedhorizon_id), -1.0, -1.0, 0.0)", "at_midBlock", "vec4(seedhorizon_middle, 0.0)");
	private static final Pattern MAIN = Pattern.compile("void\\s+main\\s*\\(\\s*(?:void)?\\s*\\)\\s*\\{");

	private static String read(String name) {
		try (var in = PackShaders.class.getResourceAsStream("/assets/seedhorizon/shaders/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	public static Map<Object, String> terrain(String name, Map<Object, String> sources) {
		if (!name.toLowerCase(Locale.ROOT).startsWith("terrain_")) return sources;
		dump(name, "before", sources);
		try {
			Object vertex = null, fragment = null;
			for (var e : sources.entrySet()) {
				if (e.getValue() == null) continue;
				switch (String.valueOf(e.getKey())) {
					case "VERTEX" -> vertex = e.getKey();
					case "FRAGMENT" -> fragment = e.getKey();
					// What we hand on from corner to pixel would get lost there.
					default -> { return sources; }
				}
			}
			if (vertex == null || fragment == null) return sources;
			var out = new HashMap<>(sources);
			out.put(vertex, vertex(sources.get(vertex)));
			boolean solid = name.toLowerCase(Locale.ROOT).equals("terrain_solid"), wet = name.toLowerCase(Locale.ROOT).equals("terrain_translucent");
			String f = fragment(wet || late() ? sources.get(fragment) : whole(sources.get(fragment), solid));
			out.put(fragment, solid && !late() ? early(f) : f);
			dump(name, "after", out);
			return out;
		} catch (RuntimeException e) {
			SeedHorizon.LOG.warn("The distant land cannot be drawn with this shader pack ({})", name, e);
			return sources;
		}
	}

	private static String vertex(String s) {
		// The land is not a chunk that has just been loaded.
		s = s.replaceAll("mc_chunkFade\\s*=\\s*-\\s*1\\.0", "mc_chunkFade = 1.0");
		var fill = new StringBuilder("\nif ((seedhorizon_Flags & 1) != 0) seedhorizon_read();\n");
		for (var c : CORNER.entrySet()) {
			String n = c.getKey();
			var m = Pattern.compile("\\bin\\s+(\\w+)\\s+" + n + "\\s*;").matcher(s);
			if (!m.find()) continue;
			String type = m.group(1), own = "seedhorizon_in_" + n;
			s = s.substring(0, m.start()).replaceAll("\\b" + n + "\\b", own) + m.group() + "\n" + type + " " + own + ";\n" + s.substring(m.end()).replaceAll("\\b" + n + "\\b", own);
			fill.append(own).append(" = (seedhorizon_Flags & 1) != 0 ? ").append(type).append('(').append(c.getValue()).append(") : ").append(n).append(";\n");
		}
		return start(s, VERTEX, fill.toString());
	}

	/** For tests: everything as it was before. */
	private static boolean late() { return Boolean.getBoolean("probe.late"); }
	private static final Pattern DISCARD = Pattern.compile("\\bdiscard\\s*;"), CLEAR = Pattern.compile("\\.[aw]\\b|alpha", Pattern.CASE_INSENSITIVE);

	/**
	 * Some packs leave out pixels of distant blocks, such as thin snow above the camera. For them that is a cover, but for us it is the
	 * ground, and one could look through the hills. Only holes in pictures stay, and solid land has none: without any the card can also
	 * sort out hidden pixels before all their light is worked out.
	 */
	private static String whole(String s, boolean solid) {
		var out = new StringBuilder();
		int from = 0;
		for (var m = DISCARD.matcher(s); m.find(); from = m.end()) {
			// What it depends on: everything since the last statement.
			int at = m.start() - 1;
			while (at > 0 && Character.isWhitespace(s.charAt(at)) || s.charAt(at) == '{') at--;
			int end = at + 1;
			while (at >= 0 && ";{}".indexOf(s.charAt(at)) < 0) at--;
			out.append(s, from, m.start()).append(solid ? ";" : CLEAR.matcher(s.substring(at + 1, end)).find() ? m.group() : "{ if ((seedhorizon_Flags & 1) == 0) discard; }");
		}
		return out.append(s, from, s.length()).toString();
	}

	/** What we throw away ourselves never happens in solid land, but the card cannot know that. */
	private static String early(String s) {
		if (s.contains("gl_FragDepth")) return s;
		int at = 0;
		for (var m = Pattern.compile("(?m)^\\s*#(?:version|extension)\\b.*$").matcher(s); m.find(); ) at = m.end();
		return s.substring(0, at) + "\n#extension GL_ARB_shader_image_load_store : enable\n#if defined(GL_ARB_shader_image_load_store) || __VERSION__ >= 420\nlayout(early_fragment_tests) in;\n#endif\n" + s.substring(at);
	}

	/** Functions of the pack that filter a texture themselves. They only know sprites that lie on a face once. */
	private static final Pattern FILTER = Pattern.compile("\\bvec4\\s+(\\w+)\\s*\\(\\s*(?:in\\s+)?sampler2D\\s+\\w+\\s*,\\s*(?:in\\s+)?vec2\\s+\\w+\\s*[,)]");

	private static String fragment(String s) {
		s = s.replaceAll("\\bgl_FragCoord\\b", "seedhorizon_FragCoord()");
		var filters = new java.util.LinkedHashSet<String>();
		for (var m = FILTER.matcher(s); m.find(); ) filters.add(m.group(1));
		for (String f : filters) {
			var calls = Pattern.compile("\\b" + f + "\\s*\\(\\s*(gtexture|tex|normals|specular)\\s*,");
			var out = new StringBuilder();
			int from = 0;
			for (var m = calls.matcher(s); m.find(from); ) {
				int end = m.end(), place = 0;
				for (int open = 1; open > 0; end++) {
					char c = s.charAt(end);
					if (c == '(') open++;
					else if (c == ')') open--;
					// The place comes second. Whatever follows is about how to filter.
					if (place == 0 && (open == 0 || open == 1 && c == ',')) place = end;
				}
				String way = m.group(1).endsWith("tex") || m.group(1).equals("gtexture") ? "color" : "other", at = s.substring(m.end(), place);
				out.append(s, from, m.start()).append("((seedhorizon_Flags & 1) != 0 ? seedhorizon_").append(way).append("_texture(").append(m.group(1)).append(", ").append(at).append(") : ").append(s, m.start(), end).append(')');
				from = end;
			}
			s = out.append(s, from, s.length()).toString();
		}
		s = s.replaceAll("\\b(texture|textureLod|textureGrad)\\s*\\(\\s*(gtexture|tex)\\s*,", "seedhorizon_color_$1($2,");
		s = s.replaceAll("\\b(texture|textureLod|textureGrad)\\s*\\(\\s*(normals|specular)\\s*,", "seedhorizon_other_$1($2,");
		return start(s, FRAGMENT, "\nseedhorizon_begin();\n");
	}

	/** Puts our functions behind the lines that have to come first, and the call into the beginning of main. */
	private static String start(String s, String ours, String call) {
		int at = 0;
		for (var m = Pattern.compile("(?m)^\\s*#(?:version|extension)\\b.*$").matcher(s); m.find(); ) at = m.end();
		var m = MAIN.matcher(s);
		int main = -1, body = 0;
		while (m.find()) {
			main = m.start();
			body = m.end();
		}
		if (main < 0) throw new IllegalStateException("no main");
		return s.substring(0, at) + "\n" + ours + s.substring(at, body) + call + s.substring(body);
	}

	private static void dump(String name, String when, Map<Object, String> sources) {
		String to = System.getProperty("probe.shaders");
		if (to != null) sources.forEach((k, v) -> {
			if (v != null) try {
				Files.writeString(Files.createDirectories(Path.of(to)).resolve(name + "." + k + "." + when + ".glsl"), v);
			} catch (IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		});
	}
}
