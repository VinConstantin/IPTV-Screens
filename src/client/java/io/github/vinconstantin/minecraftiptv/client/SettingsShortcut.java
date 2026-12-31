package io.github.vinconstantin.minecraftiptv.client;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import io.github.vinconstantin.minecraftiptv.client.gui.IptvOptionsScreen;

/**
 * Opens the settings when some keys are held together. The game only knows shortcuts of one key, and here one of them
 * can be the key that opens the chat.
 */
public final class SettingsShortcut {
	public static final int MAX_KEYS = 3;
	static final List<String> DEFAULT = List.of("key.keyboard.t", "key.keyboard.v");
	/** Longer than two keys overlap when typing fast. */
	private static final int HOLD_TICKS = 8;

	private int held;

	public static List<InputConstants.Key> keys(ClientConfig config) {
		return config.settingsKeys.stream().map(InputConstants::getKey).toList();
	}

	public static Component describe(List<InputConstants.Key> keys) {
		MutableComponent text = Component.empty();

		for (int i = 0; i < keys.size(); i++) {
			text.append(i == 0 ? "" : " + ").append(keys.get(i).getDisplayName());
		}

		return text;
	}

	void tick(Minecraft minecraft, ClientConfig config) {
		List<InputConstants.Key> keys = keys(config);
		Screen screen = minecraft.gui.screen();
		boolean inChat = screen instanceof ChatScreen;

		if (!minecraft.isWindowActive() || !keys.stream().allMatch(key -> InputConstants.isKeyDown(key.getValue()))) {
			held = 0;
			return;
		}

		// Holding a single key in the chat is just typing. Other screens keep their keys, and opening happens once.
		if (minecraft.level == null || screen != null && !(inChat && keys.size() > 1)) {
			held = HOLD_TICKS;
			return;
		}

		if (++held == HOLD_TICKS) {
			minecraft.gui.setScreen(new IptvOptionsScreen(null));

			if (inChat) {
				// It only contains the repeated keys.
				minecraft.gui.hud.getChat().discardDraft();
			}
		}
	}
}
