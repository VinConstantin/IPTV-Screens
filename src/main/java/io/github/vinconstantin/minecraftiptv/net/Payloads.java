package io.github.vinconstantin.minecraftiptv.net;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.menu.MenuView;
import io.github.vinconstantin.minecraftiptv.menu.Thumbnails;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;
import io.github.vinconstantin.minecraftiptv.relay.StreamStatus;

public final class Payloads {
	private static final int MAX_DATA = 64 * 1024;
	public static final int MAX_TEXT = 100;
	public static final int MAX_ADDRESS = 2048;

	private Payloads() {
	}

	public static void register() {
		PayloadTypeRegistry.clientboundPlay().register(Screens.TYPE, Screens.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Data.TYPE, Data.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Status.TYPE, Status.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Progress.TYPE, Progress.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Tracks.TYPE, Tracks.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Menu.TYPE, Menu.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Image.TYPE, Image.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Direct.TYPE, Direct.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(DirectReport.TYPE, DirectReport.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ImageRequest.TYPE, ImageRequest.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Setup.TYPE, Setup.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Watch.TYPE, Watch.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Ack.TYPE, Ack.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Action.TYPE, Action.CODEC);
	}

	/** Server to client: every screen of a dimension. */
	public record Screens(Identifier dimension, int maxViewDistance, List<ScreenInfo> screens) implements CustomPacketPayload {
		public static final Type<Screens> TYPE = new Type<>(MinecraftIptv.id("screens"));
		static final StreamCodec<ByteBuf, Screens> CODEC = StreamCodec.composite(
				Identifier.STREAM_CODEC, Screens::dimension,
				ByteBufCodecs.VAR_INT, Screens::maxViewDistance,
				ScreenInfo.STREAM_CODEC.apply(ByteBufCodecs.list()), Screens::screens,
				Screens::new
		);

		@Override
		public Type<Screens> type() {
			return TYPE;
		}
	}

	/** Server to client: a block of MPEG-TS packets. */
	public record Data(UUID screen, int session, boolean discontinuity, byte[] data) implements CustomPacketPayload {
		public static final Type<Data> TYPE = new Type<>(MinecraftIptv.id("data"));
		static final StreamCodec<ByteBuf, Data> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Data::screen,
				ByteBufCodecs.VAR_INT, Data::session,
				ByteBufCodecs.BOOL, Data::discontinuity,
				ByteBufCodecs.byteArray(MAX_DATA), Data::data,
				Data::new
		);

		@Override
		public Type<Data> type() {
			return TYPE;
		}
	}

	/** Server to client: state of the connection to the IPTV provider. */
	public record Status(UUID screen, int session, StreamStatus status, String detail) implements CustomPacketPayload {
		public static final Type<Status> TYPE = new Type<>(MinecraftIptv.id("status"));
		static final StreamCodec<ByteBuf, Status> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Status::screen,
				ByteBufCodecs.VAR_INT, Status::session,
				ByteBufCodecs.VAR_INT.map(i -> StreamStatus.values()[Math.floorMod(i, StreamStatus.values().length)], StreamStatus::ordinal), Status::status,
				ByteBufCodecs.STRING_UTF8, Status::detail,
				Status::new
		);

		@Override
		public Type<Status> type() {
			return TYPE;
		}
	}

	/**
	 * Server to client: get this YouTube video yourself, instead of receiving {@link Data}. The position follows in {@link Progress}.
	 *
	 * @param video its id
	 */
	public record Direct(UUID screen, int session, String video, boolean live, Optional<MediaTracks.Choice> audio, Optional<MediaTracks.Choice> subtitles)
			implements CustomPacketPayload {
		public static final Type<Direct> TYPE = new Type<>(MinecraftIptv.id("direct"));
		static final StreamCodec<ByteBuf, Direct> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Direct::screen,
				ByteBufCodecs.VAR_INT, Direct::session,
				ByteBufCodecs.stringUtf8(MAX_TEXT), Direct::video,
				ByteBufCodecs.BOOL, Direct::live,
				ByteBufCodecs.optional(MediaTracks.Choice.STREAM_CODEC), Direct::audio,
				ByteBufCodecs.optional(MediaTracks.Choice.STREAM_CODEC), Direct::subtitles,
				Direct::new
		);

		@Override
		public Type<Direct> type() {
			return TYPE;
		}
	}

	/**
	 * Client to server: the video of a {@link Direct} starts now, which the server cannot know.
	 *
	 * @param live whether it is a livestream after all, so it has no duration
	 * @param duration in seconds
	 */
	public record DirectReport(UUID screen, int session, boolean live, int duration, MediaTracks tracks) implements CustomPacketPayload {
		public static final Type<DirectReport> TYPE = new Type<>(MinecraftIptv.id("direct_report"));
		static final StreamCodec<ByteBuf, DirectReport> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, DirectReport::screen,
				ByteBufCodecs.VAR_INT, DirectReport::session,
				ByteBufCodecs.BOOL, DirectReport::live,
				ByteBufCodecs.VAR_INT, DirectReport::duration,
				MediaTracks.CODEC, DirectReport::tracks,
				DirectReport::new
		);

		@Override
		public Type<DirectReport> type() {
			return TYPE;
		}
	}

	/** Client to server: start or stop receiving a screen. */
	public record Watch(UUID screen, int session, boolean watching) implements CustomPacketPayload {
		public static final Type<Watch> TYPE = new Type<>(MinecraftIptv.id("watch"));
		static final StreamCodec<ByteBuf, Watch> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Watch::screen,
				ByteBufCodecs.VAR_INT, Watch::session,
				ByteBufCodecs.BOOL, Watch::watching,
				Watch::new
		);

		@Override
		public Type<Watch> type() {
			return TYPE;
		}
	}

	/** Client to server: these bytes were consumed, more can be sent. */
	public record Ack(UUID screen, int session, int bytes) implements CustomPacketPayload {
		public static final Type<Ack> TYPE = new Type<>(MinecraftIptv.id("ack"));
		static final StreamCodec<ByteBuf, Ack> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Ack::screen,
				ByteBufCodecs.VAR_INT, Ack::session,
				ByteBufCodecs.VAR_INT, Ack::bytes,
				Ack::new
		);

		@Override
		public Type<Ack> type() {
			return TYPE;
		}
	}

	/** Server to client: position in a movie or an episode, in seconds. */
	public record Progress(UUID screen, int position, int duration) implements CustomPacketPayload {
		public static final Type<Progress> TYPE = new Type<>(MinecraftIptv.id("progress"));
		static final StreamCodec<ByteBuf, Progress> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Progress::screen,
				ByteBufCodecs.VAR_INT, Progress::position,
				ByteBufCodecs.VAR_INT, Progress::duration,
				Progress::new
		);

		@Override
		public Type<Progress> type() {
			return TYPE;
		}
	}

	/** Server to client: the languages of what is playing. */
	public record Tracks(UUID screen, MediaTracks tracks) implements CustomPacketPayload {
		public static final Type<Tracks> TYPE = new Type<>(MinecraftIptv.id("tracks"));
		static final StreamCodec<ByteBuf, Tracks> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Tracks::screen,
				MediaTracks.CODEC, Tracks::tracks,
				Tracks::new
		);

		@Override
		public Type<Tracks> type() {
			return TYPE;
		}
	}

	/** Server to client: the menu shown on a screen, or nothing when it is closed. */
	public record Menu(UUID screen, Optional<MenuView> view) implements CustomPacketPayload {
		public static final Type<Menu> TYPE = new Type<>(MinecraftIptv.id("menu"));
		static final StreamCodec<RegistryFriendlyByteBuf, Menu> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Menu::screen,
				ByteBufCodecs.optional(MenuView.CODEC), Menu::view,
				Menu::new
		);

		@Override
		public Type<Menu> type() {
			return TYPE;
		}
	}

	/** Client to server: send a picture of the menu. */
	public record ImageRequest(int image) implements CustomPacketPayload {
		public static final Type<ImageRequest> TYPE = new Type<>(MinecraftIptv.id("image_request"));
		static final StreamCodec<ByteBuf, ImageRequest> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, ImageRequest::image, ImageRequest::new);

		@Override
		public Type<ImageRequest> type() {
			return TYPE;
		}
	}

	/** Server to client: a small PNG or JPEG file, empty when the picture is not available. */
	public record Image(int image, byte[] data) implements CustomPacketPayload {
		public static final Type<Image> TYPE = new Type<>(MinecraftIptv.id("image"));
		static final StreamCodec<ByteBuf, Image> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Image::image,
				ByteBufCodecs.byteArray(Thumbnails.MAX_BYTES), Image::data,
				Image::new
		);

		@Override
		public Type<Image> type() {
			return TYPE;
		}
	}

	/**
	 * Client to server: use this playlist on the wall the player is looking at. Only sent when the player types
	 * {@code /iptv} alone, so that a server cannot ask for the credentials.
	 */
	public record Setup(String url, String username, String password) implements CustomPacketPayload {
		public static final Type<Setup> TYPE = new Type<>(MinecraftIptv.id("setup"));
		static final StreamCodec<ByteBuf, Setup> CODEC = StreamCodec.composite(
				ByteBufCodecs.stringUtf8(MAX_ADDRESS), Setup::url,
				ByteBufCodecs.stringUtf8(MAX_ADDRESS), Setup::username,
				ByteBufCodecs.stringUtf8(MAX_ADDRESS), Setup::password,
				Setup::new
		);

		@Override
		public Type<Setup> type() {
			return TYPE;
		}

		@Override
		public String toString() {
			return "Setup";
		}
	}

	/** Client to server: the player used the screen. */
	public record Action(UUID screen, ScreenAction action, int revision, int value, String text) implements CustomPacketPayload {
		public static final Type<Action> TYPE = new Type<>(MinecraftIptv.id("action"));
		static final StreamCodec<ByteBuf, Action> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Action::screen,
				ScreenAction.CODEC, Action::action,
				ByteBufCodecs.VAR_INT, Action::revision,
				ByteBufCodecs.VAR_INT, Action::value,
				ByteBufCodecs.stringUtf8(MAX_TEXT), Action::text,
				Action::new
		);

		@Override
		public Type<Action> type() {
			return TYPE;
		}
	}
}
