package io.github.vinconstantin.minecraftiptv.client;

import net.minecraft.resources.Identifier;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;

/** The icons of the menu, side by side in one white texture. The order is the one of the file. */
enum Icon {
	HOME,
	LIVE,
	MOVIES,
	SERIES,
	SEARCH,
	CLOSE,
	BACK,
	MENU,
	PLAY,
	PAUSE,
	PREVIOUS,
	NEXT,
	UP,
	DOWN,
	LANGUAGE,
	CHECK,
	SPEAKER,
	MUTED,
	YOUTUBE;

	static final Identifier TEXTURE = MinecraftIptv.id("textures/gui/icons.png");

	float left() {
		return (float) ordinal() / values().length;
	}

	float right() {
		return (float) (ordinal() + 1) / values().length;
	}
}
