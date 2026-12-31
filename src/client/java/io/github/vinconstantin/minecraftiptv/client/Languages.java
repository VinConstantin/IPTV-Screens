package io.github.vinconstantin.minecraftiptv.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;

/** Readable names for the languages of a video, in the language of the game. */
final class Languages {
	private static final Map<String, String> TWO_LETTERS = new HashMap<>();

	static {
		for (String code : Locale.getISOLanguages()) {
			try {
				TWO_LETTERS.put(Locale.of(code).getISO3Language(), code);
			} catch (MissingResourceException e) {
				// This language has no three-letter code.
			}
		}

		// Video files often use the older bibliographic codes.
		TWO_LETTERS.putAll(Map.ofEntries(Map.entry("fre", "fr"), Map.entry("ger", "de"), Map.entry("dut", "nl"), Map.entry("chi", "zh"),
				Map.entry("cze", "cs"), Map.entry("gre", "el"), Map.entry("rum", "ro"), Map.entry("slo", "sk"), Map.entry("per", "fa"),
				Map.entry("ice", "is"), Map.entry("alb", "sq"), Map.entry("arm", "hy"), Map.entry("baq", "eu"), Map.entry("bur", "my"),
				Map.entry("geo", "ka"), Map.entry("mac", "mk"), Map.entry("may", "ms"), Map.entry("tib", "bo"), Map.entry("wel", "cy")));
	}

	private Languages() {
	}

	static List<String> names(List<MediaTracks.Track> tracks) {
		List<String> names = new ArrayList<>();

		for (MediaTracks.Track track : tracks) {
			String language = name(track.language());
			String title = track.title();

			if (language.isEmpty() && title.isEmpty()) {
				names.add(Component.translatable("minecraftiptv.menu.track", names.size() + 1).getString());
			} else {
				names.add(language.isEmpty() ? title : title.isEmpty() ? language : language + " - " + title);
			}
		}

		return names;
	}

	private static String name(String code) {
		if (code.isEmpty()) {
			return "";
		}

		String lower = code.toLowerCase(Locale.ROOT);
		Locale game = Locale.forLanguageTag(Minecraft.getInstance().getLanguageManager().getSelected().replace('_', '-'));
		String name = Locale.of(TWO_LETTERS.getOrDefault(lower, lower)).getDisplayLanguage(game);
		return name.isEmpty() ? code : name.substring(0, 1).toUpperCase(game) + name.substring(1);
	}
}
