package io.github.vinconstantin.minecraftiptv.playlist;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Text search that ignores case and accents. */
public final class Search {
	private record Match(MediaItem item, int rank) {
	}

	private Search() {
	}

	/** Best matches first: exact name, then prefix, then every word somewhere in the name, then in the category. */
	public static List<MediaItem> find(List<MediaItem> items, String query) {
		String needle = fold(query.strip());
		String[] words = needle.split("\\s+");
		List<Match> matches = new ArrayList<>();

		for (MediaItem item : items) {
			int rank = rank(item, needle, words);

			if (rank < 4) {
				matches.add(new Match(item, rank));
			}
		}

		matches.sort(Comparator.comparingInt(Match::rank));
		return matches.stream().map(Match::item).toList();
	}

	/** Finds an item by {@code #id} or by name. */
	public static Optional<MediaItem> best(List<MediaItem> items, String query) {
		if (query.startsWith("#")) {
			Optional<MediaItem> byId = items.stream().filter(item -> item.id().equals(query.substring(1))).findFirst();

			if (byId.isPresent()) {
				return byId;
			}
		}

		return find(items, query).stream().findFirst();
	}

	private static int rank(MediaItem item, String needle, String[] words) {
		String name = fold(item.name());

		if (name.equals(needle)) {
			return 0;
		} else if (name.startsWith(needle)) {
			return 1;
		} else if (containsAll(name, words)) {
			return 2;
		}

		return containsAll(fold(item.category()), words) ? 3 : 4;
	}

	private static boolean containsAll(String text, String[] words) {
		for (String word : words) {
			if (!text.contains(word)) {
				return false;
			}
		}

		return true;
	}

	static String fold(String text) {
		String lower = text.toLowerCase(Locale.ROOT);

		for (int i = 0; i < lower.length(); i++) {
			if (lower.charAt(i) > 127) {
				return Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
			}
		}

		return lower;
	}
}
