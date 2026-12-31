package io.github.vinconstantin.minecraftiptv.menu;

import java.util.List;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * The page of the TV menu that is currently shown.
 *
 * @param revision identifies this exact page, so that a late click never selects something else
 * @param message shown instead of the rows when it is not empty
 * @param closable whether there is something to go back to behind the menu
 */
public record MenuView(int revision, Component title, List<Row> rows, Component message, int page, int pageCount, boolean canGoBack,
		boolean closable) {
	public static final int ROWS = 8;

	public record Row(Component label, Component detail) {
		static final StreamCodec<RegistryFriendlyByteBuf, Row> CODEC = StreamCodec.composite(
				ComponentSerialization.TRUSTED_STREAM_CODEC, Row::label,
				ComponentSerialization.TRUSTED_STREAM_CODEC, Row::detail,
				Row::new
		);
	}

	public static final StreamCodec<RegistryFriendlyByteBuf, MenuView> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, MenuView::revision,
			ComponentSerialization.TRUSTED_STREAM_CODEC, MenuView::title,
			Row.CODEC.apply(ByteBufCodecs.list(ROWS)), MenuView::rows,
			ComponentSerialization.TRUSTED_STREAM_CODEC, MenuView::message,
			ByteBufCodecs.VAR_INT, MenuView::page,
			ByteBufCodecs.VAR_INT, MenuView::pageCount,
			ByteBufCodecs.BOOL, MenuView::canGoBack,
			ByteBufCodecs.BOOL, MenuView::closable,
			MenuView::new
	);
}
