package io.github.vinconstantin.minecraftiptv.playlist;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads M3U playlists, telling channels, movies and episodes apart by their URL and name. */
final class M3uParser {
	private static final Pattern GROUP = Pattern.compile("group-title=\"([^\"]*)\"");
	private static final Pattern LOGO = Pattern.compile("tvg-logo=\"(https?://[^\"]*)\"", Pattern.CASE_INSENSITIVE);
	private static final Pattern EPISODE = Pattern.compile("^(.*?)[\\s._-]*\\bS(\\d{1,3})\\s*[._-]?\\s*E(\\d{1,4})\\b.*", Pattern.CASE_INSENSITIVE);
	private static final Pattern VIDEO_FILE = Pattern.compile(".*\\.(mkv|mp4|m4v|avi|mov|mpg|mpeg|wmv|flv|webm)$");
	private static final int MAX_ITEMS = 500_000;

	/** @param seasons episodes by show id */
	record Result(List<MediaItem> live, List<MediaItem> movies, List<MediaItem> series, Map<String, List<Season>> seasons) {
	}

	private final List<MediaItem> live = new ArrayList<>();
	private final List<MediaItem> movies = new ArrayList<>();
	private final Map<String, MediaItem> series = new LinkedHashMap<>();
	private final Map<String, TreeMap<Integer, List<MediaItem>>> seasons = new LinkedHashMap<>();
	private int count;

	private M3uParser() {
	}

	static Result parse(BufferedReader reader, String playlistUrl) throws IOException {
		return new M3uParser().read(reader, playlistUrl);
	}

	private Result read(BufferedReader reader, String playlistUrl) throws IOException {
		URI base = URI.create(playlistUrl);
		String name = "";
		String category = "";
		String logo = "";
		String line;

		while ((line = reader.readLine()) != null && count < MAX_ITEMS) {
			line = line.strip();

			if (line.startsWith("\uFEFF")) {
				line = line.substring(1);
			}

			if (line.startsWith("#EXT-X-")) {
				// Not a channel list but an HLS stream: the URL itself is the only channel.
				return new Result(List.of(new MediaItem(MediaKind.LIVE, "1", "Live", "", "", playlistUrl, "")), List.of(), List.of(), Map.of());
			} else if (line.startsWith("#EXTINF:")) {
				name = nameOf(line);
				Matcher group = GROUP.matcher(line);
				category = group.find() ? group.group(1).strip() : "";
				Matcher image = LOGO.matcher(line);
				logo = image.find() ? image.group(1).strip() : "";
			} else if (line.startsWith("#EXTGRP:")) {
				category = line.substring("#EXTGRP:".length()).strip();
			} else if (!line.isEmpty() && !line.startsWith("#")) {
				try {
					URI url = base.resolve(line);

					if ("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme())) {
						add(name, category, url, logo);
					}
				} catch (IllegalArgumentException e) {
					// Skip entries whose URL is malformed.
				}

				name = "";
				category = "";
				logo = "";
			}
		}

		Map<String, List<Season>> allSeasons = new LinkedHashMap<>();
		seasons.forEach((id, byNumber) -> allSeasons.put(id,
				byNumber.entrySet().stream().map(entry -> new Season(entry.getKey(), entry.getValue())).toList()));
		return new Result(live, movies, List.copyOf(series.values()), allSeasons);
	}

	private void add(String givenName, String category, URI uri, String logo) {
		String id = Integer.toString(++count);
		String name = givenName.isEmpty() ? "#" + id : givenName;
		String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
		String url = uri.toString();

		if (!path.contains("/movie/") && !path.contains("/series/") && !VIDEO_FILE.matcher(path).matches()) {
			live.add(new MediaItem(MediaKind.LIVE, id, name, category, "", url, logo));
			return;
		}

		Matcher episode = EPISODE.matcher(name);

		if (path.contains("/movie/") || !episode.matches() || episode.group(1).isBlank()) {
			movies.add(new MediaItem(MediaKind.MOVIE, id, name, category, "", url, logo));
			return;
		}

		String show = episode.group(1).strip();
		String showId = Search.fold(show).replaceAll("\\s+", "_");
		series.putIfAbsent(showId, new MediaItem(MediaKind.SERIES, showId, show, category, "", "", logo));
		seasons.computeIfAbsent(showId, key -> new TreeMap<>())
				.computeIfAbsent(Integer.parseInt(episode.group(2)), key -> new ArrayList<>())
				.add(new MediaItem(MediaKind.EPISODE, id, name, show, showId, url, logo));
	}

	/** The name follows the first comma that is not inside a quoted attribute. */
	private static String nameOf(String extInf) {
		boolean quoted = false;

		for (int i = 0; i < extInf.length(); i++) {
			char c = extInf.charAt(i);

			if (c == '"') {
				quoted = !quoted;
			} else if (c == ',' && !quoted) {
				return extInf.substring(i + 1).strip();
			}
		}

		return "";
	}
}
