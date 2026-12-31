package io.github.vinconstantin.minecraftiptv.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.menu.MenuView;
import io.github.vinconstantin.minecraftiptv.net.ScreenAction;
import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;

/**
 * Layout of the menu and of the playback controls. The same boxes are used to draw and to find what was clicked.
 * Coordinates are in units from the top left corner of the screen; a line of text is 9 units high.
 */
final class ScreenUi {
	private static final float MIN_WIDTH = 240;
	private static final float MIN_HEIGHT = 180;
	private static final float MARGIN = 6;
	private static final float BUTTON_HEIGHT = 16;

	/** A rectangle with an optional text on the left (or centered) and another one on the right. */
	record Box(float x, float y, float width, float height, Component text, Component detail, boolean centered, int color, ScreenAction action,
			int value) {
		boolean contains(float px, float py) {
			return px >= x && px < x + width && py >= y && py < y + height;
		}

		boolean isButton() {
			return action != null;
		}
	}

	private static final int BACKGROUND = 0xF0101418;
	private static final int BACKGROUND_OVER_VIDEO = 0xD0101418;
	private static final int BAR = 0xE01B2229;
	private static final int BUTTON = 0xFF2A343E;
	private static final int ACCENT = 0xFF2F8FD8;
	private static final int TRACK = 0xFF4A5560;
	private static final int NONE = 0;

	private final float unitsPerBlock;
	private final float width;
	private final float height;
	private final List<Box> boxes = new ArrayList<>();
	/** The clickable progress bar, or null. */
	private Box track;

	private ScreenUi(ScreenArea area) {
		unitsPerBlock = Math.max(MIN_WIDTH / area.width(), MIN_HEIGHT / area.height());
		width = area.width() * unitsPerBlock;
		height = area.height() * unitsPerBlock;
	}

	/** What is currently shown on top of the picture; possibly nothing. */
	static ScreenUi of(ClientScreen screen) {
		ScreenUi ui = new ScreenUi(screen.info().area());

		if (screen.menu() != null) {
			ui.layoutMenu(screen.menu(), screen.texture() != null);
		} else if (screen.showsControls()) {
			ui.layoutControls(screen);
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

	List<Box> boxes() {
		return boxes;
	}

	/** The button at this position, or null. */
	Box buttonAt(float x, float y) {
		for (Box box : boxes) {
			if (box.isButton() && box.contains(x, y)) {
				return box;
			}
		}

		return null;
	}

	/** The value to send when a button is clicked at this position. */
	int valueAt(Box button, float x, int duration) {
		return button == track ? Math.round((x - button.x) / button.width * duration) : button.value;
	}

	private void panel(float x, float y, float width, float height, int color) {
		boxes.add(new Box(x, y, width, height, Component.empty(), Component.empty(), false, color, null, 0));
	}

	private void label(float x, float y, float width, Component text, Component detail) {
		boxes.add(new Box(x, y, width, BUTTON_HEIGHT, text, detail, false, NONE, null, 0));
	}

	private void button(float x, float y, float width, Component text, ScreenAction action, int value) {
		boxes.add(new Box(x, y, width, BUTTON_HEIGHT, text, Component.empty(), true, BUTTON, action, value));
	}

	private static Component text(String key) {
		return Component.translatable("minecraftiptv.menu." + key);
	}

	private void layoutMenu(MenuView menu, boolean overVideo) {
		float header = 24;
		float footer = 26;
		panel(0, 0, width, height, overVideo ? BACKGROUND_OVER_VIDEO : BACKGROUND);
		panel(0, 0, width, header, BAR);
		label(MARGIN, 4, width - 2 * MARGIN - (menu.closable() ? 50 : 0), menu.title(), Component.empty());

		if (menu.closable()) {
			button(width - MARGIN - 44, 4, 44, text("close"), ScreenAction.CLOSE_MENU, 0);
		}

		float rowHeight = Math.min((height - header - footer) / MenuView.ROWS, 24);

		if (!menu.message().getString().isEmpty()) {
			boxes.add(new Box(MARGIN, height / 2 - 8, width - 2 * MARGIN, BUTTON_HEIGHT, menu.message(), Component.empty(), true, NONE, null, 0));
		}

		for (int i = 0; i < menu.rows().size(); i++) {
			MenuView.Row row = menu.rows().get(i);
			boxes.add(new Box(MARGIN, header + 1 + i * rowHeight, width - 2 * MARGIN, rowHeight - 1, row.label(), row.detail(), false, BUTTON,
					ScreenAction.MENU_ROW, i));
		}

		float y = height - footer + 5;
		panel(0, height - footer, width, footer, BAR);

		if (menu.canGoBack()) {
			button(MARGIN, y, 50, text("back"), ScreenAction.MENU_BACK, 0);
		}

		button(MARGIN + 54, y, 66, text("search"), ScreenAction.MENU_SEARCH, 0);

		if (menu.pageCount() > 1) {
			button(width - MARGIN - 20, y, 20, Component.literal(">"), ScreenAction.MENU_PAGE, 1);
			boxes.add(new Box(width - MARGIN - 82, y, 60, BUTTON_HEIGHT, Component.literal(menu.page() + 1 + " / " + menu.pageCount()),
					Component.empty(), true, NONE, null, 0));
			button(width - MARGIN - 104, y, 20, Component.literal("<"), ScreenAction.MENU_PAGE, -1);
		}
	}

	private void layoutControls(ClientScreen screen) {
		boolean seekable = !screen.info().live() && screen.duration() > 0;
		float barHeight = seekable ? 56 : 42;
		float top = height - barHeight;
		panel(0, top, width, barHeight, BAR);
		Component time = seekable ? Component.literal(time(screen.position()) + " / " + time(screen.duration())) : Component.empty();
		label(MARGIN, top + 2, width - 2 * MARGIN, Component.literal(screen.info().title()), time);

		if (seekable) {
			float trackWidth = width - 2 * MARGIN;
			float progress = Math.clamp((float) screen.position() / screen.duration(), 0, 1);
			// Taller than it looks, to be easy to hit.
			track = new Box(MARGIN, top + 18, trackWidth, 13, Component.empty(), Component.empty(), false, NONE, ScreenAction.SEEK, 0);
			boxes.add(track);
			panel(MARGIN, top + 23, trackWidth, 3, TRACK);
			panel(MARGIN, top + 23, trackWidth * progress, 3, ACCENT);
		}

		float y = height - 21;
		boolean live = screen.info().live();
		float[] widths = live ? new float[] {44, 28, 50, 28} : new float[] {44, 28, 34, 50, 34, 28};
		float total = (widths.length - 1) * 4;

		for (float each : widths) {
			total += each;
		}

		float x = (width - total) / 2;
		int i = 0;
		button(x, y, widths[i], text("menu"), ScreenAction.OPEN_MENU, 0);
		x += widths[i++] + 4;
		button(x, y, widths[i], Component.literal("|<"), ScreenAction.STEP, -1);
		x += widths[i++] + 4;

		if (!live) {
			button(x, y, widths[i], Component.literal("-30s"), ScreenAction.SEEK, Math.max(0, screen.position() - 30));
			x += widths[i++] + 4;
		}

		boolean playing = screen.info().playing();
		button(x, y, widths[i], text(playing ? "pause" : "play"), ScreenAction.SET_PLAYING, playing ? 0 : 1);
		x += widths[i++] + 4;

		if (!live) {
			button(x, y, widths[i], Component.literal("+30s"), ScreenAction.SEEK, screen.position() + 30);
			x += widths[i++] + 4;
		}

		button(x, y, widths[i], Component.literal(">|"), ScreenAction.STEP, 1);
	}

	private static String time(int seconds) {
		return seconds >= 3600
				? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
				: String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
	}
}
