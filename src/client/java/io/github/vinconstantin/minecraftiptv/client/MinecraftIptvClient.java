package io.github.vinconstantin.minecraftiptv.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import io.github.vinconstantin.minecraftiptv.client.gui.PlaylistScreen;
import io.github.vinconstantin.minecraftiptv.media.Natives;
import io.github.vinconstantin.minecraftiptv.net.Payloads;

public class MinecraftIptvClient implements ClientModInitializer {
	private static ClientConfig config;
	private static ClientScreens screens;
	private static boolean playlistRequested;

	public static ClientConfig config() {
		return config;
	}

	public static ClientScreens screens() {
		return screens;
	}

	/** The command alone uses the default playlist, or asks for it the first time. */
	private static boolean allowCommand(String command) {
		if (!command.strip().equals("iptv") || !ClientPlayNetworking.canSend(Payloads.Setup.TYPE)) {
			return true;
		} else if (screens.setupDefault()) {
			return false;
		} else if (screens.target(1) != null) {
			// This screen already works: the server opens its menu.
			return true;
		}

		// The chat is still open and would close the new screen as well.
		playlistRequested = true;
		return false;
	}

	@Override
	public void onInitializeClient() {
		Natives.load();
		config = ClientConfig.load();
		screens = new ClientScreens(config);

		ClientPlayNetworking.registerGlobalReceiver(Payloads.Screens.TYPE, (payload, context) -> screens.onScreens(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Status.TYPE, (payload, context) -> screens.onStatus(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Data.TYPE, (payload, context) -> screens.onData(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Progress.TYPE, (payload, context) -> screens.onProgress(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Menu.TYPE, (payload, context) -> screens.onMenu(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Image.TYPE, (payload, context) -> screens.onImage(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Tracks.TYPE, (payload, context) -> screens.onTracks(payload));
		ClientSendMessageEvents.ALLOW_COMMAND.register(MinecraftIptvClient::allowCommand);
		// Leaving a server is handled by MinecraftMixin. Closing the game can take a while afterwards.
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> screens.clear());

		SettingsShortcut shortcut = new SettingsShortcut();
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			shortcut.tick(client, config);

			if (playlistRequested) {
				playlistRequested = false;
				client.gui.setScreen(new PlaylistScreen(null, screens::setupDefault));
			}

			screens.tick(client);
		});

		ScreenRenderer renderer = new ScreenRenderer(screens, config);
		LevelExtractionEvents.END_EXTRACTION.register(renderer::extract);
		LevelRenderEvents.COLLECT_SUBMITS.register(renderer::submit);
	}
}
