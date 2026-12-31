package dev.seedhorizon;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Takes over the land that Distant Horizons or Voxy has kept of this world. Both keep every single block of it, so it is treated
 * like chunks the player has seen with this mod. Their files are only read, and neither mod has to be installed.
 */
public final class Import {
	private Import() {}

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final String HORIZONS = "DistantHorizons.sqlite";

	private enum Kind {
		HORIZONS("Distant Horizons"), VOXY("Voxy");
		final String title;
		Kind(String title) { this.title = title; }
	}

	private record Found(Kind kind, Path path) {}

	/** Some chunks side by side. x and z count from its corner. */
	private interface Area {
		int size();
		boolean has(int x, int z);
		BlockState at(int x, int y, int z);
		int light(int x, int y, int z);
		Holder<Biome> biome(int x, int z);
		/** The highest block that is not air, or something below the world. */
		int top(int x, int z);
	}

	private interface Areas {
		/** Null if there is none. */
		Area at(int x, int z);
	}

	private static volatile Thread running;

	public static boolean running() { return running != null; }

	private static void say(String what, Object... with) {
		var mc = Minecraft.getInstance();
		mc.execute(() -> { if (mc.player != null) mc.player.sendSystemMessage(Component.translatable("seedhorizon.import." + what, with)); });
	}

	/** Render thread. from: a file or folder, or null to look where both mods keep theirs. */
	public static int start(String from) {
		var mc = Minecraft.getInstance();
		var to = SeedHorizon.explored();
		var level = mc.level;
		if (to == null || level == null || SeedHorizon.lods() == null) say("nowhere");
		else if (running != null) say("busy");
		else if (!SeedHorizon.saves()) say("off");
		else {
			var server = mc.getSingleplayerServer();
			var remote = mc.getCurrentServer();
			Path world = server == null ? null : server.getWorldPath(LevelResource.ROOT).normalize();
			var distant = SeedHorizon.lods().distant();
			Looks.ensure();
			String hash = hash(level);
			var t = new Thread(() -> {
				try {
					var found = from == null ? look(world, mc.gameDirectory.toPath(), remote == null ? null : remote.name, remote == null ? null : remote.ip, level, hash) : look(Path.of(from.replace("\"", "").trim()), level, hash, true);
					if (found.isEmpty()) say(from == null ? "nothing" : "nothing_there");
					for (var f : found) take(f, level, to, distant);
				} catch (java.nio.file.InvalidPathException e) {
					say("nothing_there");
				} catch (Throwable e) {
					SeedHorizon.LOG.error("Could not take over distant land", e);
					say("failed");
				} finally {
					running = null;
				}
			}, "SeedHorizon import");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			running = t;
			t.start();
		}
		return 1;
	}

	// ---- finding the files

	private static List<Found> look(Path world, Path game, String name, String address, ClientLevel level, String hash) throws IOException {
		if (world != null) return look(world, level, hash, false);
		var out = new ArrayList<Found>();
		var horizons = game.resolve("Distant_Horizons_server_data");
		// The player can choose whether the folder is called after the name, the address or both.
		if (Files.isDirectory(horizons)) try (var all = Files.newDirectoryStream(horizons, Files::isDirectory)) {
			for (var f : all) {
				String n = plain(URLDecoder.decode(f.getFileName().toString().replace("+", "%2B"), StandardCharsets.UTF_8));
				if (address != null && n.contains(plain(address.replaceAll(":\\d+$", ""))) || name != null && !plain(name).isEmpty() && n.startsWith(plain(name))) out.addAll(look(f, level, hash, false));
			}
		} catch (IllegalArgumentException e) {
			SeedHorizon.LOG.warn("Cannot tell which server a folder belongs to", e);
		}
		if (address != null && !address.contains("..")) {
			var voxy = game.resolve(".voxy").resolve("saves").resolve(address.replace(":", "_"));
			if (Files.isDirectory(voxy)) out.addAll(look(voxy, level, hash, false));
		}
		return out;
	}

	private static String plain(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", ""); }

	/** Up to 26.3 servers told a client this much about the seed. Now it has to be known. */
	private static Long zoomSeed(ClientLevel level) {
		var own = Replays.own();
		Long seed = own != null ? (Long) own.overworld().getSeed() : ServerSeed.seed();
		return seed == null ? null : net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(seed);
	}

	/** What Voxy calls the folder of a dimension, up to 26.3. */
	private static String hash(ClientLevel level) {
		Long seed = zoomSeed(level);
		if (seed == null) return "";
		try {
			var all = java.security.MessageDigest.getInstance("SHA-256").digest((seed + level.dimension().toString()).getBytes(StandardCharsets.UTF_8));
			return java.util.HexFormat.of().formatHex(all, 0, 16);
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Everything below that belongs to this dimension. named: the player wants what is there, so the only thing there is will do. */
	private static List<Found> look(Path below, ClientLevel level, String hash, boolean named) throws IOException {
		if (!Files.exists(below)) return List.of();
		var all = new ArrayList<Found>();
		Files.walkFileTree(below, java.util.Set.of(), 9, new java.nio.file.SimpleFileVisitor<>() {
			@Override public java.nio.file.FileVisitResult preVisitDirectory(Path d, java.nio.file.attribute.BasicFileAttributes a) {
				String n = String.valueOf(d.getFileName());
				if (n.equals("region") || n.equals("entities") || n.equals("poi") || n.equals("playerdata")) return java.nio.file.FileVisitResult.SKIP_SUBTREE;
				if (!Files.exists(d.resolve("CURRENT"))) return java.nio.file.FileVisitResult.CONTINUE;
				all.add(new Found(Kind.VOXY, d));
				return java.nio.file.FileVisitResult.SKIP_SUBTREE;
			}
			@Override public java.nio.file.FileVisitResult visitFile(Path f, java.nio.file.attribute.BasicFileAttributes a) {
				if (f.getFileName().toString().equalsIgnoreCase(HORIZONS)) all.add(new Found(Kind.HORIZONS, f));
				return java.nio.file.FileVisitResult.CONTINUE;
			}
			@Override public java.nio.file.FileVisitResult visitFileFailed(Path f, IOException e) { return java.nio.file.FileVisitResult.CONTINUE; }
		});
		var here = all.stream().filter(f -> belongs(f.path, level.dimension().identifier(), hash)).toList();
		return !here.isEmpty() || !named || all.size() != 1 || dimension(all.getFirst().path) ? here : all;
	}

	private static final java.util.regex.Pattern OLD = java.util.regex.Pattern.compile("DIM-?1");

	/** Whether the path says at all which dimension it is for. */
	private static boolean dimension(Path p) {
		for (var part : p) if (part.toString().matches("(?i).*(overworld|the_nether|the_end|DIM-?1).*")) return true;
		return false;
	}

	private static boolean belongs(Path p, Identifier dimension, String hash) {
		String name = dimension.getPath().replace('/', '.');
		boolean old = false;
		for (var part : p) {
			String s = part.toString();
			if (s.equals(hash) || s.equals(name) || s.equals(dimension.getPath()) || s.equals(dimension.getNamespace() + "@@" + dimension.getPath()) || s.equals(dimension.getNamespace() + "_" + name)) return true;
			old |= OLD.matcher(s).matches();
			if (s.equals("DIM-1") && dimension.equals(net.minecraft.world.level.Level.NETHER.identifier()) || s.equals("DIM1") && dimension.equals(net.minecraft.world.level.Level.END.identifier())) return true;
		}
		// The folder "data" of a world from before there was one for each dimension.
		return !old && dimension.equals(net.minecraft.world.level.Level.OVERWORLD.identifier()) && p.endsWith(Path.of("data", HORIZONS)) && !dimension(p);
	}

	// ---- taking it over

	private static final class Work {
		final Found from;
		final ClientLevel level;
		final Explored to;
		final Distant distant;
		int taken, known, broken;
		private long told = System.nanoTime();

		Work(Found from, ClientLevel level, Explored to, Distant distant) {
			this.from = from;
			this.level = level;
			this.to = to;
			this.distant = distant;
		}

		boolean over() { return SeedHorizon.explored() != to; }

		/** x and z of the area in areas. */
		void area(Areas areas, int ax, int az) {
			var a = areas.at(ax, az);
			if (a == null) return;
			int chunks = a.size() >> 4;
			for (int z = 0; z < chunks; z++) for (int x = 0; x < chunks; x++) {
				int cx = ax * chunks + x, cz = az * chunks + z;
				if (over() || !whole(a, x * 16, z * 16)) continue;
				// Own memories are newer, and know more.
				if (to.has(cx, cz)) {
					known++;
					continue;
				}
				try {
					var c = Copy.of(areas, a, cx, cz, level);
					if (c == null) continue;
					c.distant = distant;
					to.put(cx, cz, c.work());
					SeedHorizon.arrived(cx, cz);
					taken++;
				} catch (RuntimeException e) {
					if (broken++ == 0) SeedHorizon.LOG.warn("Could not take over a chunk", e);
				}
				if (taken % 4096 == 4095) to.save(true);
			}
			if (System.nanoTime() - told > 15_000_000_000L) {
				told = System.nanoTime();
				say("going", from.kind.title, String.format(Locale.ROOT, "%,d", taken));
			}
		}

		private static boolean whole(Area a, int x, int z) {
			for (int i = 0; i < 256; i++) if (!a.has(x + (i & 15), z + (i >> 4))) return false;
			return true;
		}
	}

	private static void take(Found f, ClientLevel level, Explored to, Distant distant) throws IOException {
		say("begins", f.kind.title);
		var w = new Work(f, level, to, distant);
		if (f.kind == Kind.HORIZONS) horizons(w);
		else voxy(w);
		if (w.over()) return;
		to.save(true);
		SeedHorizon.LOG.info("Took over {} chunks from {}, {} were known, {} broken", w.taken, f.kind.title, w.known, w.broken);
		say("done", f.kind.title, String.format(Locale.ROOT, "%,d", w.taken), String.format(Locale.ROOT, "%,d", w.known));
	}

	/** Biomes by name, plains for those that are gone. */
	private static final class Names {
		private final net.minecraft.core.HolderGetter<Biome> all;
		private final Map<String, Holder<Biome>> known = new HashMap<>();

		Names(ClientLevel level) { all = level.registryAccess().lookupOrThrow(Registries.BIOME); }

		Holder<Biome> get(String name) {
			return known.computeIfAbsent(name, n -> {
				var id = Identifier.tryParse(n);
				var b = id == null ? null : all.get(ResourceKey.create(Registries.BIOME, id)).orElse(null);
				return b != null ? b : all.get(Biomes.PLAINS).orElse(null);
			});
		}
	}

	private static <T extends Comparable<T>> BlockState with(BlockState s, Property<T> p, String value) { return p.getValue(value).map(v -> s.setValue(p, v)).orElse(s); }

	private static BlockState block(String name, Map<String, String> properties) {
		var id = Identifier.tryParse(name);
		var b = id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
		if (b == null) return AIR;
		var s = b.defaultBlockState();
		for (var e : properties.entrySet()) {
			var p = b.getStateDefinition().getProperty(e.getKey());
			if (p != null) s = with(s, p, e.getValue());
		}
		return s;
	}

	// ---- Distant Horizons

	private static final int WIDE = 64;
	/** Only from here on there are trees. The seed knows more than half-finished land. */
	private static final int WITH_TREES = 8;

	/** 64 x 64 columns of what lies on top of each other, from above. */
	private static final class Columns implements Area {
		final int minY;
		final BlockState[] blocks;
		final Holder<Biome>[] biomes;
		/** The place in the lists, where it begins and how high it is. */
		final int[][] id = new int[WIDE * WIDE][], low = new int[WIDE * WIDE][], high = new int[WIDE * WIDE][];
		final byte[][] light = new byte[WIDE * WIDE][];
		final byte[] step;
		/** Daylight up to the highest thing. The next area uses the same again. */
		private byte[] sky;
		private int tall;

		@SuppressWarnings("unchecked")
		Columns(int minY, int kinds, byte[] step) {
			this.minY = minY;
			this.step = step;
			// And earth as the last one.
			blocks = new BlockState[kinds + 1];
			biomes = new Holder[kinds + 1];
			blocks[kinds] = Blocks.DIRT.defaultBlockState();
		}

		private int find(int x, int y, int z) {
			int[] l = low[x * WIDE + z];
			if (l == null) return -1;
			y -= minY;
			// Sorted from above.
			int a = 0, b = l.length - 1;
			while (a < b) {
				int m = a + b >>> 1;
				if (l[m] <= y) b = m;
				else a = m + 1;
			}
			return l.length > 0 && l[a] <= y && y < l[a] + high[x * WIDE + z][a] ? a : -1;
		}

		@Override public int size() { return WIDE; }
		@Override public boolean has(int x, int z) {
			int i = x * WIDE + z;
			return id[i] != null && id[i].length > 0 && (step == null || step[i] < 0 || step[i] >= WITH_TREES);
		}
		@Override public BlockState at(int x, int y, int z) {
			int i = find(x, y, z);
			return i < 0 ? AIR : blocks[id[x * WIDE + z][i]];
		}
		@Override public int light(int x, int y, int z) {
			int i = find(x, y, z);
			if (i < 0) return y < minY ? 0 : 0xF0;
			byte[] of = light[x * WIDE + z];
			// They keep the light on top of each thing, so what lies below the air knows best how bright the air is.
			int l = of[i > 0 && i + 1 < of.length && blocks[id[x * WIDE + z][i]].isAir() || i + 1 < of.length && y - minY == low[x * WIDE + z][i] ? i + 1 : i];
			int day = day(x, y - minY, z);
			// What comes in from beyond the edge of the area is not known here.
			if (day == 0 && Math.min(Math.min(x, z), WIDE - 1 - Math.max(x, z)) < 14 && (l & 15) >= 11) day = l & 15;
			return day << 4 | l >> 4 & 15;
		}
		private int day(int x, int y, int z) { return y >= tall ? 15 : y < 0 ? 0 : sky[(x * WIDE + z) * tall + y]; }
		@Override public Holder<Biome> biome(int x, int z) {
			int[] of = id[x * WIDE + z];
			for (int k : of) if (!blocks[k].isAir()) return biomes[k];
			return biomes[of[0]];
		}
		@Override public int top(int x, int z) {
			int c = x * WIDE + z;
			for (int i = 0; i < id[c].length; i++) if (!blocks[id[c][i]].isAir()) return minY + low[c][i] + high[c][i] - 1;
			return minY - 1;
		}

		private boolean solid(boolean[] solid, int x, int y, int z) {
			if (x < 0 || z < 0 || x >= WIDE || z >= WIDE) return false;
			int i = find(x, y, z);
			return i >= 0 && solid[id[x * WIDE + z][i]];
		}

		private boolean earth(boolean[] natural, int x, int y, int z) {
			int i = find(x, y, z);
			return i >= 0 && natural[id[x * WIDE + z][i]];
		}

		/** Their daylight comes in through walls where the land beside it was not loaded yet, so it is worked out again. Returns the room for the next one. */
		byte[] shine(byte[] room) {
			tall = 1;
			for (int c = 0; c < id.length; c++) if (id[c] != null) for (int i = 0; i < id[c].length; i++) if (!blocks[id[c][i]].isAir()) {
				tall = Math.max(tall, low[c][i] + high[c][i] + 1);
				break;
			}
			int cells = WIDE * WIDE * tall;
			sky = room.length >= cells ? room : new byte[cells];
			Arrays.fill(sky, 0, cells, (byte) 0);
			// How much each takes away: nothing, a little or all of it.
			var dims = new byte[cells];
			var takes = new byte[blocks.length];
			for (int k = 0; k < takes.length; k++) {
				var s = blocks[k];
				takes[k] = (byte) (s.canOcclude() && net.minecraft.world.level.block.Block.isShapeFullBlock(s.getShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) ? 15 : s.propagatesSkylightDown() ? 0 : 1);
			}
			var now = new it.unimi.dsi.fastutil.ints.IntArrayList();
			for (int c = 0; c < id.length; c++) {
				int at = c * tall;
				if (id[c] == null || id[c].length == 0) {
					Arrays.fill(dims, at, at + tall, (byte) 15);
					continue;
				}
				for (int i = 0; i < id[c].length; i++) if (takes[id[c][i]] != 0) Arrays.fill(dims, at + Math.min(tall, Math.max(0, low[c][i])), at + Math.clamp(low[c][i] + high[c][i], 0, tall), takes[id[c][i]]);
				for (int y = tall - 1, l = 15; y >= 0 && l > 0; y--) {
					l -= dims[at + y];
					if (l > 0) sky[at + y] = (byte) l;
				}
			}
			for (int i = 0; i < cells; i++) if (sky[i] > 1) now.add(i);
			// Only those with something darker beside them go on, the others are taken off at once.
			for (var next = new it.unimi.dsi.fastutil.ints.IntArrayList(); !now.isEmpty(); ) {
				next.clear();
				for (int n = 0; n < now.size(); n++) {
					int i = now.getInt(n), l = sky[i], c = i / tall, y = i % tall, x = c / WIDE, z = c % WIDE;
					if (x > 0) spread(dims, i - WIDE * tall, l, next);
					if (x < WIDE - 1) spread(dims, i + WIDE * tall, l, next);
					if (z > 0) spread(dims, i - tall, l, next);
					if (z < WIDE - 1) spread(dims, i + tall, l, next);
					if (y > 0) spread(dims, i - 1, l, next);
					if (y < tall - 1) spread(dims, i + 1, l, next);
				}
				var t = now;
				now = next;
				next = t;
			}
			return sky;
		}

		private void spread(byte[] dims, int to, int light, it.unimi.dsi.fastutil.ints.IntArrayList next) {
			int l = light - Math.max(1, dims[to]);
			if (l <= sky[to]) return;
			sky[to] = (byte) l;
			if (l > 1) next.add(to);
		}

		/**
		 * Where nobody can see a block they keep the one above it instead: trunks and floors go down to the bedrock. The ground
		 * begins again where it does beside them.
		 */
		void repair() {
			int kinds = blocks.length, dirt = kinds - 1;
			boolean[] solid = new boolean[kinds], natural = new boolean[kinds], grass = new boolean[kinds];
			for (int k = 0; k < kinds; k++) {
				var s = blocks[k];
				solid[k] = !s.isAir() && s.getFluidState().isEmpty() && (s.canOcclude() || !s.propagatesSkylightDown()) && net.minecraft.world.level.block.Block.isShapeFullBlock(s.getShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
				natural[k] = Capture.natural(s);
				grass[k] = s.is(net.minecraft.tags.BlockTags.GRASS_BLOCKS) || s.is(Blocks.PODZOL) || s.is(Blocks.MYCELIUM);
			}
			var open = new it.unimi.dsi.fastutil.ints.IntArrayList();
			for (int c = 0; c < id.length; c++) if (id[c] != null) {
				boolean any = false;
				for (int i = 0; i + 1 < id[c].length; i++) {
					int k = id[c][i];
					if (grass[k] && high[c][i] > 1) {
						split(c, i, low[c][i] + high[c][i] - 1, dirt);
						i++;
					}
					else any |= solid[k] && !natural[k] && high[c][i] > 1;
				}
				if (any) open.add(c);
			}
			for (boolean again = true; again; ) {
				again = false;
				for (int n = 0; n < open.size(); n++) {
					int c = open.getInt(n), x = c / WIDE, z = c % WIDE;
					for (int i = 0; i + 1 < id[c].length; i++) {
						int k = id[c][i];
						if (!solid[k] || natural[k]) continue;
						for (int y = low[c][i] + high[c][i] - 1 + minY; y >= low[c][i] + minY; y--) {
							if (!solid(solid, x, y + 1, z) || !solid(solid, x + 1, y, z) || !solid(solid, x - 1, y, z) || !solid(solid, x, y, z + 1) || !solid(solid, x, y, z - 1)) continue;
							if (!earth(natural, x + 1, y, z) && !earth(natural, x - 1, y, z) && !earth(natural, x, y, z + 1) && !earth(natural, x, y, z - 1)) continue;
							split(c, i++, y - minY + 1, dirt);
							again = true;
							break;
						}
					}
				}
			}
		}

		/** Everything of the thing i below top becomes another one. */
		private void split(int c, int i, int top, int kind) {
			if (top == low[c][i] + high[c][i]) {
				id[c][i] = kind;
				return;
			}
			int n = id[c].length + 1;
			id[c] = Arrays.copyOf(id[c], n);
			low[c] = Arrays.copyOf(low[c], n);
			high[c] = Arrays.copyOf(high[c], n);
			light[c] = Arrays.copyOf(light[c], n);
			System.arraycopy(id[c], i, id[c], i + 1, n - 1 - i);
			System.arraycopy(low[c], i, low[c], i + 1, n - 1 - i);
			System.arraycopy(high[c], i, high[c], i + 1, n - 1 - i);
			System.arraycopy(light[c], i, light[c], i + 1, n - 1 - i);
			id[c][i + 1] = kind;
			high[c][i + 1] = top - low[c][i];
			high[c][i] -= high[c][i + 1];
			low[c][i] = top;
			light[c][i + 1] = 0;
		}

		/** Reads the columns of a rectangle. */
		void read(byte[] b, int x0, int x1, int z0, int z1) throws IOException {
			int[] at = {0};
			try {
				for (int x = x0; x < x1; x++) for (int z = z0; z < z1; z++) {
					int c = x * WIDE + z, n = number(b, at);
					if (n > 4096) throw new IOException("impossible column");
					id[c] = new int[n];
					low[c] = new int[n];
					high[c] = new int[n];
					light[c] = new byte[n];
				}
				for (int x = x0; x < x1; x++) for (int z = z0; z < z1; z++) {
					int[] c = id[x * WIDE + z];
					for (int i = 0; i < c.length; i++) c[i] = number(b, at);
				}
				for (int x = x0; x < x1; x++) for (int z = z0; z < z1; z++) {
					int[] c = high[x * WIDE + z];
					for (int i = 0; i < c.length; i++) c[i] = number(b, at);
				}
				int before = 0;
				for (int x = x0; x < x1; x++) for (int z = z0; z < z1; z++) {
					int c = x * WIDE + z;
					for (int i = 0; i < id[c].length; i++) {
						int off = 0;
						if ((id[c][i] & 1) != 0) {
							int v = number(b, at);
							off = v >>> 1 ^ -(v & 1);
						}
						low[c][i] = before = before - high[c][i] + off;
					}
				}
				for (int x = x0; x < x1; x++) for (int z = z0; z < z1; z++) {
					int c = x * WIDE + z;
					for (int i = 0; i < id[c].length; i++) {
						if ((id[c][i] & 2) != 0) light[c][i] = b[at[0]++];
						id[c][i] >>= 2;
						if (id[c][i] >= blocks.length - 1) throw new IOException("unknown block");
					}
				}
			} catch (IndexOutOfBoundsException e) {
				throw new IOException("columns end too early", e);
			}
		}

		/** The older way: all of them with everything in one number each. */
		void readOld(byte[] b) throws IOException {
			var in = new DataInputStream(new ByteArrayInputStream(b));
			for (int c = 0; c < WIDE * WIDE; c++) {
				int n = in.readShort();
				if (n < 0 || n > 4096) throw new IOException("impossible column");
				id[c] = new int[n];
				low[c] = new int[n];
				high[c] = new int[n];
				light[c] = new byte[n];
				for (int i = 0; i < n; i++) {
					long v = in.readLong();
					id[c][i] = (int) v & Integer.MAX_VALUE;
					high[c][i] = (int) (v >> 32) & 0xFFF;
					low[c][i] = (int) (v >> 44) & 0xFFF;
					light[c][i] = (byte) ((v >> 56 & 15) | (v >> 60 & 15) << 4);
					if (id[c][i] >= blocks.length - 1) throw new IOException("unknown block");
				}
			}
		}

		private static int number(byte[] b, int[] at) throws IOException {
			int v = 0;
			for (int shift = 0; shift < 32; shift += 7) {
				byte c = b[at[0]++];
				v |= (c & 127) << shift;
				if (c >= 0) return v;
			}
			throw new IOException("impossible number");
		}
	}

	private static byte[] unpack(Object from, int how) throws IOException {
		if (!(from instanceof byte[] b)) return null;
		return switch (how) {
			case 0 -> b;
			case 1 -> Unpack.lz4(b);
			case 2, 4 -> Unpack.zstd(b);
			case 3 -> Unpack.xz(b);
			default -> throw new IOException("unknown packing " + how);
		};
	}

	/** minecraft:oak_stairs_STATE_{facing:east}{half:bottom} */
	private static BlockState horizonsBlock(String s) {
		int extra = s.indexOf("_EXTRA_");
		if (extra >= 0) s = s.substring(0, extra);
		int state = s.indexOf("_STATE_");
		if (state < 0) return block(s, Map.of());
		var properties = new HashMap<String, String>();
		for (String p : s.substring(state + 7).split("[{}]+")) {
			int colon = p.indexOf(':');
			if (colon > 0) properties.put(p.substring(0, colon), p.substring(colon + 1).toLowerCase(Locale.ROOT));
		}
		return block(s.substring(0, state), properties);
	}

	private static void horizons(Work w) throws IOException {
		var names = new Names(w.level);
		var blocks = new HashMap<String, BlockState>();
		var room = new byte[1][0];
		try (var db = new Sqlite(w.from.path)) {
			if (!db.has("FullData")) throw new IOException("made by a version of Distant Horizons that is too old");
			db.read("FullData", List.of("DetailLevel", "PosX", "PosZ", "Data", "ColumnGenerationStep", "Mapping", "DataFormatVersion", "CompressionMode", "NorthAdjData", "SouthAdjData", "EastAdjData", "WestAdjData"), v -> {
				if (w.over()) return false;
				if (!(v[0] instanceof Long detail) || detail != 0 || !(v[1] instanceof Long x) || !(v[2] instanceof Long z)) return true;
				try {
					int how = v[7] instanceof Long l ? l.intValue() : 0;
					var in = new DataInputStream(new ByteArrayInputStream(java.util.Objects.requireNonNull(unpack(v[5], how), "no list of blocks")));
					int kinds = in.readInt();
					if (kinds < 0 || kinds > 1 << 20) throw new IOException("impossible number of blocks");
					var c = new Columns(w.level.getMinY(), kinds, unpack(v[4], how));
					for (int i = 0; i < kinds; i++) {
						String[] both = in.readUTF().split("_DH-BSW_", 2);
						c.biomes[i] = names.get(both[0]);
						c.blocks[i] = both.length < 2 ? AIR : blocks.computeIfAbsent(both[1], Import::horizonsBlock);
					}
					byte[] data = unpack(v[3], how);
					if (data == null) return true;
					if (v[6] instanceof Long version && version == 1) c.readOld(data);
					else {
						c.read(data, 1, WIDE - 1, 1, WIDE - 1);
						// The rim is kept apart, for the neighbours.
						for (int i = 0; i < 4; i++) {
							byte[] rim = unpack(v[8 + i], how);
							if (rim != null && rim.length > 0) c.read(rim, i == 2 ? WIDE - 1 : 0, i == 3 ? 1 : WIDE, i == 1 ? WIDE - 1 : 0, i == 0 ? 1 : WIDE);
						}
					}
					c.repair();
					room[0] = c.shine(room[0]);
					int ax = x.intValue(), az = z.intValue();
					w.area((a, b) -> a == ax && b == az ? c : null, ax, az);
				} catch (IOException | RuntimeException e) {
					if (w.broken++ == 0) SeedHorizon.LOG.warn("Could not read a part of Distant Horizons' land", e);
				}
				return true;
			});
		}
	}

	// ---- Voxy

	private static final int CUBE = 32;

	/** written: which of its eight parts have more in them than plain day or night. */
	private record Cube(char[] at, BlockState[] blocks, byte[] light, Holder<Biome>[] biomes, boolean[] written) {}

	/** Cubes of 32 blocks on top of each other. */
	private record Cubes(int low, Cube[] cubes, boolean[] there, int[] tops) implements Area {
		private Cube cube(int y) {
			int i = (y >> 5) - low;
			return i < 0 || i >= cubes.length ? null : cubes[i];
		}
		private static int index(int x, int y, int z) { return (y & 31) << 10 | z << 5 | x; }

		/** Voxy stops where it is when the world is closed. Then parts of 16 blocks are missing: below, in the middle or on top, where the land ends as if cut off. */
		boolean unfinished(int x, int z, int minY) {
			int most = Integer.MIN_VALUE, cut = 0;
			for (int i = 0; i < 256; i++) {
				int t = top(x * 16 + (i & 15), z * 16 + (i >> 4));
				if ((t & 15) == 15 && !at(x * 16 + (i & 15), t, z * 16 + (i >> 4)).is(Blocks.BEDROCK)) cut++;
				most = Math.max(most, t);
			}
			if (cut > 200) return true;
			for (int y = minY; y <= most; y += 16) {
				var c = cube(y);
				if (c == null || !c.written[(y >> 4 & 1) * 4 + z * 2 + x]) return true;
			}
			return false;
		}

		@Override public int size() { return CUBE; }
		@Override public boolean has(int x, int z) { return there[(z >> 4) * 2 + (x >> 4)]; }
		@Override public BlockState at(int x, int y, int z) {
			var c = cube(y);
			return c == null ? AIR : c.blocks[c.at[index(x, y, z)]];
		}
		@Override public int light(int x, int y, int z) {
			var c = cube(y);
			if (c == null) return y >> 5 < low ? 0 : 0xF0;
			int l = c.light[c.at[index(x, y, z)]];
			// Empty cubes in the sky have no light at all.
			return (y > top(x, z) ? 15 : l & 15) << 4 | l >> 4 & 15;
		}
		@Override public int top(int x, int z) {
			int c = z * CUBE + x;
			return tops[c] == 0 ? tops[c] = find(x, z) : tops[c];
		}
		private int find(int x, int z) {
			for (int i = cubes.length - 1; i >= 0; i--) if (cubes[i] != null) for (int y = 31; y >= 0; y--) if (!cubes[i].blocks[cubes[i].at[index(x, y, z)]].isAir()) return (i + low) * CUBE + y;
			return low * CUBE - 1;
		}
		@Override public Holder<Biome> biome(int x, int z) {
			int y = top(x, z);
			var c = cube(y);
			return c == null ? null : c.biomes[c.at[index(x, y, z)]];
		}
	}

	private static long place(int x, int y, int z) { return (y & 0xFFFL) << 48 | (z & 0xFFFFFFL) << 24 | x & 0xFFFFFFL; }

	/** Up to 26.3 the height had fewer bits, and the last four were not used. */
	private static long old(int x, int y, int z) { return (y & 0xFFL) << 52 | (z & 0xFFFFFFL) << 28 | (x & 0xFFFFFFL) << 4; }

	private static void voxy(Work w) throws IOException {
		var names = new Names(w.level);
		var blocks = new HashMap<Integer, BlockState>();
		var biomes = new HashMap<Integer, Holder<Biome>>();
		try (var db = new Rocks(w.from.path)) {
			for (long k : db.keys("id_mappings")) {
				byte[] b = db.get("id_mappings", k);
				if (b == null) continue;
				// Only the largest are packed once more.
				var tag = NbtIo.readCompressed(new ByteArrayInputStream(packed(b) ? Unpack.zstd(b) : b), NbtAccounter.create(1 << 20));
				int id = (int) k & 0x3FFFFFFF;
				if (k >>> 30 == 2) biomes.put(id, names.get(tag.getStringOr("biome_id", "")));
				else if (k >>> 30 == 1 && tag.get("block_state") instanceof CompoundTag s) {
					// The game has changed how it writes this down.
					var properties = new HashMap<String, String>();
					for (String list : List.of("Properties", "properties")) {
						var p = s.getCompoundOrEmpty(list);
						for (String n : p.keySet()) properties.put(n, p.getStringOr(n, ""));
					}
					blocks.put(id, block(s.getStringOr("Name", s.getStringOr("id", "")), properties));
				} else if (k >>> 30 == 1) blocks.put(id, block(tag.getStringOr("block_state", ""), Map.of()));
			}
			int low = w.level.getMinY() >> 5, high = w.level.getMaxY() >> 5;
			var kept = new LinkedHashMap<Long, Area>(64, .75F, true) {
				@Override protected boolean removeEldestEntry(Map.Entry<Long, Area> e) { return size() > 12; }
			};
			var there = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
			boolean old = true;
			for (long k : db.keys("world_sections")) old &= (k & 15) == 0;
			boolean early = old;
			for (long k : db.keys("world_sections")) there.add((early ? k >> 4 : k) & 0xFFFFFFFFFFFFL);
			Areas areas = (x, z) -> {
				long key = place(x, 0, z);
				if (!there.contains(key)) return null;
				if (kept.containsKey(key)) return kept.get(key);
				var cubes = new Cube[high - low + 1];
				var full = new boolean[4];
				for (int y = low; y <= high; y++) try {
					byte[] b = db.get("world_sections", early ? old(x, y, z) : place(x, y, z));
					if (b != null && b.length > 0) cubes[y - low] = cube(Unpack.zstd(b), blocks, biomes, names, full);
				} catch (IOException e) {
					if (w.broken++ == 0) SeedHorizon.LOG.warn("Could not read a part of Voxy's land", e);
				}
				var a = new Cubes(low, cubes, full, new int[CUBE * CUBE]);
				kept.put(key, a);
				return a;
			};
			// Neighbours one after the other, as they are needed together.
			long[] order = there.toLongArray();
			it.unimi.dsi.fastutil.longs.LongArrays.quickSort(order, (a, b) -> {
				int c = Long.compare((a >> 24 + 4) & 0xFFFFF, (b >> 24 + 4) & 0xFFFFF);
				return c != 0 ? c : Long.compare(a & 0xFFFFFF, b & 0xFFFFFF) != 0 ? Long.compare(a & 0xFFFFFF, b & 0xFFFFFF) : Long.compare(a, b);
			});
			var later = new it.unimi.dsi.fastutil.longs.LongArrayList();
			for (long k : order) {
				if (w.over()) return;
				int x = (int) (k << 40 >> 40), z = (int) (k << 16 >> 40);
				var c = (Cubes) areas.at(x, z);
				boolean all = true;
				for (int i = 0; i < 4; i++) if (c.there[i] && c.unfinished(i & 1, i >> 1, w.level.getMinY())) all = c.there[i] = false;
				if (!all) later.add(k);
				w.area(areas, x, z);
			}
			// Where there is no floor it is like that everywhere, and nothing is missing.
			if (later.size() > order.length / 2) {
				kept.clear();
				for (long k : later) w.area(areas, (int) (k << 40 >> 40), (int) (k << 16 >> 40));
			}
		}
	}

	private static boolean packed(byte[] b) { return b.length > 3 && b[0] == 0x28 && b[1] == (byte) 0xB5 && b[2] == 0x2F; }

	@SuppressWarnings("unchecked")
	private static Cube cube(byte[] b, Map<Integer, BlockState> blocks, Map<Integer, Holder<Biome>> biomes, Names names, boolean[] full) throws IOException {
		int cells = CUBE * CUBE * CUBE;
		var in = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
		if (b.length < 16 + cells * 2) throw new IOException("cube ends too early");
		int kinds = in.getChar(8);
		if (b.length < 16 + cells * 2 + kinds * 8) throw new IOException("cube ends too early");
		var c = new Cube(new char[cells], new BlockState[kinds], new byte[kinds], new Holder[kinds], new boolean[8]);
		var some = new boolean[kinds];
		for (int i = 0; i < kinds; i++) {
			long v = in.getLong(16 + cells * 2 + i * 8);
			int block = (int) (v >> 27) & 0xFFFFF;
			some[i] = block != 0 || v >>> 56 != 0 && v >>> 56 != 15;
			c.blocks[i] = block == 0 ? AIR : blocks.getOrDefault(block, AIR);
			c.light[i] = (byte) (v >> 56);
			c.biomes[i] = biomes.computeIfAbsent((int) (v >> 47) & 0x1FF, n -> names.get(""));
		}
		in.position(16);
		in.asCharBuffer().get(c.at);
		for (int i = 0; i < cells; i++) {
			if (c.at[i] >= kinds) throw new IOException("unknown block");
			if (!c.blocks[c.at[i]].isAir()) full[(i >> 9 & 1) * 2 + (i >> 4 & 1)] = true;
			if (some[c.at[i]]) c.written[(i >> 14) * 4 + (i >> 9 & 1) * 2 + (i >> 4 & 1)] = true;
		}
		return c;
	}

	// ---- as a chunk

	private static final class Copy extends Capture {
		private final Areas areas;
		private final Area area;
		private final int ax, az, mask, shift;
		private final Map<ColorResolver, int[]> tints = new IdentityHashMap<>();
		private int lastX, lastZ;
		private Area last;

		private Copy(Areas areas, Area area, int cx, int cz, int low, int count, int sea, int minY) {
			super(cx, cz, low, count, sea, minY);
			this.areas = areas;
			this.area = last = area;
			mask = area.size() - 1;
			shift = Integer.numberOfTrailingZeros(area.size());
			ax = lastX = bx >> shift;
			az = lastZ = bz >> shift;
		}

		/** Null if there is nothing at all. As far down as Capture looks at a real chunk. */
		static Copy of(Areas areas, Area area, int cx, int cz, ClientLevel level) {
			int mask = area.size() - 1, x0 = cx * 16 & mask, z0 = cz * 16 & mask, sea = level.getSeaLevel(), minY = level.getMinY(), least = 64, most = minY - 1;
			var tops = new short[256];
			for (int i = 0; i < 256; i++) {
				int t = area.top(x0 + (i & 15), z0 + (i >> 4));
				tops[i] = (short) t;
				least = Math.min(least, t);
				most = Math.max(most, t);
			}
			if (most < minY) return null;
			int bottom = minY >> 4, low = Math.max(bottom, least - 40 >> 4);
			if (sea <= minY) low = bottom;
			else while (low > bottom && (wet(area, x0, z0, low << 4) || (low << 4) + 16 > sea && open(area, x0, z0, low << 4))) low--;
			var c = new Copy(areas, area, cx, cz, low, Math.max(1, (most >> 4) - low + 2), sea, minY);
			System.arraycopy(tops, 0, c.heights, 0, 256);
			return c;
		}

		private static boolean wet(Area a, int x0, int z0, int y) {
			for (int i = 0; i < 256; i++) if (a.at(x0 + (i & 15), y, z0 + (i >> 4)).getFluidState().is(FluidTags.WATER)) return true;
			return false;
		}

		/** Daylight below a platform. */
		private static boolean open(Area a, int x0, int z0, int y) {
			for (int i = 0; i < 16; i++) {
				int x = x0 + (i & 3) * 5, z = z0 + (i >> 2) * 5;
				if (a.at(x, y, z).isAir() && a.light(x, y, z) >> 4 > 0) return true;
			}
			return false;
		}

		private Area area(int x, int z) {
			int i = x >> shift, k = z >> shift;
			if (i == ax && k == az) return area;
			if (i != lastX || k != lastZ) {
				last = areas.at(i, k);
				lastX = i;
				lastZ = k;
			}
			return last;
		}

		@Override BlockState at(int x, int y, int z) {
			int wx = bx + x, wz = bz + z;
			var a = area(wx, wz);
			return a == null || !a.has(wx & mask, wz & mask) ? AIR : a.at(wx & mask, y, wz & mask);
		}

		@Override int light(int x, int y, int z) {
			int wx = bx + x, wz = bz + z;
			var a = area(wx, wz);
			return a == null || !a.has(wx & mask, wz & mask) ? 0xF0 : a.light(wx & mask, y, wz & mask);
		}

		@Override public int getBlockTint(BlockPos p, ColorResolver r) {
			int[] c = tints.computeIfAbsent(r, k -> {
				var t = new int[16];
				for (int i = 0; i < 16; i++) t[i] = blend(k, bx + (i & 3) * 4 + 2, bz + (i >> 2) * 4 + 2);
				return t;
			});
			return c[(p.getZ() & 15) / 4 * 4 + (p.getX() & 15) / 4];
		}

		/** The game mixes the colours of five blocks each way. */
		private int blend(ColorResolver r, int x, int z) {
			int red = 0, green = 0, blue = 0, n = 0;
			for (int k = -2; k <= 2; k += 2) for (int i = -2; i <= 2; i += 2) {
				int wx = Math.clamp(x + i, bx, bx + 15), wz = Math.clamp(z + k, bz, bz + 15);
				var b = area.biome(wx & mask, wz & mask);
				if (b == null) continue;
				int c = r.getColor(b.value(), wx, wz);
				red += c >> 16 & 255;
				green += c >> 8 & 255;
				blue += c & 255;
				n++;
			}
			return n == 0 ? 0xFF7FB238 : 0xFF000000 | red / n << 16 | green / n << 8 | blue / n;
		}
	}
}
