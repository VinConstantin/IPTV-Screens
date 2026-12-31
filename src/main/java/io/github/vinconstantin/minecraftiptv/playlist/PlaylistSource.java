package io.github.vinconstantin.minecraftiptv.playlist;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * Where a playlist comes from: an Xtream Codes account (server + username + password) or an M3U URL,
 * in which case the username and password are empty.
 */
public record PlaylistSource(String url, String username, String password) {
	public static final Codec<PlaylistSource> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.STRING.fieldOf("url").forGetter(PlaylistSource::url),
			Codec.STRING.optionalFieldOf("username", "").forGetter(PlaylistSource::username),
			Codec.STRING.optionalFieldOf("password", "").forGetter(PlaylistSource::password)
	).apply(i, PlaylistSource::new));

	/** For screens that only show YouTube. */
	public static final PlaylistSource YOUTUBE = new PlaylistSource("https://www.youtube.com", "", "");

	public record Parsed(PlaylistSource source, String query) {
	}

	public boolean isXtream() {
		return !username.isEmpty();
	}

	/**
	 * Parses {@code <server> <username> <password> [title]} or {@code <m3u url> [title]}.
	 */
	public static Parsed parse(String input) throws PlaylistException {
		String[] words = input.trim().split("\\s+");
		URI uri = parseUri(words[0]);
		String path = uri.getPath() == null ? "" : uri.getPath();
		String base = uri.getScheme() + "://" + uri.getRawAuthority();

		if (path.endsWith("/get.php") || path.endsWith("/player_api.php")) {
			Map<String, String> parameters = parseQuery(uri.getRawQuery());
			String username = parameters.getOrDefault("username", "");
			String password = parameters.getOrDefault("password", "");

			if (!username.isEmpty() && !password.isEmpty()) {
				String prefix = path.substring(0, path.lastIndexOf('/'));
				return new Parsed(new PlaylistSource(base + prefix, username, password), join(words, 1));
			}
		}

		if (path.isEmpty() || path.equals("/")) {
			if (uri.getRawQuery() == null) {
				if (words.length < 3) {
					throw new PlaylistException("Expected <server> <username> <password> [title], or an M3U playlist URL");
				}

				return new Parsed(new PlaylistSource(base, words[1], words[2]), join(words, 3));
			}
		}

		return new Parsed(new PlaylistSource(uri.toString(), "", ""), join(words, 1));
	}

	/**
	 * From separate fields. The username and password can be empty when the address contains them, or for an M3U playlist.
	 */
	public static PlaylistSource of(String address, String username, String password) throws PlaylistException {
		String trimmed = address.strip();

		if (trimmed.isEmpty()) {
			throw new PlaylistException("The address is missing");
		} else if (username.isBlank() && password.isBlank()) {
			URI uri = parseUri(trimmed);

			if ((uri.getPath() == null || uri.getPath().length() <= 1) && uri.getRawQuery() == null) {
				throw new PlaylistException("The username and password are missing");
			}

			return parse(trimmed).source();
		} else if (username.isBlank() || password.isBlank()) {
			throw new PlaylistException(username.isBlank() ? "The username is missing" : "The password is missing");
		}

		URI uri = parseUri(trimmed);
		String path = uri.getRawPath() == null ? "" : uri.getRawPath().replaceFirst("/(get|player_api)\\.php$", "").replaceFirst("/+$", "");
		return new PlaylistSource(uri.getScheme() + "://" + uri.getRawAuthority() + path, username.strip(), password.strip());
	}

	private static URI parseUri(String text) throws PlaylistException {
		String withScheme = text.contains("://") ? text : "http://" + text;

		try {
			URI uri = new URI(withScheme);
			String scheme = uri.getScheme().toLowerCase(Locale.ROOT);

			if ((scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null) {
				return uri;
			}
		} catch (URISyntaxException e) {
			// Reported below, without echoing the URL.
		}

		throw new PlaylistException("The playlist address is not a valid http(s) URL");
	}

	private static Map<String, String> parseQuery(String query) {
		Map<String, String> result = new HashMap<>();

		if (query != null) {
			for (String pair : query.split("&")) {
				int eq = pair.indexOf('=');

				if (eq > 0) {
					result.put(pair.substring(0, eq), decode(pair.substring(eq + 1)));
				}
			}
		}

		return result;
	}

	private static String decode(String value) {
		try {
			return URLDecoder.decode(value, StandardCharsets.UTF_8);
		} catch (IllegalArgumentException e) {
			return value;
		}
	}

	private static String join(String[] words, int from) {
		return String.join(" ", Arrays.asList(words).subList(from, words.length));
	}

	String apiUrl(String action) {
		String url = url() + "/player_api.php?username=" + encode(username) + "&password=" + encode(password);
		return action.isEmpty() ? url : url + "&action=" + action;
	}

	String liveUrl(String streamId) {
		return url() + "/live/" + encode(username) + "/" + encode(password) + "/" + encode(streamId) + ".ts";
	}

	String fileUrl(String type, String id, String extension) {
		String suffix = extension.isEmpty() ? "" : "." + encode(extension);
		return url() + "/" + type + "/" + encode(username) + "/" + encode(password) + "/" + encode(id) + suffix;
	}

	static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	/** Never print credentials, even by accident in a log message. */
	@Override
	public String toString() {
		return "PlaylistSource[" + (isXtream() ? "xtream" : "m3u") + "]";
	}
}
