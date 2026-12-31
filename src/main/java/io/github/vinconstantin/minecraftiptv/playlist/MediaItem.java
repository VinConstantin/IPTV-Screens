package io.github.vinconstantin.minecraftiptv.playlist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * A channel, a movie, a TV show, an episode or a YouTube video.
 *
 * @param category name of the category, or of the show for an episode
 * @param parent for an episode, the id of its show
 * @param url usually embeds the account credentials, so it must never be sent to clients
 * @param image address of a poster or logo, or empty
 */
public record MediaItem(MediaKind kind, String id, String name, String category, String parent, String url, String image) {
	public static final Codec<MediaItem> CODEC = RecordCodecBuilder.create(i -> i.group(
			MediaKind.CODEC.fieldOf("kind").forGetter(MediaItem::kind),
			Codec.STRING.fieldOf("id").forGetter(MediaItem::id),
			Codec.STRING.fieldOf("name").forGetter(MediaItem::name),
			Codec.STRING.fieldOf("category").forGetter(MediaItem::category),
			Codec.STRING.optionalFieldOf("parent", "").forGetter(MediaItem::parent),
			Codec.STRING.fieldOf("url").forGetter(MediaItem::url),
			Codec.STRING.optionalFieldOf("image", "").forGetter(MediaItem::image)
	).apply(i, MediaItem::new));

	public boolean isLive() {
		return kind == MediaKind.LIVE || kind == MediaKind.YOUTUBE_LIVE;
	}

	/** Whether both are the same thing, even if the playlist changed its name or address. */
	public boolean sameAs(MediaItem other) {
		return kind == other.kind && id.equals(other.id);
	}

	@Override
	public String toString() {
		return kind + "[" + id + ", " + name + "]";
	}
}
