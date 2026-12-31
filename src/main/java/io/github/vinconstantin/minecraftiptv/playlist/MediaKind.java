package io.github.vinconstantin.minecraftiptv.playlist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

public enum MediaKind {
	LIVE,
	MOVIE,
	/** Not playable itself: a container of episodes. */
	SERIES,
	EPISODE,
	/** A YouTube video, found without the playlist. */
	YOUTUBE,
	YOUTUBE_LIVE;

	public static final Codec<MediaKind> CODEC = Codec.STRING.comapFlatMap(name -> {
		try {
			return DataResult.success(valueOf(name));
		} catch (IllegalArgumentException e) {
			return DataResult.error(() -> "Unknown media kind " + name);
		}
	}, MediaKind::name);

	public boolean isYouTube() {
		return this == YOUTUBE || this == YOUTUBE_LIVE;
	}
}
