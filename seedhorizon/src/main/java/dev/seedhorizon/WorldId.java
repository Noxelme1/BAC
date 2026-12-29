package dev.seedhorizon;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;

/**
 * The folder with the distant land of an own world is named after the world, and a new world gets the name of a deleted
 * one. So both hold the same number, and what was explored in another world is put away instead of being shown.
 */
final class WorldId {
	private static volatile Path claimed;

	/** Render thread, before anything is read from the folder. Forgotten again when the world is left. */
	static void claim(Path world, Path folder) {
		if (folder.equals(claimed)) return;
		claimed = folder;
		try {
			Path mine = world.resolve("seedhorizon.id"), theirs = folder.resolve("world.id");
			String id = read(mine);
			if (id.isEmpty()) Files.writeString(mine, id = UUID.randomUUID().toString());
			if (id.equals(read(theirs))) return;
			putAway(folder);
			Files.createDirectories(folder);
			Files.writeString(theirs, id);
		} catch (IOException e) {
			SeedHorizon.LOG.warn("Could not check which world the saved distant land belongs to", e);
		}
	}

	static void left() { claimed = null; }

	private static String read(Path f) throws IOException { return Files.exists(f) ? Files.readString(f).trim() : ""; }

	/** Only what was explored. What comes from the seed is checked against the seed by TileCache. */
	private static void putAway(Path folder) throws IOException {
		if (!Files.isDirectory(folder)) return;
		Path old = folder.resolve("old");
		boolean first = true;
		for (Path dir : list(folder)) {
			if (dir.equals(old) || !Files.isDirectory(dir)) continue;
			for (Path f : list(dir)) {
				if (!f.getFileName().toString().matches("r\\.-?\\d+\\.-?\\d+\\.bin")) continue;
				if (first) {
					clear(old);
					SeedHorizon.LOG.info("The explored land saved here belongs to another world and is put away");
				}
				first = false;
				Path to = old.resolve(dir.getFileName());
				Files.createDirectories(to);
				Files.move(f, to.resolve(f.getFileName()), StandardCopyOption.REPLACE_EXISTING);
			}
		}
	}

	/** Only the last one is kept. */
	private static void clear(Path old) throws IOException {
		if (!Files.isDirectory(old)) return;
		for (Path dir : list(old)) if (Files.isDirectory(dir)) for (Path f : list(dir)) if (Files.isRegularFile(f)) Files.delete(f);
	}

	private static List<Path> list(Path dir) throws IOException {
		try (var s = Files.list(dir)) {
			return s.toList();
		}
	}
}
