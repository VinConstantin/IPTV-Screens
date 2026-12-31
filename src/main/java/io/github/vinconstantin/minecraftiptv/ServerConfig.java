package io.github.vinconstantin.minecraftiptv;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;

/** Server-side settings, stored in {@code config/minecraftiptv-server.json}. */
public final class ServerConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** Permission level needed to create, reconfigure or remove screens. The singleplayer owner always can. */
	public int setupPermissionLevel = 2;
	/** Permission level needed to change the channel or to pause a screen. */
	public int channelPermissionLevel = 0;
	/** Largest width or height of a screen, in blocks. */
	public int maxScreenSize = 64;
	/** Players further than this never receive the video. */
	public int maxViewDistance = 128;
	/** Whether screens can play YouTube, once an operator agreed to download yt-dlp and Deno from the menu. */
	public boolean youtube = true;
	/** Best YouTube picture, in lines. More needs more upload bandwidth for every viewer. */
	public int youtubeMaxQuality = 1080;

	public static ServerConfig load() {
		Path file = FabricLoader.getInstance().getConfigDir().resolve("minecraftiptv-server.json");
		ServerConfig config = null;

		if (Files.exists(file)) {
			try (Reader reader = Files.newBufferedReader(file)) {
				config = GSON.fromJson(reader, ServerConfig.class);
			} catch (IOException | JsonParseException e) {
				// Keep the broken file so its owner can fix it.
				MinecraftIptv.LOGGER.error("Could not read {}, using the default settings", file, e);
				return new ServerConfig();
			}
		}

		if (config == null) {
			config = new ServerConfig();
		}

		config.setupPermissionLevel = Math.clamp(config.setupPermissionLevel, 0, 4);
		config.channelPermissionLevel = Math.clamp(config.channelPermissionLevel, 0, 4);
		config.maxScreenSize = Math.clamp(config.maxScreenSize, 1, 256);
		config.maxViewDistance = Math.clamp(config.maxViewDistance, 8, 512);
		config.youtubeMaxQuality = Math.clamp(config.youtubeMaxQuality, 144, 1080);

		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(config));
		} catch (IOException e) {
			MinecraftIptv.LOGGER.warn("Could not write {}", file, e);
		}

		return config;
	}
}
