package io.github.vinconstantin.minecraftiptv.menu;

import java.util.List;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * The part of the TV menu that is currently shown.
 *
 * @param revision identifies this exact view, so that a late click never selects something else
 * @param message shown instead of the entries when it is not empty
 * @param first index of the first entry shown, among {@code total}
 * @param closable whether there is something to go back to behind the menu
 */
public record MenuView(int revision, Tab tab, Style style, Component title, Component message, List<Entry> entries, int first, int total,
		boolean canGoBack, boolean closable) {
	private static final int MAX_ENTRIES = 16;

	public enum Tab {
		HOME,
		LIVE,
		MOVIES,
		SERIES,
		SEARCH,
		YOUTUBE
	}

	/** How entries are arranged. */
	public enum Style {
		/** The sections, and below them what was watched recently. */
		HOME(6, 1),
		/** Names with a number, for categories. */
		LIST(2, 8),
		/** Long names, for episodes. */
		ROWS(1, 8),
		/** Wide pictures, for channel logos. */
		TILES(4, 3),
		/** Tall pictures. */
		POSTERS(8, 2),
		/** Wide pictures with a long name and a detail. */
		VIDEOS(4, 2);

		public final int columns;
		public final int rows;

		Style(int columns, int rows) {
			this.columns = columns;
			this.rows = rows;
		}

		public int size() {
			return columns * rows;
		}
	}

	/**
	 * @param image number to request the picture with, or 0
	 * @param current whether the screen is playing this
	 */
	public record Entry(Component label, Component detail, int image, boolean current) {
		static final StreamCodec<RegistryFriendlyByteBuf, Entry> CODEC = StreamCodec.composite(
				ComponentSerialization.TRUSTED_STREAM_CODEC, Entry::label,
				ComponentSerialization.TRUSTED_STREAM_CODEC, Entry::detail,
				ByteBufCodecs.VAR_INT, Entry::image,
				ByteBufCodecs.BOOL, Entry::current,
				Entry::new
		);
	}

	private static <T extends Enum<T>> StreamCodec<ByteBuf, T> enumCodec(T[] values) {
		return ByteBufCodecs.VAR_INT.map(i -> values[Math.floorMod(i, values.length)], Enum::ordinal);
	}

	public static final StreamCodec<RegistryFriendlyByteBuf, MenuView> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, MenuView::revision,
			enumCodec(Tab.values()), MenuView::tab,
			enumCodec(Style.values()), MenuView::style,
			ComponentSerialization.TRUSTED_STREAM_CODEC, MenuView::title,
			ComponentSerialization.TRUSTED_STREAM_CODEC, MenuView::message,
			Entry.CODEC.apply(ByteBufCodecs.list(MAX_ENTRIES)), MenuView::entries,
			ByteBufCodecs.VAR_INT, MenuView::first,
			ByteBufCodecs.VAR_INT, MenuView::total,
			ByteBufCodecs.BOOL, MenuView::canGoBack,
			ByteBufCodecs.BOOL, MenuView::closable,
			MenuView::new
	);
}
