package io.github.vinconstantin.minecraftiptv.client;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;

/** Personal settings, stored in {@code config/minecraftiptv-client.json}. */
public final class ClientConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public enum Fit {
		FIT,
		CROP,
		STRETCH
	}

	public boolean enabled = true;
	/** Percentage. */
	public int volume = 100;
	public boolean directionalSound = true;
	public int hearingDistance = 32;
	public boolean muteWhenUnfocused = false;
	public int viewDistance = 64;
	public int maxScreens = 2;
	/** Maximum height of the picture, in pixels. */
	public int maxQuality = 720;
	public Fit fit = Fit.FIT;
	/** Percentage. */
	public int brightness = 100;
	public int bufferSeconds = 2;

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("minecraftiptv-client.json");
	}

	public static ClientConfig load() {
		ClientConfig config = null;

		if (Files.exists(file())) {
			try (Reader reader = Files.newBufferedReader(file())) {
				config = GSON.fromJson(reader, ClientConfig.class);
			} catch (IOException | JsonParseException e) {
				MinecraftIptv.LOGGER.error("Could not read {}, using the default settings", file(), e);
			}
		}

		if (config == null) {
			config = new ClientConfig();
		}

		config.volume = Math.clamp(config.volume, 0, 100);
		config.hearingDistance = Math.clamp(config.hearingDistance, 4, 128);
		config.viewDistance = Math.clamp(config.viewDistance, 8, 256);
		config.maxScreens = Math.clamp(config.maxScreens, 1, 8);
		config.maxQuality = Math.clamp(config.maxQuality, 240, 2160);
		config.fit = config.fit == null ? Fit.FIT : config.fit;
		config.brightness = Math.clamp(config.brightness, 10, 100);
		config.bufferSeconds = Math.clamp(config.bufferSeconds, 1, 6);
		return config;
	}

	public void save() {
		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(this));
		} catch (IOException e) {
			MinecraftIptv.LOGGER.error("Could not save {}", file(), e);
		}
	}
}
