package io.github.vinconstantin.minecraftiptv.playlist;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import io.github.vinconstantin.minecraftiptv.relay.Http;

/**
 * Everything one playlist offers. Channels, movies and shows are downloaded separately, the first time they are
 * needed, because a movie list alone can be tens of megabytes. Thread-safe.
 */
public final class Catalog {
	private static final long MAX_BYTES = 256L * 1024 * 1024;

	private interface Download<T> {
		T run() throws IOException;
	}

	private final PlaylistSource source;
	private final Executor executor;
	private final int maxConnections;
	private final Map<MediaKind, CompletableFuture<List<MediaItem>>> sections = new EnumMap<>(MediaKind.class);
	private final Map<String, CompletableFuture<List<Season>>> seasons = new HashMap<>();

	private Catalog(PlaylistSource source, Executor executor, int maxConnections) {
		this.source = source;
		this.executor = executor;
		this.maxConnections = maxConnections;
	}

	/** Connects to the provider and checks the account. Blocks. */
	static Catalog open(PlaylistSource source, Executor executor) throws IOException {
		if (!source.isXtream()) {
			Catalog catalog = new Catalog(source, executor, 0);
			catalog.readM3u();
			return catalog;
		}

		JsonElement account;

		try {
			account = getJson(source.apiUrl(""));
		} catch (PlaylistException e) {
			if (e.httpStatus() == 401 || e.httpStatus() == 403 || e.httpStatus() == 404) {
				// Many providers answer this way instead of explaining that the password is wrong.
				throw new PlaylistException("The IPTV server refused this account: check the address, username and password (HTTP " + e.httpStatus() + ")");
			}

			throw e;
		}

		JsonObject user = account instanceof JsonObject object && object.get("user_info") instanceof JsonObject info ? info : null;

		if (user == null || !string(user, "auth").equals("1")) {
			throw new PlaylistException("The IPTV server rejected the username or password");
		}

		String status = string(user, "status");

		if (!status.isEmpty() && !status.equalsIgnoreCase("Active")) {
			throw new PlaylistException("The IPTV account is not active (" + status + ")");
		}

		return new Catalog(source, executor, Math.max(0, integer(user, "max_connections", 0)));
	}

	private void readM3u() throws IOException {
		try (Http.Response response = Http.get(source.url());
				BufferedReader reader = new BufferedReader(new InputStreamReader(response.limitedBody(MAX_BYTES), StandardCharsets.UTF_8))) {
			M3uParser.Result result = M3uParser.parse(reader, source.url());

			if (result.live().isEmpty() && result.movies().isEmpty() && result.series().isEmpty()) {
				throw new PlaylistException("The playlist is empty");
			}

			sections.put(MediaKind.LIVE, CompletableFuture.completedFuture(result.live()));
			sections.put(MediaKind.MOVIE, CompletableFuture.completedFuture(result.movies()));
			sections.put(MediaKind.SERIES, CompletableFuture.completedFuture(result.series()));
			result.seasons().forEach((id, list) -> seasons.put(id, CompletableFuture.completedFuture(list)));
		}
	}

	/** Simultaneous streams allowed by the provider, or 0 when unknown or unlimited. */
	public int maxConnections() {
		return maxConnections;
	}

	/** All items of a kind other than {@link MediaKind#EPISODE}, in the order of the provider. */
	public synchronized CompletableFuture<List<MediaItem>> items(MediaKind kind) {
		return cached(sections, kind, () -> switch (kind) {
			case LIVE -> download("get_live_categories", "get_live_streams", kind, "stream_id");
			case MOVIE -> download("get_vod_categories", "get_vod_streams", kind, "stream_id");
			case SERIES -> download("get_series_categories", "get_series", kind, "series_id");
			case EPISODE, YOUTUBE, YOUTUBE_LIVE -> throw new IllegalArgumentException("Not a section of the playlist: " + kind);
		});
	}

	public synchronized CompletableFuture<List<Season>> seasons(String seriesId) {
		return cached(seasons, seriesId, () -> downloadSeasons(seriesId));
	}

	private <K, T> CompletableFuture<T> cached(Map<K, CompletableFuture<T>> cache, K key, Download<T> download) {
		CompletableFuture<T> existing = cache.get(key);

		// Failures are not remembered, so that trying again works.
		if (existing == null || existing.isCompletedExceptionally()) {
			existing = CompletableFuture.supplyAsync(() -> {
				try {
					return download.run();
				} catch (IOException e) {
					throw new CompletionException(e);
				}
			}, executor);
			cache.put(key, existing);
		}

		return existing;
	}

	/** Searches several kinds at once, off the calling thread. */
	public CompletableFuture<List<MediaItem>> search(Collection<MediaKind> kinds, String query) {
		CompletableFuture<List<MediaItem>> all = CompletableFuture.completedFuture(List.of());

		for (MediaKind kind : kinds) {
			all = all.thenCombine(items(kind), (left, right) -> {
				List<MediaItem> both = new ArrayList<>(left.size() + right.size());
				both.addAll(left);
				both.addAll(right);
				return both;
			});
		}

		return all.thenApplyAsync(items -> Search.find(items, query), executor);
	}

	/** Finds one item by {@code #id} or by name, off the calling thread. */
	public CompletableFuture<Optional<MediaItem>> best(MediaKind kind, String query) {
		return items(kind).thenApplyAsync(items -> Search.best(items, query.strip()), executor);
	}

	/** The item {@code offset} places after the given one, in its category or show. Channels wrap around. */
	public CompletableFuture<Optional<MediaItem>> step(MediaItem current, int offset) {
		CompletableFuture<List<MediaItem>> siblings = current.kind() == MediaKind.EPISODE
				? seasons(current.parent()).thenApply(list -> list.stream().flatMap(season -> season.episodes().stream()).toList())
				: items(current.kind()).thenApplyAsync(list -> list.stream().filter(item -> item.category().equals(current.category())).toList(), executor);

		return siblings.thenApply(list -> {
			int index = -1;

			for (int i = 0; i < list.size() && index < 0; i++) {
				if (list.get(i).id().equals(current.id())) {
					index = i;
				}
			}

			if (index < 0) {
				return list.stream().findFirst();
			}

			int next = index + offset;

			if (current.isLive()) {
				next = Math.floorMod(next, list.size());
			}

			return next >= 0 && next < list.size() ? Optional.of(list.get(next)) : Optional.empty();
		});
	}

	private List<MediaItem> download(String categoriesAction, String itemsAction, MediaKind kind, String idKey) throws IOException {
		Map<String, String> categories = new HashMap<>();
		forEachObject(source.apiUrl(categoriesAction), category ->
				categories.put(string(category, "category_id"), string(category, "category_name").strip()));

		List<MediaItem> items = new ArrayList<>();
		forEachObject(source.apiUrl(itemsAction), object -> {
			String id = string(object, idKey);

			if (!id.isEmpty()) {
				String name = string(object, "name").strip();
				String url = switch (kind) {
					case LIVE -> source.liveUrl(id);
					case MOVIE -> source.fileUrl("movie", id, string(object, "container_extension"));
					default -> "";
				};
				items.add(new MediaItem(kind, id, name.isEmpty() ? "#" + id : name,
						categories.getOrDefault(string(object, "category_id"), ""), "", url, image(object)));
			}
		});
		return List.copyOf(items);
	}

	private List<Season> downloadSeasons(String seriesId) throws IOException {
		JsonElement answer = getJson(source.apiUrl("get_series_info") + "&series_id=" + PlaylistSource.encode(seriesId));

		if (!(answer instanceof JsonObject root)) {
			throw new PlaylistException("This show has no episodes");
		}

		String show = root.get("info") instanceof JsonObject info ? string(info, "name").strip() : "";
		String poster = root.get("info") instanceof JsonObject info ? image(info) : "";
		List<JsonObject> episodes = new ArrayList<>();
		collectEpisodes(root.get("episodes"), episodes);
		TreeMap<Integer, List<MediaItem>> byNumber = new TreeMap<>();

		for (JsonObject episode : episodes) {
			String id = string(episode, "id");

			if (!id.isEmpty()) {
				int season = integer(episode, "season", 1);
				int number = integer(episode, "episode_num", 0);
				String title = string(episode, "title").strip();
				String name = title.isEmpty() ? show + " - S" + season + "E" + number : title;
				byNumber.computeIfAbsent(season, key -> new ArrayList<>()).add(new MediaItem(MediaKind.EPISODE, id, name, show, seriesId,
						source.fileUrl("series", id, string(episode, "container_extension")), poster));
			}
		}

		if (byNumber.isEmpty()) {
			throw new PlaylistException("This show has no episodes");
		}

		return byNumber.entrySet().stream().map(entry -> new Season(entry.getKey(), List.copyOf(entry.getValue()))).toList();
	}

	/** Depending on the provider this is an object of arrays or an array of arrays. */
	private static void collectEpisodes(JsonElement element, List<JsonObject> output) {
		if (element instanceof JsonArray array) {
			for (JsonElement child : array) {
				if (child instanceof JsonObject episode) {
					output.add(episode);
				} else {
					collectEpisodes(child, output);
				}
			}
		} else if (element instanceof JsonObject seasons) {
			seasons.entrySet().forEach(entry -> collectEpisodes(entry.getValue(), output));
		}
	}

	/** Reads a large JSON array one element at a time. Anything else counts as an empty list. */
	private static void forEachObject(String url, Consumer<JsonObject> consumer) throws IOException {
		try (Http.Response response = Http.get(url);
				JsonReader reader = new JsonReader(new InputStreamReader(response.limitedBody(MAX_BYTES), StandardCharsets.UTF_8))) {
			if (reader.peek() != JsonToken.BEGIN_ARRAY) {
				return;
			}

			reader.beginArray();

			while (reader.hasNext()) {
				if (JsonParser.parseReader(reader) instanceof JsonObject object) {
					consumer.accept(object);
				}
			}
		} catch (JsonParseException | IllegalStateException | IOException e) {
			throw invalid(e);
		}
	}

	private static JsonElement getJson(String url) throws IOException {
		try (Http.Response response = Http.get(url);
				InputStreamReader reader = new InputStreamReader(response.limitedBody(MAX_BYTES), StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader);
		} catch (JsonParseException | IllegalStateException | IOException e) {
			throw invalid(e);
		}
	}

	private static PlaylistException invalid(Exception e) {
		// JSON errors can quote the answer, so they are not forwarded.
		boolean malformed = !(e instanceof IOException) || e.getClass().getName().startsWith("com.google.gson");
		return malformed ? new PlaylistException("The IPTV server sent an invalid answer; is the address right?") : Http.sanitize((IOException) e);
	}

	/** Shows use another name for it than channels and movies. */
	private static String image(JsonObject object) {
		String image = string(object, "stream_icon").strip();
		image = image.isEmpty() ? string(object, "cover").strip() : image;
		return image.startsWith("http://") || image.startsWith("https://") ? image.replace(" ", "%20") : "";
	}

	private static String string(JsonObject object, String key) {
		JsonElement value = object.get(key);
		return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
	}

	private static int integer(JsonObject object, String key, int fallback) {
		try {
			return Integer.parseInt(string(object, key).strip());
		} catch (NumberFormatException e) {
			return fallback;
		}
	}
}
