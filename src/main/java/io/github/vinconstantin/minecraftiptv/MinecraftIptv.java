package io.github.vinconstantin.minecraftiptv;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.screen.ScreenManager;

public class MinecraftIptv implements ModInitializer {
	public static final String MOD_ID = "minecraftiptv";
	public static final Logger LOGGER = LoggerFactory.getLogger("MinecraftIPTV");

	/** Exists while a server (dedicated or integrated) is running. */
	private static volatile ScreenManager screens;

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	static ScreenManager screensOrNull() {
		return screens;
	}

	public static ScreenManager screens() {
		ScreenManager manager = screens;

		if (manager == null) {
			throw new IllegalStateException("No server is running");
		}

		return manager;
	}

	@Override
	public void onInitialize() {
		Payloads.register();
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> IptvCommand.register(dispatcher));

		ServerLifecycleEvents.SERVER_STARTING.register(server -> screens = new ScreenManager(server, ServerConfig.load()));
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (screens != null) {
				screens.close();
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> screens = null);
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (screens != null) {
				screens.tick();
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> {
			if (screens != null) {
				screens.onDisconnect(listener.player);
			}
		});

		ServerPlayNetworking.registerGlobalReceiver(Payloads.Watch.TYPE, (payload, context) -> screens().onWatch(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.Action.TYPE, (payload, context) -> screens().onAction(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.ImageRequest.TYPE, (payload, context) -> screens().onImageRequest(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.Setup.TYPE, (payload, context) -> IptvCommand.onSetup(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.Ack.TYPE, (payload, context) -> screens().onAck(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.DirectReport.TYPE, (payload, context) -> screens().onDirectReport(context.player(), payload));
	}
}
