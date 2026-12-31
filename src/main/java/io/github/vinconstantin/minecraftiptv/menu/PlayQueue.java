package io.github.vinconstantin.minecraftiptv.menu;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.youtube.YouTube;

/**
 * The YouTube videos that were listed together with the one that was chosen, for the "next" and "previous" buttons.
 *
 * @param continues whether the next one starts by itself, like in a playlist
 */
public record PlayQueue(List<MediaItem> items, boolean continues) {
	public static final PlayQueue EMPTY = new PlayQueue(List.of(), false);

	public static PlayQueue of(List<YouTube.Result> results, boolean continues) {
		return new PlayQueue(results.stream().map(YouTube.Result::video).filter(Objects::nonNull).toList(), continues);
	}

	public Optional<MediaItem> step(MediaItem current, int offset) {
		for (int i = 0; i < items.size(); i++) {
			// Not its kind: it can turn out to be live.
			if (items.get(i).id().equals(current.id())) {
				int next = i + offset;
				return next >= 0 && next < items.size() ? Optional.of(items.get(next)) : Optional.empty();
			}
		}

		return Optional.empty();
	}
}
