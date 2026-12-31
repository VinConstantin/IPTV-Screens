package io.github.vinconstantin.minecraftiptv.menu;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import com.google.common.collect.Lists;
import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.playlist.Catalog;
import io.github.vinconstantin.minecraftiptv.playlist.CatalogLoader;
import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.MediaKind;
import io.github.vinconstantin.minecraftiptv.playlist.Season;

/** The menu of one screen, shared by everybody in front of it. Lives on the server thread. */
public final class TvMenu {
	private static final Component EMPTY = Component.empty();
	private static final List<MediaKind> SECTIONS = List.of(MediaKind.LIVE, MediaKind.MOVIE, MediaKind.SERIES);

	private record Row(Component label, Component detail, Runnable action) {
	}

	private static final class Page {
		private final Component title;
		/** What the search button looks into from this page. */
		private final List<MediaKind> searchScope;
		private List<Row> rows = List.of();
		private Component message = EMPTY;
		private int index;

		private Page(Component title, List<MediaKind> searchScope) {
			this.title = title;
			this.searchScope = searchScope;
		}
	}

	private final Executor serverThread;
	private final Supplier<CompletableFuture<Catalog>> catalog;
	private final Consumer<MediaItem> onPlay;
	private final Runnable onChange;
	private final Deque<Page> pages = new ArrayDeque<>();
	private static int nextRevision;
	private int revision;

	/** @param onChange called after every change, to show the new page to the players */
	public TvMenu(Executor serverThread, Supplier<CompletableFuture<Catalog>> catalog, Consumer<MediaItem> onPlay, Runnable onChange) {
		this.serverThread = serverThread;
		this.catalog = catalog;
		this.onPlay = onPlay;
		this.onChange = onChange;
		Page home = new Page(text("home"), SECTIONS);
		home.rows = SECTIONS.stream().map(kind -> new Row(text(kindKey(kind)), EMPTY, () -> openSection(kind))).toList();
		pages.push(home);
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

	public MenuView view(boolean closable) {
		Page page = pages.element();
		int first = page.index * MenuView.ROWS;
		List<MenuView.Row> rows = new ArrayList<>();

		for (Row row : page.rows.subList(Math.min(first, page.rows.size()), Math.min(first + MenuView.ROWS, page.rows.size()))) {
			rows.add(new MenuView.Row(row.label, row.detail));
		}

		return new MenuView(revision, page.title, rows, page.message, page.index, pageCount(page), pages.size() > 1, closable);
	}

	private static int pageCount(Page page) {
		return Math.max(1, Math.ceilDiv(page.rows.size(), MenuView.ROWS));
	}

	private void changed() {
		revision = nextRevision++;
		onChange.run();
	}

	public void clickRow(int clickedRevision, int row) {
		Page page = pages.element();
		int index = page.index * MenuView.ROWS + row;

		if (clickedRevision == revision && row >= 0 && row < MenuView.ROWS && index < page.rows.size()) {
			page.rows.get(index).action.run();
		}
	}

	public void back() {
		if (pages.size() > 1) {
			pages.pop();
			changed();
		}
	}

	public void turnPage(int offset) {
		Page page = pages.element();
		page.index = Math.floorMod(page.index + offset, pageCount(page));
		changed();
	}

	public void search(String query) {
		if (query.isBlank()) {
			return;
		}

		List<MediaKind> scope = pages.element().searchScope;
		open(text("search_results", query.strip()), scope, catalog.get().thenCompose(loaded -> loaded.search(scope, query)),
				items -> itemRows(items, item -> {
					Component kind = text(kindKey(item.kind()));
					return item.category().isEmpty() ? kind : Component.empty().append(kind).append(" - " + item.category());
				}));
	}

	/** Shows a page that says "loading" until its content arrives. */
	private <T> void open(Component title, List<MediaKind> searchScope, CompletableFuture<T> content, Function<T, List<Row>> toRows) {
		Page page = new Page(title, searchScope);
		page.message = text("loading");
		pages.push(page);
		changed();
		content.whenCompleteAsync((value, error) -> {
			if (error != null) {
				page.message = Component.literal(CatalogLoader.describe(error));
			} else {
				page.rows = toRows.apply(value);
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
		open(text(kindKey(kind)), scope, catalog.get().thenCompose(loaded -> loaded.items(kind)), items -> {
			Map<String, List<MediaItem>> categories = new LinkedHashMap<>();
			items.forEach(item -> categories.computeIfAbsent(item.category(), key -> new ArrayList<>()).add(item));

			if (categories.size() <= 1) {
				return itemRows(items, item -> EMPTY);
			}

			List<Row> rows = new ArrayList<>();
			rows.add(new Row(text("all"), count(items), () -> openItems(text(kindKey(kind)), scope, items, true)));
			categories.forEach((name, content) -> {
				Component label = name.isEmpty() ? text("uncategorized") : Component.literal(name);
				rows.add(new Row(label, count(content), () -> openItems(label, scope, content, false)));
			});
			return rows;
		});
	}

	private static Component count(Collection<?> items) {
		return Component.literal(Integer.toString(items.size()));
	}

	private void openItems(Component title, List<MediaKind> scope, List<MediaItem> items, boolean showCategory) {
		Page page = new Page(title, scope);
		page.rows = itemRows(items, item -> showCategory ? Component.literal(item.category()) : EMPTY);
		pages.push(page);
		changed();
	}

	/** A lazy view: only the rows of the visible page are ever created. */
	private List<Row> itemRows(List<MediaItem> items, Function<MediaItem, Component> detail) {
		return Lists.transform(items, item -> new Row(Component.literal(item.name()), detail.apply(item), () -> select(item)));
	}

	private void select(MediaItem item) {
		if (item.kind() != MediaKind.SERIES) {
			onPlay.accept(item);
			return;
		}

		Component title = Component.literal(item.name());
		List<MediaKind> scope = List.of(MediaKind.SERIES);
		open(title, scope, catalog.get().thenCompose(loaded -> loaded.seasons(item.id())), seasons -> {
			if (seasons.size() == 1) {
				return itemRows(seasons.getFirst().episodes(), episode -> EMPTY);
			}

			return seasons.stream().map(season -> seasonRow(item, season, scope)).toList();
		});
	}

	private Row seasonRow(MediaItem show, Season season, List<MediaKind> scope) {
		Component label = text("season", season.number());
		Component title = Component.literal(show.name() + " - ").append(label);
		return new Row(label, text("episodes", season.episodes().size()), () -> openItems(title, scope, season.episodes(), false));
	}
}
