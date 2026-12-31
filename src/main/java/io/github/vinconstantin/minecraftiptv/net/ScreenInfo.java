package io.github.vinconstantin.minecraftiptv.net;

import java.util.UUID;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;

/**
 * What clients know about a screen. Deliberately excludes the playlist and its credentials.
 *
 * @param session changes whenever the screen starts receiving something else
 * @param title empty when nothing is selected
 * @param live false for movies and episodes, which have a position
 */
public record ScreenInfo(UUID id, ScreenArea area, int session, String title, boolean live, boolean playing) {
	public static final StreamCodec<ByteBuf, ScreenInfo> STREAM_CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, ScreenInfo::id,
			ScreenArea.STREAM_CODEC, ScreenInfo::area,
			ByteBufCodecs.VAR_INT, ScreenInfo::session,
			ByteBufCodecs.STRING_UTF8, ScreenInfo::title,
			ByteBufCodecs.BOOL, ScreenInfo::live,
			ByteBufCodecs.BOOL, ScreenInfo::playing,
			ScreenInfo::new
	);

	public boolean hasMedia() {
		return !title.isEmpty();
	}
}
