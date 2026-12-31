package io.github.vinconstantin.minecraftiptv.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;

import io.github.vinconstantin.minecraftiptv.client.media.Subtitle;
import io.github.vinconstantin.minecraftiptv.menu.MenuView;
import io.github.vinconstantin.minecraftiptv.menu.MenuView.Style;
import io.github.vinconstantin.minecraftiptv.menu.MenuView.Tab;
import io.github.vinconstantin.minecraftiptv.net.ScreenAction;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;
import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;
import io.github.vinconstantin.minecraftiptv.youtube.YouTube;

/**
 * Everything that is drawn on top of the picture: the menu, the playback controls, subtitles and messages. The same
 * layout is used to draw and to find what was clicked. Coordinates are in units from the top left corner of the
 * screen; a line of text is 9 units high.
 */
final class ScreenUi {
	private static final float MIN_WIDTH = 300;
	private static final float MIN_HEIGHT = 190;
	private static final float MARGIN = 6;
	private static final float SMALL = 0.65F;

	private static final int INK = 0xFF17181F;
	private static final int BACKGROUND = 0xFA17181F;
	private static final int BACKGROUND_OVER_VIDEO = 0xE617181F;
	private static final int SURFACE = 0xFF22242F;
	private static final int RAISED = 0xFF343747;
	private static final int SLATE = 0xFF4B4E60;
	private static final int YELLOW = 0xFFFFC83D;
	private static final int CREAM = 0xFFFFF6E3;
	private static final int GREY = 0xFFA6A9BA;
	private static final int RED = 0xFFF54B2F;
	private static final int WHITE = 0xFFFFFFFF;
	private static final int SUBTITLE_BACKGROUND = 0xA0000000;

	/** Shapes of a layer never overlap, except texts and icons, which are above the rest. */
	static final int LAYER_BACKGROUND = 0;
	static final int LAYER_BAR = 1;
	static final int LAYER_BUTTON = 2;
	static final int LAYER_IMAGE = 3;
	static final int LAYER_MARK = 4;
	static final int LAYER_TEXT = 5;

	record Rect(int layer, float x, float y, float width, float height, int color) {
	}

	record Image(int layer, float x, float y, float width, float height, Identifier texture, float u0, float v0, float u1, float v1, int color) {
	}

	record Text(float x, float y, float scale, int color, String text) {
	}

	/**
	 * @param action what to send to the server, or null for something that only concerns this player
	 * @param local what to do on this computer with the value, or null
	 * @param range for a progress bar, the value at its right end; 0 for normal buttons
	 */
	record Button(float x, float y, float width, float height, String label, ScreenAction action, int value, IntConsumer local, int range) {
		boolean isVolume() {
			return local != null && label.startsWith("volume");
		}

		boolean contains(float px, float py) {
			return px >= x && px < x + width && py >= y && py < y + height;
		}

		/** The value to send when it is clicked at this position. */
		int valueAt(float px) {
			return range > 0 ? Math.round((px - x) / width * range) : value;
		}
	}

	private final Font font = Minecraft.getInstance().font;
	private final ClientScreen screen;
	private final ImageCache images;
	private final float unitsPerBlock;
	private final float width;
	private final float height;
	private final float cursorX;
	private final float cursorY;
	private final List<Rect> rects = new ArrayList<>();
	private final List<Image> pictures = new ArrayList<>();
	private final List<Text> texts = new ArrayList<>();
	private final List<Button> buttons = new ArrayList<>();

	private ScreenUi(ClientScreen screen, ImageCache images, float u, float v) {
		ScreenArea area = screen.info().area();
		this.screen = screen;
		this.images = images;
		unitsPerBlock = Math.max(MIN_WIDTH / area.width(), MIN_HEIGHT / area.height());
		width = area.width() * unitsPerBlock;
		height = area.height() * unitsPerBlock;
		cursorX = u < 0 ? -1 : u * width;
		cursorY = u < 0 ? -1 : v * height;
	}

	/**
	 * @param images null to only find out what can be clicked
	 * @param u where the player is looking, from 0 to 1, or negative
	 */
	static ScreenUi of(ClientScreen screen, ImageCache images, float u, float v) {
		ScreenUi ui = new ScreenUi(screen, images, u, v);

		if (screen.menu() != null) {
			ui.layoutMenu(screen.menu(), screen.texture() != null);
		} else if (screen.showsTracks()) {
			ui.layoutTracks();
		} else {
			boolean controls = screen.showsControls();
			ui.layoutSubtitles(controls ? ui.controlsHeight() : 0);
			ui.layoutMessage();

			if (controls) {
				ui.layoutControls();
			}
		}

		return ui;
	}

	float unitsPerBlock() {
		return unitsPerBlock;
	}

	float width() {
		return width;
	}

	float height() {
		return height;
	}

	List<Rect> rects() {
		return rects;
	}

	List<Image> pictures() {
		return pictures;
	}

	List<Text> texts() {
		return texts;
	}

	List<Button> buttons() {
		return buttons;
	}

	/** The button at this position, or null. */
	Button buttonAt(float x, float y) {
		for (Button button : buttons) {
			if (button.contains(x, y)) {
				return button;
			}
		}

		return null;
	}

	// ---- Shapes ----

	private static String translate(String key, Object... args) {
		return Component.translatable("minecraftiptv.menu." + key, args).getString();
	}

	private boolean hovered(float x, float y, float width, float height) {
		return cursorX >= x && cursorX < x + width && cursorY >= y && cursorY < y + height;
	}

	private void rect(int layer, float x, float y, float width, float height, int color) {
		if (width > 0 && height > 0) {
			rects.add(new Rect(layer, x, y, width, height, color));
		}
	}

	/** A rectangle without its corners. */
	private void rounded(int layer, float x, float y, float width, float height, int color) {
		rect(layer, x + 1, y, width - 2, height, color);
		rect(layer, x, y + 1, 1, height - 2, color);
		rect(layer, x + width - 1, y + 1, 1, height - 2, color);
	}

	private void icon(Icon icon, float x, float y, float size, int color) {
		pictures.add(new Image(LAYER_TEXT, x, y, size, size, Icon.TEXTURE, icon.left(), 0, icon.right(), 1, color));
	}

	private void text(String text, float x, float y, float scale, int color) {
		if (!text.isEmpty()) {
			texts.add(new Text(x, y, scale, color, text));
		}
	}

	private void centered(String text, float x, float y, float width, float scale, int color) {
		String fitted = fit(text, width / scale);
		text(fitted, x + (width - font.width(fitted) * scale) / 2, y, scale, color);
	}

	private String fit(String text, float width) {
		if (font.width(text) <= width) {
			return text;
		}

		return font.plainSubstrByWidth(text, Math.max(0, (int) width - font.width("..."))).stripTrailing() + "...";
	}

	/** Splits between words. The last line is cut if there is more. */
	private List<String> wrap(String text, float width, int maxLines) {
		List<String> lines = new ArrayList<>();
		String rest = text.strip();

		while (!rest.isEmpty() && lines.size() < maxLines - 1 && font.width(rest) > width) {
			String line = font.plainSubstrByWidth(rest, (int) width);

			if (line.isEmpty()) {
				break;
			}

			int space = line.lastIndexOf(' ');

			if (space > 0 && rest.charAt(line.length()) != ' ') {
				line = line.substring(0, space);
			}

			lines.add(line.stripTrailing());
			rest = rest.substring(line.length()).strip();
		}

		if (!rest.isEmpty()) {
			lines.add(fit(rest, width));
		}

		return lines;
	}

	private void button(float x, float y, float width, float height, String label, ScreenAction action, int value) {
		buttons.add(new Button(x, y, width, height, label, action, value, null, 0));
	}

	private void localButton(float x, float y, float width, float height, String label, Runnable local) {
		buttons.add(new Button(x, y, width, height, label, null, 0, value -> local.run(), 0));
	}

	/** Draws a button with an icon, a label, or both. */
	private void face(float x, float y, float width, float height, Icon icon, String label, int normal, int textColor) {
		boolean hot = hovered(x, y, width, height);
		int color = hot ? INK : textColor;
		rounded(LAYER_BUTTON, x, y, width, height, hot ? YELLOW : normal);
		float content = (icon == null ? 0 : 10) + (icon == null || label.isEmpty() ? 0 : 3) + font.width(label);
		float left = x + (width - content) / 2;

		if (icon != null) {
			icon(icon, left, y + (height - 10) / 2, 10, color);
			left += 13;
		}

		text(label, left, y + (height - 7) / 2, 1, color);
	}

	private void picture(ScreenTexture texture, float x, float y, float width, float height, boolean fill) {
		float ratio = texture.aspect() / (width / height);

		if (fill) {
			float u = ratio > 1 ? (1 - 1 / ratio) / 2 : 0;
			float v = ratio > 1 ? 0 : (1 - ratio) / 2;
			pictures.add(new Image(LAYER_IMAGE, x, y, width, height, texture.location(), u, v, 1 - u, 1 - v, WHITE));
		} else {
			float w = ratio > 1 ? width : width * ratio;
			float h = ratio > 1 ? height / ratio : height;
			pictures.add(new Image(LAYER_IMAGE, x + (width - w) / 2, y + (height - h) / 2, w, h, texture.location(), 0, 0, 1, 1, WHITE));
		}
	}

	// ---- Menu ----

	private static Icon icon(Tab tab) {
		return switch (tab) {
			case HOME -> Icon.HOME;
			case LIVE -> Icon.LIVE;
			case MOVIES -> Icon.MOVIES;
			case SERIES -> Icon.SERIES;
			case SEARCH -> Icon.SEARCH;
			case YOUTUBE -> Icon.YOUTUBE;
		};
	}

	private static String name(Tab tab) {
		return translate(tab.name().toLowerCase(Locale.ROOT));
	}

	private void layoutMenu(MenuView menu, boolean overVideo) {
		float header = 23;
		float footer = 13;
		rect(LAYER_BACKGROUND, 0, 0, width, height, overVideo ? BACKGROUND_OVER_VIDEO : BACKGROUND);
		rect(LAYER_BAR, 0, 0, width, header, SURFACE);
		layoutTabs(menu, header);
		float top = header + 5;

		if (menu.tab() != Tab.HOME) {
			top = layoutTitle(menu, top);
		}

		float bottom = height - footer;

		if (!menu.message().getString().isEmpty()) {
			layoutMenuMessage(menu.message(), (top + bottom) / 2);
		} else if (menu.style() == Style.HOME) {
			layoutHome(menu, top, bottom);
		} else {
			boolean scrollable = menu.total() > menu.style().size();
			layoutEntries(menu, MARGIN, top, width - 2 * MARGIN - (scrollable ? 12 : 0), bottom - top);

			if (scrollable) {
				layoutScrollBar(menu, width - MARGIN - 8, top, bottom - top - 2);
			}
		}

		layoutHint(menu, bottom, footer);
	}

	private void layoutTabs(MenuView menu, float header) {
		List<Tab> tabs = List.of(Tab.HOME, Tab.LIVE, Tab.MOVIES, Tab.SERIES, Tab.YOUTUBE);
		float close = menu.closable() ? 20 : 0;
		float needed = 2 * MARGIN + close + tabWidth(Tab.SEARCH, true);

		for (Tab tab : tabs) {
			needed += tabWidth(tab, true) + 2;
		}

		// Without enough space, only the current one keeps its name.
		boolean names = needed <= width;
		float x = MARGIN;

		for (Tab tab : tabs) {
			float tabWidth = tabWidth(tab, names || tab == menu.tab());
			tab(tab, x, tabWidth, header, tab == menu.tab(), names || tab == menu.tab());
			button(x, 2, tabWidth, header - 2, name(tab), ScreenAction.MENU_TAB, tab.ordinal());
			x += tabWidth + 2;
		}

		float searchWidth = tabWidth(Tab.SEARCH, names);
		float searchX = width - MARGIN - close - searchWidth;
		tab(Tab.SEARCH, searchX, searchWidth, header, menu.tab() == Tab.SEARCH, names);
		button(searchX, 2, searchWidth, header - 2, name(Tab.SEARCH), ScreenAction.MENU_SEARCH, 0);

		if (menu.closable()) {
			face(width - MARGIN - 16, 4, 16, 15, Icon.CLOSE, "", RAISED, CREAM);
			button(width - MARGIN - 16, 2, 16, header - 2, translate("close"), ScreenAction.CLOSE_MENU, 0);
		}
	}

	private float tabWidth(Tab tab, boolean named) {
		return named && tab != Tab.HOME ? 21 + font.width(name(tab)) : 18;
	}

	private void tab(Tab tab, float x, float tabWidth, float header, boolean active, boolean named) {
		boolean hot = hovered(x, 2, tabWidth, header - 2);
		int color = active ? YELLOW : hot ? WHITE : GREY;

		if (hot && !active) {
			rounded(LAYER_BUTTON, x, 4, tabWidth, header - 8, RAISED);
		}

		if (active) {
			rect(LAYER_BUTTON, x + 2, header - 2, tabWidth - 4, 2, YELLOW);
		}

		icon(icon(tab), x + 4, header / 2 - 5, 10, color);

		if (named && tab != Tab.HOME) {
			text(name(tab), x + 17, header / 2 - 3.5F, 1, color);
		}
	}

	private float layoutTitle(MenuView menu, float top) {
		float x = MARGIN;

		if (menu.canGoBack()) {
			face(x, top, 16, 13, Icon.BACK, "", RAISED, CREAM);
			button(x, top - 2, 16, 17, translate("back"), ScreenAction.MENU_BACK, 0);
			x += 21;
		}

		String count = "";

		if (menu.total() > menu.style().size() && !menu.entries().isEmpty()) {
			count = menu.first() + 1 + "-" + (menu.first() + menu.entries().size()) + " / " + menu.total();
		}

		float countWidth = font.width(count);
		text(count, width - MARGIN - countWidth, top + 3, 1, GREY);
		float right = width - MARGIN - countWidth - 8;

		if (menu.tab() == Tab.YOUTUBE && menu.style() != Style.ROWS) {
			// The button of the header is easy to take for the search of the playlist.
			String label = translate("youtube.search");
			float searchWidth = 22 + font.width(label);
			right -= searchWidth;
			face(right, top - 1, searchWidth, 15, Icon.SEARCH, label, RAISED, CREAM);
			button(right, top - 1, searchWidth, 15, label, ScreenAction.MENU_SEARCH, 0);
			right -= 6;
		}

		text(fit(menu.title().getString(), right - x), x, top + 3, 1, CREAM);
		return top + 18;
	}

	private void layoutMenuMessage(Component message, float y) {
		boolean loading = message.getContents() instanceof TranslatableContents contents && contents.getKey().endsWith(".loading");
		List<String> lines = wrap(message.getString(), width - 40, 3);
		float lineY = y - lines.size() * 5 - (loading ? 6 : 0);

		for (String line : lines) {
			centered(line, 0, lineY, width, 1, loading ? CREAM : GREY);
			lineY += 11;
		}

		if (loading) {
			int step = (int) (System.nanoTime() / 200_000_000L % 4);

			for (int i = 0; i < 3; i++) {
				rect(LAYER_BUTTON, width / 2 - 11 + i * 9, lineY + 4, 4, 4, i == step ? YELLOW : SLATE);
			}
		}
	}

	private void layoutHome(MenuView menu, float top, float bottom) {
		boolean recent = !menu.entries().isEmpty();
		float cardsTop = top + 14;
		float available = bottom - cardsTop;
		float cardHeight = recent ? Math.min(available * 0.36F, 70) : Math.min(available - 6, 90);
		float cardWidth = (width - 2 * MARGIN - 18) / 4;
		centered(menu.title().getString(), 0, top + 1, width, 1, CREAM);
		List<Tab> tabs = List.of(Tab.LIVE, Tab.MOVIES, Tab.SERIES, Tab.YOUTUBE);

		for (int i = 0; i < tabs.size(); i++) {
			Tab tab = tabs.get(i);
			float x = MARGIN + i * (cardWidth + 6);
			boolean hot = hovered(x, cardsTop, cardWidth, cardHeight);
			float size = Math.min(30, cardHeight - 20);
			rounded(LAYER_BUTTON, x, cardsTop, cardWidth, cardHeight, hot ? YELLOW : RAISED);
			icon(icon(tab), x + (cardWidth - size) / 2, cardsTop + (cardHeight - size - 12) / 2, size, hot ? INK : YELLOW);
			centered(name(tab), x, cardsTop + (cardHeight + size - 12) / 2 + 4, cardWidth, 1, hot ? INK : CREAM);
			button(x, cardsTop, cardWidth, cardHeight, name(tab), ScreenAction.MENU_TAB, tab.ordinal());
		}

		if (recent) {
			float y = cardsTop + cardHeight + 7;
			text(translate("recent"), MARGIN, y, 1, GREY);
			layoutEntries(menu, MARGIN, y + 11, width - 2 * MARGIN, bottom - y - 12);
		}
	}

	private void layoutEntries(MenuView menu, float left, float top, float totalWidth, float totalHeight) {
		Style style = menu.style();
		float cellWidth = totalWidth / style.columns;
		float cellHeight = totalHeight / style.rows;

		if (style == Style.LIST || style == Style.ROWS) {
			cellHeight = Math.min(cellHeight, 24);
		}

		for (int i = 0; i < menu.entries().size(); i++) {
			float x = left + i % style.columns * cellWidth;
			float y = top + i / style.columns * cellHeight;
			MenuView.Entry entry = menu.entries().get(i);
			button(x, y, cellWidth, cellHeight, entry.label().getString(), ScreenAction.MENU_ENTRY, i);
			boolean hot = hovered(x, y, cellWidth, cellHeight);
			float gap = 2;

			if (style == Style.LIST || style == Style.ROWS) {
				layoutRow(entry, style, x + gap / 2, y, cellWidth - gap, cellHeight - gap, hot);
			} else {
				layoutCard(menu.tab(), entry, style, x + gap, y, cellWidth - 2 * gap, cellHeight - gap, hot);
			}
		}
	}

	private void layoutRow(MenuView.Entry entry, Style style, float x, float y, float rowWidth, float rowHeight, boolean hot) {
		rounded(LAYER_BUTTON, x, y, rowWidth, rowHeight, hot ? YELLOW : RAISED);
		float textY = y + (rowHeight - 7) / 2;
		float textX = x + 5;

		if (style == Style.ROWS) {
			icon(Icon.PLAY, x + 4, y + (rowHeight - 8) / 2, 8, hot ? INK : YELLOW);
			textX += 11;
		}

		if (entry.current()) {
			rect(LAYER_MARK, x, y + 1, 2, rowHeight - 2, RED);
		}

		String detail = fit(entry.detail().getString(), rowWidth * 0.4F);
		float detailWidth = font.width(detail);
		text(detail, x + rowWidth - 5 - detailWidth, textY, 1, hot ? INK : GREY);
		text(fit(entry.label().getString(), x + rowWidth - 10 - detailWidth - textX), textX, textY, 1, hot ? INK : CREAM);
	}

	/** A picture with its name below, or next to it on very wide screens. */
	private void layoutCard(Tab tab, MenuView.Entry entry, Style style, float x, float y, float cardWidth, float cardHeight, boolean hot) {
		boolean poster = style == Style.POSTERS;
		boolean video = style == Style.VIDEOS;
		int lines = style == Style.TILES ? 1 : 2;
		float captionHeight = (video ? 3 : lines) * 6 + 2;
		float pictureHeight = cardHeight - captionHeight;
		float pictureWidth = poster ? Math.min(cardWidth, pictureHeight / 1.5F) : Math.min(cardWidth, pictureHeight * (video ? 16 / 9F : 2.2F));
		boolean beside = cardWidth > pictureWidth * 2.2F;

		if (beside) {
			pictureHeight = cardHeight - 2;
			pictureWidth = poster ? pictureHeight / 1.5F : Math.min(cardWidth / 2, pictureHeight * 1.8F);
		} else if (poster) {
			pictureHeight = Math.min(pictureHeight, pictureWidth * 1.5F);
		} else if (video) {
			pictureHeight = Math.min(pictureHeight, pictureWidth * 9 / 16);
		}

		float pictureX = beside ? x : x + (cardWidth - pictureWidth) / 2;

		if (hot) {
			rounded(LAYER_BAR, pictureX - 1.5F, y - 1.5F, pictureWidth + 3, pictureHeight + 3, YELLOW);
		} else if (entry.current()) {
			rounded(LAYER_BAR, pictureX - 1.5F, y - 1.5F, pictureWidth + 3, pictureHeight + 3, RED);
		}

		rect(LAYER_BUTTON, pictureX, y, pictureWidth, pictureHeight, RAISED);
		ScreenTexture texture = images == null ? null : images.get(entry.image());

		if (texture != null) {
			boolean fill = poster && texture.aspect() < 1 || video && texture.aspect() > 1.2F;
			float inset = fill || style == Style.HOME && texture.aspect() < 1 ? 0 : 2;
			picture(texture, pictureX + inset, y + inset, pictureWidth - 2 * inset, pictureHeight - 2 * inset, fill);
		} else {
			float size = Math.min(16, pictureHeight * 0.5F);
			Icon placeholder = tab == Tab.HOME || tab == Tab.SEARCH ? Icon.PLAY : icon(tab);
			icon(placeholder, pictureX + (pictureWidth - size) / 2, y + (pictureHeight - size) / 2, size, SLATE);
		}

		String name = entry.label().getString();
		int color = hot ? YELLOW : CREAM;

		if (beside) {
			float textX = pictureX + pictureWidth + 5;
			float textY = y + 3;

			for (String line : wrap(name, x + cardWidth - textX, 3)) {
				text(line, textX, textY, 1, color);
				textY += 10;
			}

			text(fit(entry.detail().getString(), (x + cardWidth - textX) / SMALL), textX, textY + 1, SMALL, GREY);
			return;
		}

		float textY = y + pictureHeight + 3;

		for (String line : wrap(name, cardWidth / SMALL, lines)) {
			centered(line, x, textY, cardWidth, SMALL, color);
			textY += 6;
		}

		if (video) {
			centered(fit(entry.detail().getString(), cardWidth / SMALL), x, textY, cardWidth, SMALL, GREY);
		}
	}

	private void layoutScrollBar(MenuView menu, float x, float top, float barHeight) {
		Style style = menu.style();
		int lines = Math.ceilDiv(menu.total(), style.columns);
		int line = menu.first() / style.columns;
		boolean canGoUp = line > 0;
		boolean canGoDown = line + style.rows < lines;
		scrollButton(x, top, Icon.UP, canGoUp, -style.rows);
		scrollButton(x, top + barHeight - 14, Icon.DOWN, canGoDown, style.rows);
		float trackTop = top + 17;
		float trackHeight = barHeight - 34;
		float thumb = Math.max(8, trackHeight * style.rows / lines);
		float thumbY = trackTop + (trackHeight - thumb) * line / Math.max(1, lines - style.rows);
		rect(LAYER_BAR, x + 2, trackTop, 4, trackHeight, SURFACE);
		rect(LAYER_BUTTON, x + 2, thumbY, 4, thumb, SLATE);
		// Long lists would take forever one page at a time: the bar itself jumps, in steps of a tenth.
		int steps = 10;

		for (int i = 0; i < steps; i++) {
			int destination = Math.round((float) (lines - style.rows) * i / (steps - 1));
			button(x, trackTop + trackHeight * i / steps, 8, trackHeight / steps, i * 10 + "%", ScreenAction.MENU_SCROLL, destination - line);
		}
	}

	private void scrollButton(float x, float y, Icon icon, boolean enabled, int lines) {
		boolean hot = enabled && hovered(x, y, 8, 14);
		rounded(LAYER_BUTTON, x, y, 8, 14, hot ? YELLOW : enabled ? RAISED : SURFACE);
		icon(icon, x, y + 3, 8, hot ? INK : enabled ? CREAM : SLATE);

		if (enabled) {
			button(x, y, 8, 14, icon.name(), ScreenAction.MENU_SCROLL, lines);
		}
	}

	/** The full name of what the player is looking at, which may be cut above. */
	private void layoutHint(MenuView menu, float y, float footer) {
		Button target = cursorX < 0 ? null : buttonAt(cursorX, cursorY);
		String hint;
		int color = GREY;

		if (target != null && target.action == ScreenAction.MENU_ENTRY && target.value < menu.entries().size()) {
			MenuView.Entry entry = menu.entries().get(target.value);
			String detail = entry.detail().getString();
			hint = entry.label().getString() + (detail.isEmpty() ? "" : "  -  " + detail);
			color = CREAM;
		} else {
			hint = translate(menu.total() > menu.style().size() ? "hint_scroll" : "hint");
		}

		rect(LAYER_BAR, 0, y, width, footer, SURFACE);
		layoutVolume(MARGIN, y + footer / 2);
		float side = 2 * MARGIN + VOLUME_WIDTH;
		centered(hint, side, y + 4, width - 2 * side, 0.8F, color);
	}

	// ---- Volume ----

	private static final float VOLUME_WIDTH = 60;

	/** A speaker that mutes and a slider, both only for this player. @param centerY middle of the line */
	private void layoutVolume(float x, float centerY) {
		int volume = MinecraftIptvClient.config().volume;
		float trackX = x + 13;
		float trackWidth = VOLUME_WIDTH - 13;
		float top = centerY - 6;
		boolean hotSpeaker = hovered(x, top, 12, 12);
		boolean hot = hovered(trackX, top, trackWidth, 12);
		icon(volume == 0 ? Icon.MUTED : Icon.SPEAKER, x, centerY - 5, 10, hotSpeaker ? YELLOW : CREAM);
		buttons.add(new Button(x, top, 12, 12, "volume mute", null, 0, value -> MinecraftIptvClient.screens().toggleMute(), 0));

		float thickness = hot ? 5 : 3;
		float level = trackWidth * volume / ClientConfig.MAX_VOLUME;
		rect(LAYER_BUTTON, trackX, centerY - thickness / 2, trackWidth, thickness, SLATE);
		// Louder than the original sound.
		rect(LAYER_IMAGE, trackX, centerY - thickness / 2, level, thickness, volume > 100 ? RED : YELLOW);
		// The normal volume.
		rect(LAYER_IMAGE, trackX + trackWidth / 2 - 0.5F, centerY + 3, 1, 2, GREY);
		rect(LAYER_MARK, Math.clamp(trackX + level - 1.5F, trackX, trackX + trackWidth - 3), centerY - 3, 3, 6, CREAM);
		buttons.add(new Button(trackX, top, trackWidth, 12, "volume", null, 0, value -> MinecraftIptvClient.screens().setVolume(value), ClientConfig.MAX_VOLUME));

		if (hot || hotSpeaker) {
			String text = volume + "%";
			float bubble = font.width(text) + 8;
			float bubbleX = trackX + (trackWidth - bubble) / 2;
			rounded(LAYER_MARK, bubbleX, centerY - 20, bubble, 13, YELLOW);
			text(text, bubbleX + 4, centerY - 17, 1, INK);
		}
	}

	// ---- Playback ----

	private boolean seekable() {
		return !screen.info().live() && screen.duration() > 0;
	}

	private float controlsHeight() {
		return seekable() ? 54 : 40;
	}

	private void layoutControls() {
		boolean live = screen.info().live();
		boolean playing = screen.info().playing();
		float top = height - controlsHeight();
		rect(LAYER_BAR, 0, top, width, controlsHeight(), BACKGROUND_OVER_VIDEO);
		float titleX = MARGIN;
		String time = "";

		if (live) {
			String badge = translate("live_badge");
			float badgeWidth = font.width(badge) * SMALL + 6;
			rounded(LAYER_BUTTON, MARGIN, top + 5, badgeWidth, 9, RED);
			text(badge, MARGIN + 3, top + 7.3F, SMALL, WHITE);
			titleX += badgeWidth + 5;
		} else if (seekable()) {
			time = time(screen.position()) + " / " + time(screen.duration());
		}

		layoutVolume(width - MARGIN - VOLUME_WIDTH, top + 9.5F);
		float right = width - MARGIN - VOLUME_WIDTH - 8;
		text(time, right - font.width(time), top + 6, 1, GREY);
		text(fit(screen.info().title(), right - font.width(time) - 8 - titleX), titleX, top + 6, 1, CREAM);

		if (seekable()) {
			layoutProgress(top + 17);
		}

		float y = height - 22;
		float buttonHeight = 17;
		float x = width / 2 - (live ? 38 : 65);

		face(x, y, 18, buttonHeight, Icon.PREVIOUS, "", RAISED, CREAM);
		button(x, y, 18, buttonHeight, translate("previous"), ScreenAction.STEP, -1);
		x += 21;

		if (!live) {
			face(x, y, 24, buttonHeight, null, "-30", RAISED, CREAM);
			button(x, y, 24, buttonHeight, "-30", ScreenAction.SEEK, Math.max(0, screen.position() - 30));
			x += 27;
		}

		face(x, y, 34, buttonHeight, playing ? Icon.PAUSE : Icon.PLAY, "", CREAM, INK);
		button(x, y, 34, buttonHeight, translate(playing ? "pause" : "play"), ScreenAction.SET_PLAYING, playing ? 0 : 1);
		x += 37;

		if (!live) {
			face(x, y, 24, buttonHeight, null, "+30", RAISED, CREAM);
			button(x, y, 24, buttonHeight, "+30", ScreenAction.SEEK, screen.position() + 30);
			x += 27;
		}

		face(x, y, 18, buttonHeight, Icon.NEXT, "", RAISED, CREAM);
		button(x, y, 18, buttonHeight, translate("next"), ScreenAction.STEP, 1);

		String menu = translate("menu");
		float menuWidth = 21 + font.width(menu);
		face(MARGIN, y, menuWidth, buttonHeight, Icon.MENU, menu, RAISED, CREAM);
		button(MARGIN, y, menuWidth, buttonHeight, menu, ScreenAction.OPEN_MENU, 0);

		if (screen.hasTrackChoice()) {
			String languages = translate("languages_button");
			float languagesWidth = 21 + font.width(languages);

			if (languagesWidth > width / 2 - (live ? 38 : 65) - 2 * MARGIN) {
				languages = "";
				languagesWidth = 18;
			}

			face(width - MARGIN - languagesWidth, y, languagesWidth, buttonHeight, Icon.LANGUAGE, languages, RAISED, CREAM);
			localButton(width - MARGIN - languagesWidth, y, languagesWidth, buttonHeight, translate("languages"), screen::openTracks);
		}
	}

	private void layoutProgress(float y) {
		float trackWidth = width - 2 * MARGIN;
		float progress = Math.clamp((float) screen.position() / screen.duration(), 0, 1) * trackWidth;
		boolean hot = hovered(MARGIN, y, trackWidth, 12);
		float thickness = hot ? 5 : 3;
		float barY = y + 6 - thickness / 2;
		rect(LAYER_BUTTON, MARGIN, barY, trackWidth, thickness, SLATE);
		rect(LAYER_IMAGE, MARGIN, barY, progress, thickness, YELLOW);
		// Taller than it looks, to be easy to hit.
		buttons.add(new Button(MARGIN, y, trackWidth, 12, "progress", ScreenAction.SEEK, 0, null, screen.duration()));

		if (hot) {
			String target = time(Math.round((cursorX - MARGIN) / trackWidth * screen.duration()));
			float bubble = font.width(target) + 8;
			float x = Math.clamp(cursorX - bubble / 2, MARGIN, width - MARGIN - bubble);
			rounded(LAYER_MARK, x, y - 14, bubble, 13, YELLOW);
			text(target, x + 4, y - 11, 1, INK);
		} else {
			rect(LAYER_MARK, MARGIN + progress - 2, y + 3, 4, 6, CREAM);
		}
	}

	private static String time(int seconds) {
		return seconds >= 3600
				? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
				: String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
	}

	// ---- Languages ----

	private static final float TRACK_HEIGHT = 16;

	private int visibleTracks() {
		return Math.max(1, (int) ((height - 50) / TRACK_HEIGHT));
	}

	private void layoutTracks() {
		MediaTracks tracks = screen.tracks();
		rect(LAYER_BACKGROUND, 0, 0, width, height, BACKGROUND_OVER_VIDEO);
		rect(LAYER_BAR, 0, 0, width, 23, SURFACE);
		icon(Icon.LANGUAGE, MARGIN + 2, 6.5F, 10, YELLOW);
		text(translate("languages"), MARGIN + 17, 8, 1, CREAM);
		face(width - MARGIN - 16, 4, 16, 15, Icon.CLOSE, "", RAISED, CREAM);
		localButton(width - MARGIN - 16, 2, 16, 21, translate("close"), screen::closeTracks);

		float column = (width - 3 * MARGIN) / 2;
		List<String> audios = Languages.names(tracks.audios());
		List<String> subtitles = new ArrayList<>(List.of(translate("subtitles_off")));
		subtitles.addAll(Languages.names(tracks.subtitles()));
		int visible = visibleTracks();
		screen.limitTrackScroll(Math.max(audios.size(), subtitles.size()) - visible);
		layoutTrackColumn(translate("audio"), audios, tracks.audio(), MARGIN, column, visible, 0, ScreenAction.SET_AUDIO);

		if (screen.info().live()) {
			text(translate("subtitles"), 2 * MARGIN + column + 2, 29, 1, GREY);
			text(fit(translate("subtitles_live"), column), 2 * MARGIN + column + 2, 44, 1, SLATE);
		} else {
			layoutTrackColumn(translate("subtitles"), subtitles, tracks.subtitle() + 1, 2 * MARGIN + column, column, visible, -1, ScreenAction.SET_SUBTITLES);
		}
	}

	private void layoutTrackColumn(String title, List<String> names, int selected, float x, float columnWidth, int visible, int firstValue,
			ScreenAction action) {
		text(title, x + 2, 29, 1, GREY);
		int first = Math.clamp(screen.trackScroll(), 0, Math.max(0, names.size() - visible));

		for (int i = first; i < Math.min(names.size(), first + visible); i++) {
			float y = 41 + (i - first) * TRACK_HEIGHT;
			boolean hot = hovered(x, y, columnWidth, TRACK_HEIGHT);
			boolean active = i == selected;
			int color = hot ? INK : active ? YELLOW : CREAM;
			rounded(LAYER_BUTTON, x, y, columnWidth, TRACK_HEIGHT - 2, hot ? YELLOW : active ? RAISED : SURFACE);

			if (active) {
				icon(Icon.CHECK, x + 4, y + 2, 10, color);
			}

			text(fit(names.get(i), columnWidth - 22), x + 18, y + 3.5F, 1, color);
			int value = i + firstValue;

			if (screen.info().live()) {
				localButton(x, y, columnWidth, TRACK_HEIGHT, names.get(i), () -> screen.selectLiveAudio(value));
			} else {
				button(x, y, columnWidth, TRACK_HEIGHT, names.get(i), action, value);
			}
		}

		if (names.size() > first + visible) {
			icon(Icon.DOWN, x + columnWidth / 2 - 4, 41 + visible * TRACK_HEIGHT - 1, 8, GREY);
		}
	}

	// ---- Subtitles and messages ----

	private void layoutSubtitles(float covered) {
		List<Subtitle> subtitles = screen.subtitles();

		if (subtitles.isEmpty() || screen.texture() == null) {
			return;
		}

		float size = MinecraftIptvClient.config().subtitleSize / 100F;
		ScreenTexture picture = screen.subtitleTexture();

		if (picture != null) {
			layoutPictureSubtitle(subtitles.getLast(), picture, size, covered);
			return;
		}

		float scale = Math.max(0.5F, height / 150 * size);
		List<String> lines = new ArrayList<>();

		for (Subtitle subtitle : subtitles) {
			for (String line : subtitle.cue().text().split("\n")) {
				lines.addAll(wrap(line, width * 0.92F / scale, 3));
			}
		}

		float lineHeight = 11 * scale;
		float y = height - covered - 5 - lines.size() * lineHeight;

		for (String line : lines) {
			float lineWidth = font.width(line) * scale;
			float x = (width - lineWidth) / 2;
			rect(LAYER_BACKGROUND, x - 3 * scale, y, lineWidth + 6 * scale, lineHeight, SUBTITLE_BACKGROUND);
			text(line, x, y + 2 * scale, scale, WHITE);
			y += lineHeight;
		}
	}

	private void layoutPictureSubtitle(Subtitle subtitle, ScreenTexture picture, float size, float covered) {
		var cue = subtitle.cue();

		if (cue.canvasWidth() <= 0 || cue.canvasHeight() <= 0) {
			return;
		}

		float scale = Math.min(width / cue.canvasWidth(), height / cue.canvasHeight());
		float pictureWidth = cue.width() * scale * size;
		float pictureHeight = cue.height() * scale * size;
		float centerX = width / 2 + (cue.x() + cue.width() / 2F - cue.canvasWidth() / 2F) * scale;
		float centerY = height / 2 + (cue.y() + cue.height() / 2F - cue.canvasHeight() / 2F) * scale;
		float x = Math.clamp(centerX - pictureWidth / 2, 0, Math.max(0, width - pictureWidth));
		float y = Math.clamp(centerY - pictureHeight / 2, 0, Math.max(0, height - covered - pictureHeight - 2));
		pictures.add(new Image(LAYER_BACKGROUND, x, y, pictureWidth, pictureHeight, picture.location(), 0, 0, 1, 1, WHITE));
	}

	private void layoutMessage() {
		Component message = screen.message();

		if (message == null) {
			return;
		}

		String title = fit(screen.info().title(), width - 40);
		List<String> lines = wrap(message.getString(), width - 40, 3);
		float boxWidth = font.width(title);

		for (String line : lines) {
			boxWidth = Math.max(boxWidth, font.width(line));
		}

		boxWidth += 20;
		YouTube youtube = MinecraftIptvClient.youtube();
		String label = screen.needsYouTube() && !youtube.isInstalling() ? translate("youtube.accept") : "";
		float buttonWidth = font.width(label) + 16;
		boxWidth = label.isEmpty() ? boxWidth : Math.max(boxWidth, buttonWidth + 20);
		float boxHeight = 24 + lines.size() * 11 + (label.isEmpty() ? 0 : 22);
		float y = Math.max(0, (height - boxHeight - (screen.showsControls() ? controlsHeight() : 0)) / 2);
		rounded(LAYER_BACKGROUND, (width - boxWidth) / 2, y, boxWidth, boxHeight, BACKGROUND_OVER_VIDEO);
		centered(title, 0, y + 8, width, 1, CREAM);

		for (int i = 0; i < lines.size(); i++) {
			centered(lines.get(i), 0, y + 21 + i * 11, width, 1, GREY);
		}

		if (!label.isEmpty()) {
			float x = (width - buttonWidth) / 2;
			float top = y + 23 + lines.size() * 11;
			boolean hot = hovered(x, top, buttonWidth, 16);
			rounded(LAYER_BUTTON, x, top, buttonWidth, 16, hot ? YELLOW : RAISED);
			centered(label, 0, top + 4, width, 1, hot ? INK : CREAM);
			localButton(x, top, buttonWidth, 16, label, youtube::install);
		}
	}
}
