package io.github.vinconstantin.minecraftiptv.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** What a player can do by clicking on a screen. The comment tells what the value of the packet means. */
public enum ScreenAction {
	OPEN_MENU,
	CLOSE_MENU,
	/** Position among the visible entries. */
	MENU_ENTRY,
	MENU_BACK,
	/** Number of a {@link io.github.vinconstantin.minecraftiptv.menu.MenuView.Tab}. */
	MENU_TAB,
	/** Lines to go down, or up when negative. */
	MENU_SCROLL,
	/** Uses the text of the packet. */
	MENU_SEARCH,
	/** 1 to play, 0 to pause. */
	SET_PLAYING,
	/** Position in seconds. */
	SEEK,
	/** -1 or 1. */
	STEP,
	/** Number of the track. */
	SET_AUDIO,
	/** Number of the track, or -1 for none. */
	SET_SUBTITLES;

	static final StreamCodec<ByteBuf, ScreenAction> CODEC =
			ByteBufCodecs.VAR_INT.map(i -> values()[Math.floorMod(i, values().length)], ScreenAction::ordinal);
}
