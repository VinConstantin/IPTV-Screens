package io.github.vinconstantin.minecraftiptv.playlist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

public enum MediaKind {
	LIVE,
	MOVIE,
	/** Not playable itself: a container of episodes. */
	SERIES,
	EPISODE;

	public static final Codec<MediaKind> CODEC = Codec.STRING.comapFlatMap(name -> {
		try {
			return DataResult.success(valueOf(name));
		} catch (IllegalArgumentException e) {
			return DataResult.error(() -> "Unknown media kind " + name);
		}
	}, MediaKind::name);
}
