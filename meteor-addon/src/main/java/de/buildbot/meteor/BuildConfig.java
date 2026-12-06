package de.buildbot.meteor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Gespeichert in .minecraft/config/buildbot.json: Platzierung und gesetzte Hilfsblöcke. */
public final class BuildConfig {
	public static BuildConfig C = new BuildConfig();
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public String datei = "";
	public boolean platziert = false;
	public int x, y, z, drehung; // drehung: 0-3 (je 90° im Uhrzeigersinn)
	public boolean gespiegelt = false;
	public List<Integer> hilfsbloecke = new ArrayList<>(); // x,y,z,...

	static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("buildbot.json");
	}

	static Path schematicDir() {
		return FabricLoader.getInstance().getGameDir().resolve("schematics");
	}

	public static void load() {
		try {
			if (Files.exists(file())) {
				try (Reader r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
					BuildConfig c = GSON.fromJson(r, BuildConfig.class);
					if (c != null) C = c;
				}
			}
		} catch (Exception ignored) {
			C = new BuildConfig();
		}
		if (C.hilfsbloecke == null) C.hilfsbloecke = new ArrayList<>();
		if (C.datei == null) C.datei = "";
	}

	public static void save() {
		try {
			Files.createDirectories(file().getParent());
			try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
				GSON.toJson(C, w);
			}
		} catch (Exception ignored) {
		}
	}
}
