package io.github.vinconstantin.minecraftiptv.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.KeyMapping;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.client.gui.IptvOptionsScreen;
import io.github.vinconstantin.minecraftiptv.media.Natives;
import io.github.vinconstantin.minecraftiptv.net.Payloads;

public class MinecraftIptvClient implements ClientModInitializer {
	private static ClientConfig config;
	private static ClientScreens screens;

	public static ClientConfig config() {
		return config;
	}

	public static ClientScreens screens() {
		return screens;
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
		ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> client.execute(screens::clear));

		KeyMapping settingsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.minecraftiptv.settings",
				InputConstants.KEY_K, KeyMapping.Category.register(MinecraftIptv.id("main"))));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (settingsKey.consumeClick()) {
				client.gui.setScreen(new IptvOptionsScreen(client.gui.screen()));
			}

			screens.tick(client);
		});

		ScreenRenderer renderer = new ScreenRenderer(screens, config);
		LevelExtractionEvents.END_EXTRACTION.register(renderer::extract);
		LevelRenderEvents.COLLECT_SUBMITS.register(renderer::submit);
	}
}
