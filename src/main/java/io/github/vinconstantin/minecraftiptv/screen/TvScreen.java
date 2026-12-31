package io.github.vinconstantin.minecraftiptv.screen;

import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;

import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;

/**
 * A configured screen, as saved in the world. Contains credentials: never send it to clients.
 *
 * @param media what was selected, if anything
 * @param playing false while paused
 * @param position for movies and episodes, where to continue, in seconds
 */
public record TvScreen(UUID id, ScreenArea area, PlaylistSource source, int maxConnections, Optional<MediaItem> media, boolean playing,
		double position) {
	public static final Codec<TvScreen> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(TvScreen::id),
			ScreenArea.CODEC.fieldOf("area").forGetter(TvScreen::area),
			PlaylistSource.CODEC.fieldOf("source").forGetter(TvScreen::source),
			Codec.INT.optionalFieldOf("max_connections", 0).forGetter(TvScreen::maxConnections),
			MediaItem.CODEC.optionalFieldOf("media").forGetter(TvScreen::media),
			Codec.BOOL.optionalFieldOf("playing", false).forGetter(TvScreen::playing),
			Codec.DOUBLE.optionalFieldOf("position", 0.0).forGetter(TvScreen::position)
	).apply(i, TvScreen::new));

	public boolean isPlaying() {
		return playing && media.isPresent();
	}

	public TvScreen withMedia(Optional<MediaItem> media) {
		return new TvScreen(id, area, source, maxConnections, media, media.isPresent(), 0);
	}

	public TvScreen withPlaying(boolean playing) {
		return new TvScreen(id, area, source, maxConnections, media, playing, position);
	}

	public TvScreen withPosition(double position) {
		return new TvScreen(id, area, source, maxConnections, media, playing, position);
	}
}
