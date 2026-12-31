package io.github.vinconstantin.minecraftiptv.menu;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import com.google.common.collect.Lists;
import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.menu.MenuView.Style;
import io.github.vinconstantin.minecraftiptv.menu.MenuView.Tab;
import io.github.vinconstantin.minecraftiptv.playlist.Catalog;
import io.github.vinconstantin.minecraftiptv.playlist.CatalogLoader;
import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.MediaKind;
import io.github.vinconstantin.minecraftiptv.playlist.Season;
import io.github.vinconstantin.minecraftiptv.screen.TvScreen;

/** The menu of one screen, shared by everybody in front of it. Lives on the server thread. */
public final class TvMenu {
	private static final Component EMPTY = Component.empty();
	private static final List<MediaKind> SECTIONS = List.of(MediaKind.LIVE, MediaKind.MOVIE, MediaKind.SERIES);

	/** What the menu needs from the screen it belongs to. */
	public interface Host {
		/** The latest state of the screen, or null once it is gone. */
		TvScreen screen();

		CompletableFuture<Catalog> catalog();

		/** @param position where to start a movie or an episode, in seconds */
		void play(MediaItem media, double position);

		/** Called after every change, to show it to the players. */
		void changed();
	}

	/** @param item what a click plays or opens, or null for a category */
	private record Row(Component label, Component detail, MediaItem item, Runnable action) {
	}

	private static final class Page {
		private final Tab tab;
		private final Component title;
		/** What the search button looks into from this page. */
		private final List<MediaKind> searchScope;
		private Style style;
		private List<Row> rows = List.of();
		private Component message = EMPTY;
		/** Number of lines scrolled down. */
		private int line;

		private Page(Tab tab, Style style, Component title, List<MediaKind> searchScope) {
			this.tab = tab;
			this.style = style;
			this.title = title;
			this.searchScope = searchScope;
		}

		private int lastLine() {
			return Math.max(0, Math.ceilDiv(rows.size(), style.columns) - style.rows);
		}
	}

	private record Content(Style style, List<Row> rows) {
	}

	private static int nextRevision;

	private final Executor serverThread;
	private final ToIntFunction<String> imageNumbers;
	private final Host host;
	private final Deque<Page> pages = new ArrayDeque<>();
	private int revision;

	/** @param imageNumbers what clients can request a picture URL with */
	public TvMenu(Executor serverThread, ToIntFunction<String> imageNumbers, Host host) {
		this.serverThread = serverThread;
		this.imageNumbers = imageNumbers;
		this.host = host;
		pages.push(home());
		revision = nextRevision++;
	}

	private static Component text(String key, Object... args) {
		return Component.translatable("minecraftiptv.menu." + key, args);
	}

	public static String kindKey(MediaKind kind) {
		return switch (kind) {
			case LIVE -> "live";
			case MOVIE -> "movies";
			case SERIES, EPISODE -> "series";
		};
	}

	private static Tab tab(MediaKind kind) {
		return switch (kind) {
			case LIVE -> Tab.LIVE;
			case MOVIE -> Tab.MOVIES;
			case SERIES, EPISODE -> Tab.SERIES;
		};
	}

	private Page home() {
		Page page = new Page(Tab.HOME, Style.HOME, text("home"), SECTIONS);
		TvScreen screen = host.screen();

		if (screen != null) {
			page.rows = screen.recent().stream().limit(Style.HOME.size()).map(recent -> new Row(Component.literal(recent.media().name()),
					recent.position() >= 1 ? Component.literal(time((int) recent.position())) : EMPTY, recent.media(),
					() -> host.play(recent.media(), recent.position()))).toList();
		}

		return page;
	}

	private static String time(int seconds) {
		return seconds >= 3600
				? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
				: String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
	}

	public MenuView view(boolean closable) {
		Page page = pages.element();
		page.line = Math.clamp(page.line, 0, page.lastLine());
		int first = page.line * page.style.columns;
		TvScreen screen = host.screen();
		MediaItem playing = screen == null ? null : screen.media().orElse(null);
		List<MenuView.Entry> entries = new ArrayList<>();

		for (Row row : page.rows.subList(first, Math.min(first + page.style.size(), page.rows.size()))) {
			MediaItem item = row.item;
			boolean current = item != null && playing != null && (item.sameAs(playing)
					|| item.kind() == MediaKind.SERIES && playing.kind() == MediaKind.EPISODE && item.id().equals(playing.parent()));
			entries.add(new MenuView.Entry(row.label, row.detail, item == null ? 0 : imageNumbers.applyAsInt(item.image()), current));
		}

		return new MenuView(revision, page.tab, page.style, page.title, page.message, entries, first, page.rows.size(), pages.size() > 1, closable);
	}

	private void changed() {
		revision = nextRevision++;
		host.changed();
	}

	/** @param entry position among the entries of the view */
	public void click(int clickedRevision, int entry) {
		Page page = pages.element();
		int index = page.line * page.style.columns + entry;

		if (clickedRevision == revision && entry >= 0 && entry < page.style.size() && index < page.rows.size()) {
			page.rows.get(index).action.run();
		}
	}

	public void back() {
		if (pages.size() > 1) {
			pages.pop();
			changed();
		}
	}

	public void scroll(int lines) {
		Page page = pages.element();
		int line = (int) Math.clamp((long) page.line + lines, 0, page.lastLine());

		if (line != page.line) {
			page.line = line;
			changed();
		}
	}

	public void openTab(Tab tab) {
		pages.clear();
		pages.push(home());

		switch (tab) {
			case LIVE -> openSection(MediaKind.LIVE);
			case MOVIES -> openSection(MediaKind.MOVIE);
			case SERIES -> openSection(MediaKind.SERIES);
			case HOME, SEARCH -> changed();
		}
	}

	public void search(String query) {
		if (query.isBlank()) {
			return;
		}

		if (pages.element().tab == Tab.SEARCH) {
			// Back goes to where the first search was made, not through all of them.
			pages.pop();
		}

		List<MediaKind> scope = pages.element().searchScope;
		open(Tab.SEARCH, text("search_results", query.strip()), scope, host.catalog().thenCompose(loaded -> loaded.search(scope, query)),
				items -> new Content(scope.size() == 1 ? style(scope.getFirst()) : Style.TILES, itemRows(items, item -> {
					Component kind = text(kindKey(item.kind()));
					return item.category().isEmpty() ? kind : Component.empty().append(kind).append(" - " + item.category());
				})));
	}

	private static Style style(MediaKind kind) {
		return switch (kind) {
			case LIVE -> Style.TILES;
			case MOVIE, SERIES -> Style.POSTERS;
			case EPISODE -> Style.ROWS;
		};
	}

	/** Shows a page that says "loading" until its content arrives. */
	private <T> void open(Tab tab, Component title, List<MediaKind> searchScope, CompletableFuture<T> future, Function<T, Content> toContent) {
		Page page = new Page(tab, Style.ROWS, title, searchScope);
		page.message = text("loading");
		pages.push(page);
		changed();
		future.whenCompleteAsync((value, error) -> {
			if (error != null) {
				page.message = Component.literal(CatalogLoader.describe(error));
			} else {
				Content content = toContent.apply(value);
				page.style = content.style;
				page.rows = content.rows;
				page.message = page.rows.isEmpty() ? text("empty") : EMPTY;
			}

			// The players may have left this page meanwhile.
			if (pages.peek() == page) {
				changed();
			}
		}, serverThread);
	}

	private void openSection(MediaKind kind) {
		List<MediaKind> scope = List.of(kind);
		Component section = text(kindKey(kind));
		open(tab(kind), section, scope, host.catalog().thenCompose(loaded -> loaded.items(kind)), items -> {
			Map<String, List<MediaItem>> categories = new LinkedHashMap<>();
			items.forEach(item -> categories.computeIfAbsent(item.category(), key -> new ArrayList<>()).add(item));

			if (categories.size() <= 1) {
				return new Content(style(kind), itemRows(items, item -> EMPTY));
			}

			List<Row> rows = new ArrayList<>();
			rows.add(new Row(text("all"), count(items), null, () -> openItems(tab(kind), style(kind), path(section, text("all")), scope, items)));
			categories.forEach((name, content) -> {
				Component label = name.isEmpty() ? text("uncategorized") : Component.literal(name);
				rows.add(new Row(label, count(content), null, () -> openItems(tab(kind), style(kind), path(section, label), scope, content)));
			});
			return new Content(Style.LIST, rows);
		});
	}

	private static Component path(Component parent, Component child) {
		return Component.empty().append(parent).append(" / ").append(child);
	}

	private static Component count(Collection<?> items) {
		return Component.literal(Integer.toString(items.size()));
	}

	private void openItems(Tab tab, Style style, Component title, List<MediaKind> scope, List<MediaItem> items) {
		Page page = new Page(tab, style, title, scope);
		page.rows = itemRows(items, item -> style == Style.ROWS ? EMPTY : Component.literal(item.category()));
		pages.push(page);
		changed();
	}

	/** A lazy view: only the visible rows are ever created. */
	private List<Row> itemRows(List<MediaItem> items, Function<MediaItem, Component> detail) {
		return Lists.transform(items, item -> new Row(Component.literal(item.name()), detail.apply(item), item, () -> select(item)));
	}

	private void select(MediaItem item) {
		if (item.kind() != MediaKind.SERIES) {
			host.play(item, 0);
			return;
		}

		Component title = Component.literal(item.name());
		List<MediaKind> scope = List.of(MediaKind.SERIES);
		open(Tab.SERIES, title, scope, host.catalog().thenCompose(loaded -> loaded.seasons(item.id())), seasons -> {
			if (seasons.size() == 1) {
				return new Content(Style.ROWS, itemRows(seasons.getFirst().episodes(), episode -> EMPTY));
			}

			return new Content(Style.LIST, seasons.stream().map(season -> seasonRow(title, season, scope)).toList());
		});
	}

	private Row seasonRow(Component show, Season season, List<MediaKind> scope) {
		Component label = text("season", season.number());
		return new Row(label, text("episodes", season.episodes().size()), null,
				() -> openItems(Tab.SERIES, Style.ROWS, path(show, label), scope, season.episodes()));
	}
}
