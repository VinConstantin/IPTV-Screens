package io.github.vinconstantin.minecraftiptv.youtube;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.MediaKind;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;
import io.github.vinconstantin.minecraftiptv.relay.LiveSource;
import io.github.vinconstantin.minecraftiptv.relay.MediaFiles;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks.Track;

/** Finds YouTube videos, and the files behind them. Can be used from any thread. */
public final class YouTube {
	private static final String SITE = "https://www.youtube.com/";
	private static final int MAX_RESULTS = 48;
	/** YouTube slows down whoever asks for a whole file at once. */
	private static final int PIECE_SIZE = 4 * 1024 * 1024;
	private static final long LISTING_AGE_NANOS = TimeUnit.MINUTES.toNanos(15);
	/** The addresses of the files work for six hours. */
	private static final long DETAILS_AGE_NANOS = TimeUnit.HOURS.toNanos(3);
	/** After a failure, more recent addresses are not looked for again: they would have to wait again. */
	private static final long MIN_DETAILS_AGE_NANOS = TimeUnit.SECONDS.toNanos(20);
	private static final long FAILED_DETAILS_AGE_NANOS = TimeUnit.SECONDS.toNanos(45);
	private static final long MAX_WAIT_SECONDS = 60;
	private static final Pattern VIDEO_ID = Pattern.compile("[\\w-]{11}");
	private static final Pattern LIST_ID = Pattern.compile("[\\w-]{13,64}");
	private static final Pattern VIDEO_LINK = Pattern.compile(
			"(?:https?://)?(?:(?:www\\.|m\\.|music\\.)?youtube\\.com/(?:watch\\?(?:[^\\s#]*&)?v=|shorts/|live/|embed/)|youtu\\.be/)([\\w-]{11})(?:[?&#/]\\S*)?");
	private static final Pattern LIST_LINK = Pattern.compile("(?:https?://)?(?:www\\.|m\\.|music\\.)?youtube\\.com/playlist\\?(?:\\S*&)?list=([\\w-]{13,64})(?:[&#]\\S*)?");
	private static final Pattern CHANNEL_LINK = Pattern.compile("(?:https?://)?(?:www\\.|m\\.)?youtube\\.com/(channel/UC[\\w-]{22}|@[\\w.-]{3,60})(?:[/?#]\\S*)?");

	/** Runs yt-dlp. Every method blocks. */
	public interface Backend {
		boolean isReady();

		void install(IntConsumer percent) throws IOException;

		/** Returns whether trying again after a failure makes sense. */
		boolean update() throws IOException;

		String run(List<String> arguments) throws IOException;

		/** Reads a small page. */
		String fetch(String url) throws IOException;
	}

	/**
	 * Something that was found.
	 *
	 * @param video null for a channel or a playlist
	 * @param listing for a channel or a playlist, what to {@link #browse}
	 * @param seconds duration of the video, or 0
	 */
	public record Result(MediaItem video, String listing, String name, String image, int seconds) {
		public boolean isChannel() {
			return listing.startsWith("channel/");
		}

		public boolean isPlaylist() {
			return listing.startsWith("playlist?");
		}
	}

	/** What was thought to be a video is a livestream. */
	public static final class LiveNowException extends PlaylistException {
		private LiveNowException() {
			super("This video is live now");
		}
	}

	/** The subjects of the first page. The name is also the one of the translation. */
	public enum Topic {
		MUSIC("music", false),
		GAMING("gaming", false),
		MINECRAFT("minecraft", false),
		NEWS("news", true),
		SPORTS("sports highlights", false),
		TRAILERS("official movie trailer", false),
		COMEDY("comedy", false),
		SCIENCE("science documentary", false),
		COOKING("cooking recipe", false),
		ANIMALS("animals nature", false),
		KIDS("cartoons for kids", false),
		RELAXING("relaxing music live", true);

		private final String query;
		private final boolean live;

		Topic(String query, boolean live) {
			this.query = query;
			this.live = live;
		}
	}

	/**
	 * @param liveUrl where to watch it live, or empty
	 * @param availableAt the site refuses to send the files before this time, in seconds since 1970
	 */
	private record Details(MediaItem item, String liveUrl, MediaFiles files, long availableAt) {
	}

	private record Cached<T>(CompletableFuture<T> future, long createdAt) {
	}

	private final Executor executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("iptv-youtube-", 0).factory());
	private final Map<String, Cached<List<Result>>> listings = new LinkedHashMap<>();
	private final Map<String, Cached<Details>> details = new LinkedHashMap<>();
	private final IntSupplier maxQuality;
	private volatile Backend backend;
	private CompletableFuture<Void> installation;
	private volatile int installed;

	/** @param maxQuality lines of the best picture to use, such as 1080 */
	public YouTube(Path folder, IntSupplier maxQuality) {
		this.backend = YouTubeTools.in(folder);
		this.maxQuality = maxQuality;
	}

	/** For tests, which cannot depend on YouTube. */
	public void setBackend(Backend backend) {
		this.backend = backend;
	}

	// ---- Setup ----

	/** Whether everything that is needed was downloaded. */
	public boolean isReady() {
		return backend.isReady();
	}

	/** Downloads what is needed, once, even when several players ask for it. */
	public synchronized CompletableFuture<Void> install() {
		if (installation == null || installation.isDone()) {
			installed = 0;
			installation = async(() -> {
				backend.install(percent -> installed = percent);
				return null;
			});
		}

		return installation;
	}

	public synchronized boolean isInstalling() {
		return installation != null && !installation.isDone();
	}

	/** Why the last installation failed, or null. */
	public synchronized Throwable installationProblem() {
		return installation != null && installation.isCompletedExceptionally() ? installation.exceptionNow() : null;
	}

	/** Progress of the installation, in percent. */
	public int installed() {
		return installed;
	}

	private interface Task<T> {
		T run() throws IOException;
	}

	private <T> CompletableFuture<T> async(Task<T> task) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return task.run();
			} catch (IOException e) {
				throw new CompletionException(e);
			}
		}, executor);
	}

	private <T> CompletableFuture<T> cached(Map<String, Cached<T>> cache, String key, long maxAge, Task<T> task) {
		// A screen tries again by itself, and asking too often makes YouTube refuse for longer.
		long failureAge = (Object) cache == details ? FAILED_DETAILS_AGE_NANOS : 0;

		synchronized (cache) {
			long now = System.nanoTime();
			cache.values().removeIf(old -> now - old.createdAt > (old.future.isCompletedExceptionally() ? failureAge : maxAge));
			Cached<T> existing = cache.get(key);

			if (existing == null) {
				if (cache.size() >= 100) {
					cache.remove(cache.keySet().iterator().next());
				}

				existing = new Cached<>(async(task), now);
				cache.put(key, existing);
			}

			return existing.future;
		}
	}

	// ---- Browsing ----

	/** Videos, channels and playlists. The text can also be a link to one of them. */
	public CompletableFuture<List<Result>> search(String text) {
		String query = text.strip();
		Matcher video = VIDEO_LINK.matcher(query);
		Matcher list = LIST_LINK.matcher(query);
		Matcher channel = CHANNEL_LINK.matcher(query);

		if (video.matches()) {
			return cached(listings, "video " + video.group(1), LISTING_AGE_NANOS, () -> List.of(describe(video.group(1))));
		} else if (list.matches()) {
			return browse("playlist?list=" + list.group(1));
		} else if (channel.matches()) {
			return browse(channel.group(1) + "/videos");
		}

		return listing("results?search_query=" + encode(query));
	}

	/** The site gives the title of a video to anybody, unlike the video itself. */
	private Result describe(String id) throws IOException {
		String name = "YouTube - " + id;
		String channel = "";

		try {
			JsonObject answer = json(backend.fetch(SITE + "oembed?format=json&url=" + encode(SITE + "watch?v=" + id)));
			name = string(answer, "title").isBlank() ? name : string(answer, "title");
			channel = string(answer, "author_name");
		} catch (PlaylistException e) {
			if (e.httpStatus() == 400 || e.httpStatus() == 404) {
				throw new PlaylistException("YouTube: Video unavailable");
			} else if (e.httpStatus() != 401 && e.httpStatus() != 403) {
				throw e;
			}

			// Its author does not want it on other sites, which includes the title. It may still play.
		}

		// Whether it is live is only known once somebody opens it.
		MediaItem video = video(id, name, channel, false);
		return new Result(video, "", name, video.image(), 0);
	}

	/** Whether the text is a link to a playlist, whose videos follow each other. */
	public static boolean isPlaylist(String text) {
		String query = text.strip();
		return !VIDEO_LINK.matcher(query).matches() && LIST_LINK.matcher(query).matches();
	}

	public CompletableFuture<List<Result>> topic(Topic topic) {
		// Filters of the site: live now, or videos of this week.
		return listing("results?search_query=" + encode(topic.query) + "&sp=" + (topic.live ? "EgJAAQ%253D%253D" : "EgQIAxAB"));
	}

	/** @param listing from a {@link Result} */
	public CompletableFuture<List<Result>> browse(String listing) {
		return listing(listing);
	}

	private CompletableFuture<List<Result>> listing(String path) {
		return cached(listings, path, LISTING_AGE_NANOS,
				() -> parseListing(run(List.of("--flat-playlist", "-I", "1:" + MAX_RESULTS, "-J", SITE + path))));
	}

	private static String encode(String text) {
		return URLEncoder.encode(text, StandardCharsets.UTF_8);
	}

	/** Tries again with a newer version of yt-dlp, if there is one. */
	private JsonObject run(List<String> arguments) throws IOException {
		try {
			return json(backend.run(arguments));
		} catch (PlaylistException e) {
			if (!backend.isReady() || !backend.update()) {
				throw e;
			}

			return json(backend.run(arguments));
		}
	}

	private static JsonObject json(String text) throws PlaylistException {
		try {
			if (JsonParser.parseString(text) instanceof JsonObject object) {
				return object;
			}
		} catch (JsonParseException e) {
			// Reported below.
		}

		throw new PlaylistException("YouTube sent an unknown answer");
	}

	static List<Result> parseListing(JsonObject page) {
		List<Result> results = new ArrayList<>();
		String owner = string(page, "channel");

		for (JsonElement element : array(page, "entries")) {
			if (!(element instanceof JsonObject entry)) {
				continue;
			}

			String id = string(entry, "id");
			String name = string(entry, "title");
			String status = string(entry, "live_status");

			if (name.isEmpty() || name.equals("[Private video]") || name.equals("[Deleted video]") || status.equals("is_upcoming")) {
				continue;
			}

			String channel = string(entry, "channel");

			if (VIDEO_ID.matcher(id).matches()) {
				MediaItem video = video(id, name, channel.isEmpty() ? owner : channel, status.equals("is_live"));
				results.add(new Result(video, "", name, video.image(), (int) number(entry, "duration")));
			} else if (id.startsWith("UC") && id.length() == 24 && LIST_ID.matcher(id).matches()) {
				results.add(new Result(null, "channel/" + id + "/videos", name, thumbnail(entry), 0));
			} else if (LIST_ID.matcher(id).matches()) {
				results.add(new Result(null, "playlist?list=" + id, name, thumbnail(entry), 0));
			}
		}

		return List.copyOf(results);
	}

	private static MediaItem video(String id, String name, String channel, boolean live) {
		return new MediaItem(live ? MediaKind.YOUTUBE_LIVE : MediaKind.YOUTUBE, id, name, channel, "", SITE + "watch?v=" + id,
				"https://i.ytimg.com/vi/" + id + "/mqdefault.jpg");
	}

	private static String thumbnail(JsonObject entry) {
		JsonArray thumbnails = array(entry, "thumbnails");
		String url = thumbnails.isEmpty() || !(thumbnails.get(thumbnails.size() - 1) instanceof JsonObject last) ? "" : string(last, "url");
		return url.startsWith("//") ? "https:" + url : url;
	}

	// ---- Watching ----

	private CompletableFuture<Details> details(String id) {
		if (!VIDEO_ID.matcher(id).matches()) {
			return CompletableFuture.failedFuture(new PlaylistException("This is not a YouTube video"));
		}

		int quality = maxQuality.getAsInt();
		return cached(details, id + " " + quality, DETAILS_AGE_NANOS, () -> parseDetails(run(List.of("--no-playlist", "-J", SITE + "watch?v=" + id)), quality));
	}

	private Details await(String id, boolean again) throws IOException {
		if (again) {
			synchronized (details) {
				details.entrySet().removeIf(old -> old.getKey().startsWith(id + " ") && old.getValue().future.isDone()
						&& !old.getValue().future.isCompletedExceptionally() && System.nanoTime() - old.getValue().createdAt > MIN_DETAILS_AGE_NANOS);
			}
		}

		try {
			Details found = details(id).join();
			long wait = found.availableAt * 1000 - System.currentTimeMillis();

			if (wait > 0) {
				Thread.sleep(Math.min(wait, MAX_WAIT_SECONDS * 1000));
			}

			return found;
		} catch (CompletionException e) {
			throw e.getCause() instanceof IOException problem ? problem : new IOException(e.getCause());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new PlaylistException("Closed");
		}
	}

	/** @param item a video that is not live */
	public MediaFiles.Locator files(MediaItem item) {
		return new MediaFiles.Locator() {
			private boolean again;

			@Override
			public MediaFiles locate() throws IOException {
				Details found = await(item.id(), again);
				again = true;

				if (!found.liveUrl.isEmpty()) {
					throw new LiveNowException();
				} else if (found.files == null) {
					throw new PlaylistException("This video has no compatible format");
				}

				return found.files;
			}
		};
	}

	public LiveSource.Address live(MediaItem item) {
		return new LiveSource.Address() {
			private boolean again;

			@Override
			public String get() throws IOException {
				Details found = await(item.id(), again);
				again = true;

				if (found.liveUrl.isEmpty()) {
					throw new PlaylistException("This livestream has ended");
				}

				return found.liveUrl;
			}
		};
	}

	private static Details parseDetails(JsonObject video, int maxQuality) {
		boolean live = string(video, "live_status").equals("is_live");
		MediaItem item = video(string(video, "id"), string(video, "title"), string(video, "channel"), live);
		List<JsonObject> formats = new ArrayList<>();
		array(video, "formats").forEach(element -> {
			if (element instanceof JsonObject format && !string(format, "url").isEmpty() && !bool(format, "has_drm")) {
				formats.add(format);
			}
		});

		long availableAt = (long) formats.stream().filter(format -> string(format, "vcodec").startsWith("avc1") || string(format, "acodec").startsWith("mp4a"))
				.mapToDouble(format -> number(format, "available_at")).max().orElse(0);

		if (live) {
			Optional<JsonObject> stream = best(formats, maxQuality, format -> string(format, "protocol").startsWith("m3u8") && hasAudio(format));
			return new Details(item, stream.map(format -> string(format, "url")).orElse(""), null,
					stream.map(format -> (long) number(format, "available_at")).orElse(0L));
		}

		return new Details(item, "", files(video, formats, maxQuality).orElse(null), availableAt);
	}

	private static Optional<MediaFiles> files(JsonObject video, List<JsonObject> formats, int maxQuality) {
		List<JsonObject> direct = formats.stream().filter(format -> string(format, "protocol").equals("https")).toList();
		List<MediaFiles.Part> audios = audios(direct);
		Optional<JsonObject> picture = audios.isEmpty() ? Optional.empty() : best(direct, maxQuality, format -> !hasAudio(format));

		if (picture.isPresent()) {
			return Optional.of(new MediaFiles(string(picture.get(), "url"), audios, subtitles(video), PIECE_SIZE));
		}

		return best(direct, maxQuality, YouTube::hasAudio).map(format -> new MediaFiles(string(format, "url"), List.of(), subtitles(video), PIECE_SIZE));
	}

	/** The best picture that every player can decode. */
	private static Optional<JsonObject> best(List<JsonObject> formats, int maxQuality, Predicate<JsonObject> condition) {
		return formats.stream().filter(format -> string(format, "vcodec").startsWith("avc1") && lines(format) <= maxQuality).filter(condition)
				.max(Comparator.comparingInt(YouTube::lines).thenComparingDouble(format -> number(format, "tbr")));
	}

	/** Also right for vertical videos. */
	private static int lines(JsonObject format) {
		int width = (int) number(format, "width");
		int height = (int) number(format, "height");
		return width > 0 ? Math.min(width, height) : height;
	}

	private static boolean hasAudio(JsonObject format) {
		String codec = string(format, "acodec");
		return !codec.isEmpty() && !codec.equals("none");
	}

	/** The best sound of each language, starting with the original one. */
	private static List<MediaFiles.Part> audios(List<JsonObject> formats) {
		Map<String, JsonObject> languages = new LinkedHashMap<>();

		for (JsonObject format : formats) {
			// The ones called "drc" have their loud parts lowered.
			if (string(format, "acodec").startsWith("mp4a") && string(format, "vcodec").equals("none") && !string(format, "format_id").contains("drc")) {
				languages.merge(string(format, "language"), format, (left, right) -> number(left, "tbr") >= number(right, "tbr") ? left : right);
			}
		}

		return parts(languages.values().stream().sorted(Comparator.comparingDouble((JsonObject format) -> number(format, "language_preference")).reversed())
				.limit(50).map(format -> new Named(string(format, "url"), string(format, "language"), string(format, "language"))).toList());
	}

	/** Only the ones that somebody wrote: the automatic ones would repeat every line. */
	private static List<MediaFiles.Part> subtitles(JsonObject video) {
		List<Named> parts = new ArrayList<>();

		if (video.get("subtitles") instanceof JsonObject languages) {
			for (Map.Entry<String, JsonElement> language : languages.entrySet()) {
				if (language.getKey().equals("live_chat") || parts.size() >= 100 || !(language.getValue() instanceof JsonArray variants)) {
					continue;
				}

				for (JsonElement element : variants) {
					if (element instanceof JsonObject variant && string(variant, "ext").equals("vtt")) {
						parts.add(new Named(string(variant, "url"), language.getKey(), string(variant, "name")));
						break;
					}
				}
			}
		}

		return parts(parts);
	}

	/** The region of a language only matters when there are several of them. */
	private static List<MediaFiles.Part> parts(List<Named> all) {
		Map<String, Long> counts = all.stream().collect(Collectors.groupingBy(Named::language, Collectors.counting()));
		return all.stream().map(one -> new MediaFiles.Part(one.url, new Track(one.language(), counts.get(one.language()) > 1 ? one.name : ""))).toList();
	}

	/** @param code such as "fr-CA" */
	private record Named(String url, String code, String name) {
		private String language() {
			return code.split("-", 2)[0];
		}
	}

	// ---- JSON ----

	private static String string(JsonObject object, String key) {
		return object.get(key) instanceof JsonElement value && value.isJsonPrimitive() ? value.getAsString() : "";
	}

	private static double number(JsonObject object, String key) {
		return object.get(key) instanceof JsonElement value && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsDouble() : 0;
	}

	private static boolean bool(JsonObject object, String key) {
		return object.get(key) instanceof JsonElement value && value.isJsonPrimitive() && value.getAsBoolean();
	}

	private static JsonArray array(JsonObject object, String key) {
		return object.get(key) instanceof JsonArray array ? array : new JsonArray();
	}
}
