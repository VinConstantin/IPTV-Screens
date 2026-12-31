package io.github.vinconstantin.minecraftiptv.relay;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * The languages of a movie or an episode.
 *
 * @param audio selected audio track, or -1 without sound
 * @param subtitle selected subtitles, or -1
 */
public record MediaTracks(List<Track> audios, List<Track> subtitles, int audio, int subtitle) {
	private static final int MAX_TRACKS = 100;
	private static final int MAX_TITLE = 60;
	public static final MediaTracks NONE = new MediaTracks(List.of(), List.of(), -1, -1);

	/**
	 * @param language ISO 639-2 code, or empty when unknown
	 * @param title given by whoever made the file, often empty
	 */
	public record Track(String language, String title) {
		static final StreamCodec<ByteBuf, Track> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, Track::language,
				ByteBufCodecs.STRING_UTF8, Track::title,
				Track::new
		);

		public Track {
			language = language.length() > 8 || language.equals("und") ? "" : language;
			title = title.length() > MAX_TITLE ? title.substring(0, MAX_TITLE) : title;
		}
	}

	/** What the players want to hear or read. Also applies to the next videos, which can have other tracks. */
	public record Choice(String language, String title, int index) {
		public static final Codec<Choice> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.STRING.fieldOf("language").forGetter(Choice::language),
				Codec.STRING.optionalFieldOf("title", "").forGetter(Choice::title),
				Codec.INT.fieldOf("index").forGetter(Choice::index)
		).apply(i, Choice::new));

		public static final StreamCodec<ByteBuf, Choice> STREAM_CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, Choice::language,
				ByteBufCodecs.STRING_UTF8, Choice::title,
				ByteBufCodecs.VAR_INT, Choice::index,
				Choice::new
		);

		public static Choice of(List<Track> tracks, int index) {
			Track track = tracks.get(index);
			return new Choice(track.language, track.title, index);
		}

		/** The closest track, or -1 when none has this language. */
		public int find(List<Track> tracks) {
			int best = -1;
			int bestScore = 0;

			for (int i = 0; i < tracks.size(); i++) {
				Track track = tracks.get(i);

				if (track.language.equals(language)) {
					int score = 1 + (track.title.equals(title) ? 2 : 0) + (i == index ? 1 : 0);

					if (score > bestScore) {
						best = i;
						bestScore = score;
					}
				}
			}

			return best;
		}
	}

	public static final StreamCodec<ByteBuf, MediaTracks> CODEC = StreamCodec.composite(
			Track.CODEC.apply(ByteBufCodecs.list(MAX_TRACKS)), MediaTracks::audios,
			Track.CODEC.apply(ByteBufCodecs.list(MAX_TRACKS)), MediaTracks::subtitles,
			ByteBufCodecs.VAR_INT, MediaTracks::audio,
			ByteBufCodecs.VAR_INT, MediaTracks::subtitle,
			MediaTracks::new
	);
}
