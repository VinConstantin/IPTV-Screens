package io.github.vinconstantin.minecraftiptv.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;

import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;

/**
 * A configured screen, as saved in the world. Contains credentials: never send it to clients.
 *
 * @param media what was selected, if anything
 * @param playing false while paused
 * @param position for movies and episodes, where to continue, in seconds
 * @param recent what was selected last, starting with the current one
 * @param audio language to prefer, if any was chosen
 * @param subtitles language to show, if any was chosen
 */
public record TvScreen(UUID id, ScreenArea area, PlaylistSource source, int maxConnections, Optional<MediaItem> media, boolean playing,
		double position, List<Recent> recent, Optional<MediaTracks.Choice> audio, Optional<MediaTracks.Choice> subtitles) {
	private static final int MAX_RECENT = 12;

	/** @param position where to continue, in seconds */
	public record Recent(MediaItem media, double position) {
		static final Codec<Recent> CODEC = RecordCodecBuilder.create(i -> i.group(
				MediaItem.CODEC.fieldOf("media").forGetter(Recent::media),
				Codec.DOUBLE.optionalFieldOf("position", 0.0).forGetter(Recent::position)
		).apply(i, Recent::new));
	}

	public static final Codec<TvScreen> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(TvScreen::id),
			ScreenArea.CODEC.fieldOf("area").forGetter(TvScreen::area),
			PlaylistSource.CODEC.fieldOf("source").forGetter(TvScreen::source),
			Codec.INT.optionalFieldOf("max_connections", 0).forGetter(TvScreen::maxConnections),
			MediaItem.CODEC.optionalFieldOf("media").forGetter(TvScreen::media),
			Codec.BOOL.optionalFieldOf("playing", false).forGetter(TvScreen::playing),
			Codec.DOUBLE.optionalFieldOf("position", 0.0).forGetter(TvScreen::position),
			Recent.CODEC.listOf().optionalFieldOf("recent", List.of()).forGetter(TvScreen::recent),
			MediaTracks.Choice.CODEC.optionalFieldOf("audio").forGetter(TvScreen::audio),
			MediaTracks.Choice.CODEC.optionalFieldOf("subtitles").forGetter(TvScreen::subtitles)
	).apply(i, TvScreen::new));

	public boolean isPlaying() {
		return playing && media.isPresent();
	}

	/** @param start where to begin, in seconds */
	public TvScreen withMedia(Optional<MediaItem> next, double start) {
		List<Recent> updated = new ArrayList<>();
		next.ifPresent(item -> updated.add(new Recent(item, start)));

		for (Recent old : recent) {
			if (next.isEmpty() || !old.media.sameAs(next.get())) {
				boolean leaving = media.isPresent() && old.media.sameAs(media.get());
				updated.add(leaving ? new Recent(old.media, position) : old);
			}
		}

		return new TvScreen(id, area, source, maxConnections, next, next.isPresent(), start,
				List.copyOf(updated.subList(0, Math.min(MAX_RECENT, updated.size()))), audio, subtitles);
	}

	public TvScreen withPlaying(boolean playing) {
		return new TvScreen(id, area, source, maxConnections, media, playing, position, recent, audio, subtitles);
	}

	public static TvScreen create(UUID id, ScreenArea area, PlaylistSource source, int maxConnections) {
		return new TvScreen(id, area, source, maxConnections, Optional.empty(), false, 0, List.of(), Optional.empty(), Optional.empty());
	}

	public TvScreen withTracks(Optional<MediaTracks.Choice> audio, Optional<MediaTracks.Choice> subtitles) {
		return new TvScreen(id, area, source, maxConnections, media, playing, position, recent, audio, subtitles);
	}

	public TvScreen withPosition(double position) {
		return new TvScreen(id, area, source, maxConnections, media, playing, position, recent, audio, subtitles);
	}
}
