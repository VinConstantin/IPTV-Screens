package io.github.vinconstantin.minecraftiptv.client.gui;

import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.net.Payloads;

/** Asks for the text to search, since the menu on the concrete has no keyboard. */
public class SearchScreen extends Screen {
	private static final int WIDTH = 220;

	private final Component hint;
	private final Consumer<String> onSearch;
	private EditBox input;

	/** @param youtube whether this looks for videos instead of the content of the playlist */
	public SearchScreen(boolean youtube, Consumer<String> onSearch) {
		super(Component.translatable(youtube ? "minecraftiptv.menu.youtube.search" : "minecraftiptv.menu.search_title"));
		hint = Component.translatable(youtube ? "minecraftiptv.menu.youtube.search_hint" : "minecraftiptv.menu.search_hint");
		this.onSearch = onSearch;
	}

	@Override
	protected void init() {
		String previous = input == null ? "" : input.getValue();
		int left = (width - WIDTH) / 2;
		int top = height / 2 - 24;
		input = new EditBox(font, left, top, WIDTH, 20, title);
		input.setMaxLength(Payloads.MAX_TEXT);
		input.setHint(hint.copy().withStyle(ChatFormatting.DARK_GRAY));
		input.setValue(previous);
		addRenderableWidget(input);
		addRenderableWidget(new StringWidget(left, top - 18, WIDTH, 9, title, font));
		addRenderableWidget(Button.builder(Component.translatable("minecraftiptv.menu.search"), button -> submit()).bounds(left, top + 28, WIDTH / 2 - 2, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose()).bounds(left + WIDTH / 2 + 2, top + 28, WIDTH / 2 - 2, 20).build());
	}

	@Override
	protected void setInitialFocus() {
		setInitialFocus(input);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.isConfirmation() && getFocused() == input) {
			submit();
			return true;
		}

		return super.keyPressed(event);
	}

	private void submit() {
		String text = input.getValue().strip();
		onClose();

		if (!text.isEmpty()) {
			onSearch.accept(text);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
