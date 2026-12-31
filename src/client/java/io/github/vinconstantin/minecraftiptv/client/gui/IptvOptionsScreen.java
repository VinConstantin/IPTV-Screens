package io.github.vinconstantin.minecraftiptv.client.gui;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.client.ClientConfig;
import io.github.vinconstantin.minecraftiptv.client.ClientScreens;
import io.github.vinconstantin.minecraftiptv.client.MinecraftIptvClient;
import io.github.vinconstantin.minecraftiptv.client.SettingsShortcut;
import io.github.vinconstantin.minecraftiptv.net.Payloads;

/** Client settings next to a live view of the closest screen. Changes apply immediately. */
public class IptvOptionsScreen extends Screen {
	private static final String PREFIX = "minecraftiptv.options.";
	private static final List<Integer> QUALITIES = List.of(360, 480, 720, 1080, 2160);
	private static final Identifier LOGO = MinecraftIptv.id("icon.png");

	private static final int GAP = 10;
	private static final int PAD = 6;
	private static final int TOP = 24;
	private static final int ROW = 22;
	private static final int FOOTER = 28;
	private static final int STATUS = 30;
	/** Height of a line of text above a control. */
	private static final int CAPTION = 12;

	static final int PANEL = 0x70000000;
	static final int WHITE = 0xFFFFFFFF;
	static final int GRAY = 0xFFA8A8A8;
	static final int GREEN = 0xFF55FF55;
	static final int YELLOW = 0xFFFFD24A;

	private enum Tab {
		GENERAL,
		PICTURE,
		SOUND
	}

	private record Caption(Component text, int y) {
	}

	private final Screen parent;
	private final ClientConfig config = MinecraftIptvClient.config();
	private final List<Caption> captions = new ArrayList<>();
	private Tab tab = Tab.GENERAL;
	/** The keys pressed so far while choosing a shortcut, or null. */
	private List<InputConstants.Key> recording;
	private int leftX;
	private int leftWidth;
	private int rightX;
	private int rightWidth;
	private int bottom;

	public IptvOptionsScreen(Screen parent) {
		super(Component.translatable(PREFIX + "title"));
		this.parent = parent;
	}

	@Override
	public void removed() {
		super.removed();
		config.save();
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	/** The picture and the sound must go on, to hear and see the changes. */
	@Override
	public boolean isPauseScreen() {
		return false;
	}

	// ---- Controls ----

	@Override
	protected void init() {
		int total = Math.min(width - 20, 560);
		leftWidth = (total - GAP) / 2;
		rightWidth = total - GAP - leftWidth;
		leftX = (width - total) / 2;
		rightX = leftX + leftWidth + GAP;
		bottom = height - FOOTER;
		captions.clear();
		choices(rightX, TOP, rightWidth, "tab.", Tab.values(), tab, value -> tab = value, false);

		int x = rightX + PAD;
		int y = TOP + 20 + PAD;
		int w = rightWidth - 2 * PAD;

		switch (tab) {
			case GENERAL -> initGeneral(x, y, w);
			case PICTURE -> initPicture(x, y, w);
			case SOUND -> initSound(x, y, w);
		}

		addRenderableWidget(Button.builder(Component.translatable(PREFIX + (config.enabled ? "turn_off" : "turn_on")), button -> {
			config.enabled = !config.enabled;
			rebuildWidgets();
		}).tooltip(tooltip("enabled")).bounds(leftX, height - 24, leftWidth, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).bounds(rightX, height - 24, rightWidth, 20).build());
	}

	private void initGeneral(int x, int y, int w) {
		captions.add(new Caption(Component.translatable(PREFIX + "playlist.default"), y + 1));
		String server = config.playlist() == null ? null : URI.create(config.playlistUrl).getHost();
		Component name = server == null ? Component.translatable(PREFIX + "playlist.none") : Component.literal(server);
		addRenderableWidget(Button.builder(name, button -> minecraft.gui.setScreen(new PlaylistScreen(this, null)))
				.tooltip(tooltip("playlist")).bounds(x, y + CAPTION, w, 20).build());
		y += CAPTION + ROW + 4;

		captions.add(new Caption(Component.translatable(PREFIX + "shortcut"), y + 1));
		addRenderableWidget(Button.builder(shortcutLabel(), button -> {
			recording = new ArrayList<>();
			button.setMessage(shortcutLabel());
		}).tooltip(tooltip("shortcut")).bounds(x, y + CAPTION, w, 20).build());
		y += CAPTION + ROW + 4;

		slider(x, y, w, "screens", 1, 8, 1, config.maxScreens, value -> Component.literal(Integer.toString(value)), value -> config.maxScreens = value);
		slider(x, y + ROW, w, "view", 1, 32, 8, config.viewDistance, IptvOptionsScreen::blocks, value -> config.viewDistance = value);
	}

	private void initPicture(int x, int y, int w) {
		choices(x, y, w, "fit.", ClientConfig.Fit.values(), config.fit, value -> config.fit = value, true);
		y += ROW + 2;
		slider(x, y, w, "brightness", 1, 10, 10, config.brightness, IptvOptionsScreen::percent, value -> config.brightness = value);
		y += ROW;
		slider(x, y, w, "subtitles", 5, 20, 10, config.subtitleSize, IptvOptionsScreen::percent, value -> config.subtitleSize = value);
		y += ROW;
		int quality = QUALITIES.stream().filter(value -> value >= config.maxQuality).findFirst().orElse(QUALITIES.getLast());
		addRenderableWidget(CycleButton.<Integer>builder(value -> Component.literal(value + "p"), quality)
				.withValues(QUALITIES)
				.withTooltip(value -> tooltip("quality"))
				.create(x, y, w, 20, Component.translatable(PREFIX + "quality"), (button, value) -> config.maxQuality = value));
		y += ROW;
		slider(x, y, w, "buffer", 1, 6, 1, config.bufferSeconds, value -> Component.translatable(PREFIX + "seconds", value),
				value -> config.bufferSeconds = value);
	}

	private void initSound(int x, int y, int w) {
		slider(x, y, w, "volume", 0, ClientConfig.MAX_VOLUME / 5, 5, config.volume, IptvOptionsScreen::percent, value -> config.volume = value);
		y += ROW + 2;
		choices(x, y, w, "fade.", new Boolean[] {true, false}, config.fadeWithDistance, value -> config.fadeWithDistance = value, true);
		y += ROW;
		slider(x, y, w, "hearing", 1, 32, 4, config.hearingDistance, IptvOptionsScreen::blocks, value -> config.hearingDistance = value);
		y += ROW + 2;
		toggle(x, y, w, "directional", config.directionalSound, value -> config.directionalSound = value);
		toggle(x, y + ROW, w, "mute_unfocused", config.muteWhenUnfocused, value -> config.muteWhenUnfocused = value);
	}

	/** Buttons next to each other, one of which is selected. */
	private <T> void choices(int x, int y, int w, String key, T[] values, T selected, Consumer<T> setter, boolean tooltips) {
		for (int i = 0; i < values.length; i++) {
			T value = values[i];
			int left = x + w * i / values.length;
			String name = key + value.toString().toLowerCase(Locale.ROOT);
			ChoiceButton button = new ChoiceButton(left, y, x + w * (i + 1) / values.length - left, Component.translatable(PREFIX + name), value.equals(selected), () -> {
				setter.accept(value);
				rebuildWidgets();
			});

			if (tooltips) {
				button.setTooltip(tooltip(name));
			}

			addRenderableWidget(button);
		}
	}

	private void toggle(int x, int y, int w, String name, boolean value, Consumer<Boolean> setter) {
		addRenderableWidget(CycleButton.onOffBuilder(value).withTooltip(on -> tooltip(name))
				.create(x, y, w, 20, Component.translatable(PREFIX + name), (button, on) -> setter.accept(on)));
	}

	/** A slider from {@code min * step} to {@code max * step}. */
	private void slider(int x, int y, int w, String name, int min, int max, int step, int value, IntFunction<Component> label, IntConsumer setter) {
		AbstractWidget slider = new StepSlider(x, y, w, Component.translatable(PREFIX + name), min, max, step, value, label, setter);
		slider.setTooltip(tooltip(name));
		addRenderableWidget(slider);
	}

	private static Tooltip tooltip(String name) {
		return Tooltip.create(Component.translatable(PREFIX + name + ".tooltip"));
	}

	private static Component percent(int value) {
		return Component.literal(value + "%");
	}

	private static Component blocks(int value) {
		return Component.translatable(PREFIX + "blocks", value);
	}

	// ---- Shortcut ----

	private Component shortcutLabel() {
		if (recording == null) {
			return Component.translatable(PREFIX + "shortcut.hold", SettingsShortcut.describe(SettingsShortcut.keys(config)));
		}

		return (recording.isEmpty() ? Component.translatable(PREFIX + "shortcut.press") : SettingsShortcut.describe(recording).copy()).withColor(YELLOW);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (recording == null) {
			return super.keyPressed(event);
		}

		InputConstants.Key key = InputConstants.getKey(event);

		if (event.key() == InputConstants.KEY_ESCAPE) {
			recording = null;
		} else if (recording.size() < SettingsShortcut.MAX_KEYS && !recording.contains(key)) {
			recording.add(key);
		}

		rebuildWidgets();
		return true;
	}

	/** The shortcut is complete as soon as one of its keys is released. */
	@Override
	public boolean keyReleased(KeyEvent event) {
		if (recording == null || !recording.contains(InputConstants.getKey(event))) {
			return super.keyReleased(event);
		}

		config.settingsKeys = recording.stream().map(InputConstants.Key::getName).toList();
		recording = null;
		rebuildWidgets();
		return true;
	}

	// ---- Live view ----

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		graphics.fill(leftX, TOP, leftX + leftWidth, bottom, PANEL);
		graphics.fill(rightX, TOP + 20, rightX + rightWidth, bottom, PANEL);
		super.extractRenderState(graphics);
		graphics.centeredText(font, title, width / 2, 9, WHITE);

		for (Caption caption : captions) {
			graphics.text(font, caption.text, rightX + PAD, caption.y, GRAY);
		}

		ClientScreens.Preview preview = MinecraftIptvClient.screens().preview();
		int maxWidth = leftWidth - 2 * PAD;
		int maxHeight = bottom - TOP - STATUS - 3 * PAD;
		double aspect = preview == null ? 16 / 9.0 : preview.wallAspect();
		int viewWidth = Math.max(1, (int) Math.min(maxWidth, maxHeight * aspect));
		int viewHeight = Math.max(1, (int) (viewWidth / aspect));
		int viewX = leftX + (leftWidth - viewWidth) / 2;
		int viewY = TOP + PAD + (maxHeight - viewHeight) / 2;
		graphics.fill(viewX, viewY, viewX + viewWidth, viewY + viewHeight, 0xFF000000);

		if (preview != null && preview.texture() != null) {
			graphics.enableScissor(viewX, viewY, viewX + viewWidth, viewY + viewHeight);
			extractPicture(graphics, preview, viewX, viewY, viewWidth, viewHeight);
			graphics.disableScissor();
		} else {
			int size = Math.min(64, Math.min(viewWidth, viewHeight) * 2 / 3);
			graphics.blit(GuiPipeline.TEXTURED, LOGO, viewX + (viewWidth - size) / 2, viewY + (viewHeight - size) / 2, 0, 0, size, size,
					256, 256, 256, 256, WHITE);
		}

		if (tab == Tab.PICTURE) {
			extractSubtitle(graphics, viewX, viewY, viewWidth, viewHeight);
		}

		extractStatus(graphics, preview, leftX + PAD, bottom - PAD - STATUS);
	}

	private void extractPicture(GuiGraphicsExtractor graphics, ClientScreens.Preview preview, int x, int y, int w, int h) {
		double wider = preview.pictureAspect() * h / w;
		int pictureWidth = w;
		int pictureHeight = h;

		if (config.fit == ClientConfig.Fit.FIT && wider < 1 || config.fit == ClientConfig.Fit.CROP && wider > 1) {
			pictureWidth = (int) Math.round(w * wider);
		} else if (config.fit != ClientConfig.Fit.STRETCH) {
			pictureHeight = (int) Math.round(h / wider);
		}

		int light = 255 * config.brightness / 100;
		graphics.blit(GuiPipeline.TEXTURED, preview.texture(), x + (w - pictureWidth) / 2, y + (h - pictureHeight) / 2, 0, 0, pictureWidth, pictureHeight,
				1, 1, 1, 1, 0xFF000000 | light << 16 | light << 8 | light);
	}

	/** An example at the size it has on the screen. */
	private void extractSubtitle(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		Component text = Component.translatable(PREFIX + "subtitles.example");
		float scale = h / 150F * config.subtitleSize / 100F;
		int textWidth = font.width(text);
		graphics.pose().pushMatrix();
		graphics.pose().translate(x + w / 2F, y + h - 5 * h / 190F - 11 * scale);
		graphics.pose().scale(scale, scale);
		graphics.fill(-textWidth / 2 - 3, 0, textWidth / 2 + 3, 11, 0xA0000000);
		graphics.text(font, text, -textWidth / 2, 2, WHITE, false);
		graphics.pose().popMatrix();
	}

	/** A colored dot with what is going on right now. */
	private void extractStatus(GuiGraphicsExtractor graphics, ClientScreens.Preview preview, int x, int y) {
		int color = YELLOW;
		Component text;

		if (!config.enabled) {
			color = GRAY;
			text = Component.translatable(PREFIX + "status.off");
		} else if (minecraft.level == null) {
			color = GRAY;
			text = Component.translatable(PREFIX + "status.no_world");
		} else if (!ClientPlayNetworking.canSend(Payloads.Watch.TYPE)) {
			text = Component.translatable(PREFIX + "status.no_server");
		} else if (preview == null) {
			text = Component.translatable(PREFIX + "status.no_screen");
		} else if (preview.message() != null) {
			text = preview.message();
		} else {
			color = GREEN;
			text = preview.title().isEmpty() ? Component.translatable(PREFIX + "status.ready") : Component.literal(preview.title());
		}

		graphics.fill(x, y + 2, x + 5, y + 7, color);
		graphics.enableScissor(x, y, leftX + leftWidth - PAD, bottom);
		graphics.textWithWordWrap(font, text, x + 9, y, leftX + leftWidth - PAD - x - 9, WHITE);
		graphics.disableScissor();
	}

	/** One of several options next to each other; the chosen one is highlighted. */
	private static final class ChoiceButton extends Button {
		private final boolean selected;

		private ChoiceButton(int x, int y, int width, Component text, boolean selected, Runnable onChoose) {
			super(x, y, width, 20, text, button -> {
				if (!selected) {
					onChoose.run();
				}
			}, DEFAULT_NARRATION);
			this.selected = selected;
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor graphics) {
			int x = getX();
			int y = getY();
			graphics.fill(x, y, x + getWidth(), y + getHeight(), selected ? 0xB0305A30 : isHovered() || isFocused() ? 0x90606060 : 0x90202020);

			if (selected) {
				graphics.fill(x, y + getHeight() - 2, x + getWidth(), y + getHeight(), GREEN);
			}

			if (isFocused()) {
				graphics.outline(x, y, getWidth(), getHeight(), WHITE);
			}

			graphics.centeredText(Minecraft.getInstance().font, getMessage(), x + getWidth() / 2, y + 6, selected ? WHITE : GRAY);
		}
	}

	private static final class StepSlider extends AbstractSliderButton {
		private final Component caption;
		private final int min;
		private final int max;
		private final int step;
		private final IntFunction<Component> label;
		private final IntConsumer setter;

		private StepSlider(int x, int y, int width, Component caption, int min, int max, int step, int current, IntFunction<Component> label, IntConsumer setter) {
			super(x, y, width, 20, Component.empty(), 0);
			this.caption = caption;
			this.min = min;
			this.max = max;
			this.step = step;
			this.label = label;
			this.setter = setter;
			set(Math.round((float) current / step));
		}

		private void set(int steps) {
			value = (double) (Math.clamp(steps, min, max) - min) / (max - min);
			updateMessage();
		}

		private int steps() {
			return min + (int) Math.round(value * (max - min));
		}

		/** One notch is one step. */
		@Override
		public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
			if (!isMouseOver(mouseX, mouseY) || scrollY == 0) {
				return false;
			}

			set(steps() + (int) Math.signum(scrollY));
			applyValue();
			return true;
		}

		@Override
		protected void updateMessage() {
			setMessage(Options.genericValueLabel(caption, label.apply(steps() * step)));
		}

		@Override
		protected void applyValue() {
			setter.accept(steps() * step);
		}
	}
}
