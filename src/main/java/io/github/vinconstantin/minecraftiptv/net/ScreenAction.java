package io.github.vinconstantin.minecraftiptv.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** What a player can do by clicking on a screen. The comment tells what the value of the packet means. */
public enum ScreenAction {
	OPEN_MENU,
	CLOSE_MENU,
	/** Row number. */
	MENU_ROW,
	MENU_BACK,
	/** -1 or 1. */
	MENU_PAGE,
	/** Uses the text of the packet. */
	MENU_SEARCH,
	/** 1 to play, 0 to pause. */
	SET_PLAYING,
	/** Position in seconds. */
	SEEK,
	/** -1 or 1. */
	STEP;

	static final StreamCodec<ByteBuf, ScreenAction> CODEC =
			ByteBufCodecs.VAR_INT.map(i -> values()[Math.floorMod(i, values().length)], ScreenAction::ordinal);
}
