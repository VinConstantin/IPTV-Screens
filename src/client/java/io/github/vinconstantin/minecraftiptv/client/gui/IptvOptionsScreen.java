package io.github.vinconstantin.minecraftiptv.client.gui;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import com.mojang.serialization.Codec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.client.ClientConfig;
import io.github.vinconstantin.minecraftiptv.client.MinecraftIptvClient;

/** Client settings, opened from Mod Menu or with a key. Changes apply immediately. */
public class IptvOptionsScreen extends OptionsSubScreen {
	private static final String PREFIX = "minecraftiptv.options.";
	private static final List<Integer> QUALITIES = List.of(360, 480, 720, 1080, 2160);

	private final ClientConfig config = MinecraftIptvClient.config();

	public IptvOptionsScreen(Screen parent) {
		super(parent, Minecraft.getInstance().options, Component.translatable(PREFIX + "title"));
	}

	@Override
	protected void addOptions() {
		list.addBig(toggle("enabled", config.enabled, value -> config.enabled = value));
		list.addSmall(
				slider("volume", 0, 100, 1, config.volume, IptvOptionsScreen::percent, value -> config.volume = value),
				slider("hearing", 1, 32, 4, config.hearingDistance, IptvOptionsScreen::blocks, value -> config.hearingDistance = value),
				toggle("directional", config.directionalSound, value -> config.directionalSound = value),
				toggle("mute_unfocused", config.muteWhenUnfocused, value -> config.muteWhenUnfocused = value),
				choice("quality", QUALITIES, closestQuality(config.maxQuality), Codec.INT,
						value -> Component.literal(value + "p"), value -> config.maxQuality = value),
				choice("fit", List.of(ClientConfig.Fit.values()), config.fit, Codec.STRING.xmap(ClientConfig.Fit::valueOf, ClientConfig.Fit::name),
						value -> Component.translatable(PREFIX + "fit." + value.name().toLowerCase(Locale.ROOT)), value -> config.fit = value),
				slider("brightness", 1, 10, 10, config.brightness, IptvOptionsScreen::percent, value -> config.brightness = value),
				slider("view", 1, 32, 8, config.viewDistance, IptvOptionsScreen::blocks, value -> config.viewDistance = value),
				slider("screens", 1, 8, 1, config.maxScreens, value -> Component.literal(Integer.toString(value)), value -> config.maxScreens = value),
				slider("buffer", 1, 6, 1, config.bufferSeconds, value -> Component.translatable(PREFIX + "seconds", value), value -> config.bufferSeconds = value)
		);
	}

	@Override
	public void removed() {
		super.removed();
		config.save();
	}

	private static int closestQuality(int quality) {
		return QUALITIES.stream().filter(value -> value >= quality).findFirst().orElse(QUALITIES.getLast());
	}

	private static Component percent(int value) {
		return Component.literal(value + "%");
	}

	private static Component blocks(int value) {
		return Component.translatable(PREFIX + "blocks", value);
	}

	private static <T> OptionInstance.TooltipSupplier<T> tooltip(String name) {
		return OptionInstance.cachedConstantTooltip(Component.translatable(PREFIX + name + ".tooltip"));
	}

	private static OptionInstance<Boolean> toggle(String name, boolean value, Consumer<Boolean> setter) {
		return OptionInstance.createBoolean(PREFIX + name, tooltip(name), value, setter::accept);
	}

	private static <T> OptionInstance<T> choice(String name, List<T> values, T value, Codec<T> codec,
			Function<T, Component> label, Consumer<T> setter) {
		return new OptionInstance<>(PREFIX + name, tooltip(name), (caption, current) -> label.apply(current),
				new OptionInstance.Enum<>(values, codec), value, setter::accept);
	}

	/** A slider from {@code min * step} to {@code max * step}. */
	private static OptionInstance<Integer> slider(String name, int min, int max, int step, int value, IntFunction<Component> label, IntConsumer setter) {
		return new OptionInstance<>(PREFIX + name, tooltip(name),
				(caption, current) -> Options.genericValueLabel(caption, label.apply(current * step)),
				new OptionInstance.IntRange(min, max), Math.clamp(Math.round((float) value / step), min, max),
				current -> setter.accept(current * step));
	}
}
