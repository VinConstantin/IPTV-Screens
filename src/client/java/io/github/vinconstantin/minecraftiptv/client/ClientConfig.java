package io.github.vinconstantin.minecraftiptv.client;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.loader.api.FabricLoader;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;

/** Personal settings, stored in {@code config/minecraftiptv-client.json}. */
public final class ClientConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public enum Fit {
		FIT,
		CROP,
		STRETCH
	}

	public boolean enabled = true;
	public static final int MAX_VOLUME = 200;

	/** Percentage, up to {@link #MAX_VOLUME}. */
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

	/** Whether a screen gets quieter with distance, or keeps its volume up to the hearing distance. */
	public boolean fadeWithDistance = true;
	/** Percentage. */
	public int subtitleSize = 100;
	/** Names of the keys to hold together to open the settings. */
	public List<String> settingsKeys = SettingsShortcut.DEFAULT;
	/** What /iptv uses when it is typed alone. Empty when not set. */
	public String playlistUrl = "";
	public String playlistUsername = "";
	public String playlistPassword = "";

	/** The default playlist, or null. */
	public PlaylistSource playlist() {
		return playlistUrl.isEmpty() ? null : new PlaylistSource(playlistUrl, playlistUsername, playlistPassword);
	}

	/** @param playlist null to forget it */
	public void setPlaylist(PlaylistSource playlist) {
		playlistUrl = playlist == null ? "" : playlist.url();
		playlistUsername = playlist == null ? "" : playlist.username();
		playlistPassword = playlist == null ? "" : playlist.password();
		save();
	}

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

		config.volume = Math.clamp(config.volume, 0, MAX_VOLUME);
		config.hearingDistance = Math.clamp(config.hearingDistance, 4, 128);
		config.viewDistance = Math.clamp(config.viewDistance, 8, 256);
		config.maxScreens = Math.clamp(config.maxScreens, 1, 8);
		config.maxQuality = Math.clamp(config.maxQuality, 240, 2160);
		config.fit = config.fit == null ? Fit.FIT : config.fit;
		config.brightness = Math.clamp(config.brightness, 10, 100);
		config.bufferSeconds = Math.clamp(config.bufferSeconds, 1, 6);
		config.subtitleSize = Math.clamp(config.subtitleSize, 50, 200);
		config.playlistUrl = config.playlistUrl == null ? "" : config.playlistUrl;
		config.playlistUsername = config.playlistUsername == null ? "" : config.playlistUsername;
		config.playlistPassword = config.playlistPassword == null ? "" : config.playlistPassword;
		config.settingsKeys = validKeys(config.settingsKeys) ? config.settingsKeys : SettingsShortcut.DEFAULT;
		return config;
	}

	private static boolean validKeys(List<String> names) {
		try {
			return names != null && !names.isEmpty() && names.size() <= SettingsShortcut.MAX_KEYS
					&& names.stream().allMatch(name -> InputConstants.getKey(name).getType() == InputConstants.Type.KEYBOARD);
		} catch (IllegalArgumentException | IndexOutOfBoundsException | NullPointerException e) {
			return false;
		}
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
