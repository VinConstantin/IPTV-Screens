package io.github.vinconstantin.minecraftiptv.relay;

import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avformat.*;
import static org.bytedeco.ffmpeg.global.avutil.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Consumer;

import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVIOContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.avformat.Read_packet_Pointer_BytePointer_int;
import org.bytedeco.ffmpeg.avformat.Seek_Pointer_long_int;
import org.bytedeco.ffmpeg.avformat.Write_packet_Pointer_BytePointer_int;
import org.bytedeco.ffmpeg.avutil.AVRational;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.Pointer;
import org.bytedeco.javacpp.PointerPointer;

import io.github.vinconstantin.minecraftiptv.media.Natives;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;

/**
 * Turns a movie file (MKV, MP4, AVI...) into a live-like MPEG-TS stream, so that several players can watch it in sync
 * and join at any time. The compressed video is only repackaged, never re-encoded, which costs very little CPU.
 */
final class FileSource implements StreamSource {
	private static final int PACKET = 188;
	private static final int BLOCK = PACKET * 170;
	/** How much is sent in advance, to fill the buffer of the viewers. */
	private static final double MAX_LEAD_SECONDS = 8;
	private static final double MAX_LEAD_BYTES = 10 * 1024 * 1024;
	private static final int IO_ERROR = -5;
	/** AVFMT_FLAG_GENPTS, which the Java bindings do not define. */
	private static final int FLAG_GENERATE_PTS = 0x0001;
	private static final int READ_BUFFER = 128 * 1024;

	private static final Set<Integer> VIDEO_CODECS = Set.of(AV_CODEC_ID_H264, AV_CODEC_ID_HEVC, AV_CODEC_ID_MPEG1VIDEO,
			AV_CODEC_ID_MPEG2VIDEO, AV_CODEC_ID_MPEG4);
	private static final Set<Integer> AUDIO_CODECS = Set.of(AV_CODEC_ID_AAC, AV_CODEC_ID_AC3, AV_CODEC_ID_EAC3, AV_CODEC_ID_MP2,
			AV_CODEC_ID_MP3, AV_CODEC_ID_DTS, AV_CODEC_ID_OPUS, AV_CODEC_ID_TRUEHD);

	private final String url;
	private final FileSession session;
	private volatile boolean closed;
	private volatile HttpFile file;
	private final byte[] block = new byte[BLOCK];
	private int filled;
	private IOException readError;

	FileSource(String url, FileSession session) {
		this.url = url;
		this.session = session;
	}

	@Override
	public void run(Consumer<byte[]> output) throws Exception {
		if (!Natives.load().get()) {
			throw new PlaylistException("FFmpeg does not work on this server, so movies cannot be played");
		}

		try (HttpFile opened = new HttpFile(url)) {
			file = opened;

			if (!closed) {
				remux(opened, output);
			}
		} catch (IOException e) {
			if (!closed) {
				throw Http.sanitize(e);
			}
		}
	}

	@Override
	public void close() {
		closed = true;
		HttpFile current = file;

		if (current != null) {
			current.close();
		}
	}

	private void remux(HttpFile input, Consumer<byte[]> output) throws IOException, InterruptedException {
		byte[] transfer = new byte[READ_BUFFER];
		// The callbacks are local variables so they stay reachable for as long as native code uses them.
		Read_packet_Pointer_BytePointer_int reader = new Read_packet_Pointer_BytePointer_int() {
			@Override
			public int call(Pointer opaque, BytePointer target, int size) {
				try {
					int count = closed ? -1 : input.read(transfer, Math.min(size, transfer.length));

					if (count <= 0) {
						return AVERROR_EOF;
					}

					target.put(transfer, 0, count);
					return count;
				} catch (IOException e) {
					readError = e;
					return IO_ERROR;
				}
			}
		};
		Seek_Pointer_long_int seeker = new Seek_Pointer_long_int() {
			@Override
			public long call(Pointer opaque, long offset, int whence) {
				if ((whence & AVSEEK_SIZE) != 0) {
					return input.size();
				}

				try {
					long target = switch (whence & 3) {
						case 0 -> offset;
						case 1 -> input.position() + offset;
						default -> input.size() + offset;
					};

					if (target < 0) {
						return IO_ERROR;
					}

					input.seek(target);
					return target;
				} catch (IOException e) {
					readError = e;
					return IO_ERROR;
				}
			}
		};
		Write_packet_Pointer_BytePointer_int writer = new Write_packet_Pointer_BytePointer_int() {
			@Override
			public int call(Pointer opaque, BytePointer source, int size) {
				int done = 0;

				while (done < size) {
					int count = Math.min(size - done, BLOCK - filled);
					source.position(done).get(block, filled, count);
					filled += count;
					done += count;

					if (filled == BLOCK) {
						if (!closed) {
							output.accept(block.clone());
						}

						filled = 0;
					}
				}

				source.position(0);
				return size;
			}
		};
		AVIOContext inputIo = avio_alloc_context(new BytePointer(av_malloc(READ_BUFFER)), READ_BUFFER, 0, null, reader, null,
				input.isSeekable() ? seeker : null);
		AVIOContext outputIo = avio_alloc_context(new BytePointer(av_malloc(BLOCK)), BLOCK, 1, null, null, writer, null);
		AVFormatContext source = avformat_alloc_context();
		AVFormatContext target = new AVFormatContext(null);
		AVPacket packet = av_packet_alloc();
		boolean opened = false;

		try {
			source.pb(inputIo);
			// Some AVI files have no presentation times.
			source.flags(source.flags() | FLAG_GENERATE_PTS);

			// On failure this frees the context.
			opened = avformat_open_input(source, (String) null, null, null) >= 0;

			if (!opened || avformat_find_stream_info(source, (PointerPointer<?>) null) < 0) {
				throw failure("This video file cannot be read");
			}

			int video = findStream(source, AVMEDIA_TYPE_VIDEO, VIDEO_CODECS);
			int audio = findStream(source, AVMEDIA_TYPE_AUDIO, AUDIO_CODECS);

			if (video < 0) {
				int any = av_find_best_stream(source, AVMEDIA_TYPE_VIDEO, -1, -1, (PointerPointer<?>) null, 0);
				throw new PlaylistException(any < 0 ? "This file contains no video"
						: "Unsupported video format (" + avcodec_get_name(source.streams(any).codecpar().codec_id()).getString() + ")");
			}

			check(avformat_alloc_output_context2(target, null, "mpegts", (String) null));
			target.pb(outputIo);
			addStream(target, source.streams(video));

			if (audio >= 0) {
				addStream(target, source.streams(audio));
			}

			check(avformat_write_header(target, (PointerPointer<?>) null));
			long startTime = source.start_time() == AV_NOPTS_VALUE ? 0 : source.start_time();
			double duration = source.duration() == AV_NOPTS_VALUE ? 0 : Math.max(0, source.duration() / (double) AV_TIME_BASE);
			session.setDuration(duration);

			if (session.position() > 1 && input.isSeekable()
					&& av_seek_frame(source, -1, startTime + (long) (session.position() * AV_TIME_BASE), AVSEEK_FLAG_BACKWARD) < 0) {
				throw failure("Could not jump to this position");
			}

			double bitRate = Math.max(source.bit_rate(), 500_000);
			copy(source, target, packet, video, audio, startTime / (double) AV_TIME_BASE, Math.clamp(MAX_LEAD_BYTES * 8 / bitRate, 2, MAX_LEAD_SECONDS));
			av_write_trailer(target);
			avio_flush(outputIo);

			if (filled >= PACKET && !closed) {
				output.accept(Arrays.copyOf(block, filled - filled % PACKET));
			}
		} finally {
			av_packet_free(packet);

			if (opened) {
				avformat_close_input(source);
			}

			if (!target.isNull()) {
				avformat_free_context(target);
			}

			free(inputIo);
			free(outputIo);
			reader.close();
			seeker.close();
			writer.close();
		}
	}

	private void copy(AVFormatContext source, AVFormatContext target, AVPacket packet, int video, int audio, double startTime, double lead)
			throws IOException, InterruptedException {
		AVRational videoIn = source.streams(video).time_base();
		AVRational videoOut = target.streams(0).time_base();
		AVRational audioIn = audio < 0 ? null : source.streams(audio).time_base();
		AVRational audioOut = audio < 0 ? null : target.streams(1).time_base();
		double firstTime = Double.NaN;
		double lastTime = 0;
		long startedAt = 0;
		int result;

		while ((result = av_read_frame(source, packet)) >= 0 && !closed) {
			boolean isVideo = packet.stream_index() == video;

			if (!isVideo && packet.stream_index() != audio) {
				av_packet_unref(packet);
				continue;
			}

			AVRational in = isVideo ? videoIn : audioIn;
			AVRational out = isVideo ? videoOut : audioOut;

			if (packet.dts() == AV_NOPTS_VALUE) {
				packet.dts(packet.pts());
			}

			if (packet.dts() == AV_NOPTS_VALUE) {
				av_packet_unref(packet);
				continue;
			}

			double time = packet.dts() * av_q2d(in) - startTime;

			if (Double.isNaN(firstTime)) {
				firstTime = time;
				startedAt = System.nanoTime();
			}

			lastTime = Math.max(lastTime, time);
			await(firstTime, startedAt, time - lead);

			// Start one second after zero: with B-frames the first decoding times are below the first picture.
			long offset = Math.round((1 - firstTime - startTime) / av_q2d(in));
			packet.dts(packet.dts() + offset);

			if (packet.pts() != AV_NOPTS_VALUE) {
				packet.pts(packet.pts() + offset);
			}

			av_packet_rescale_ts(packet, in, out);
			packet.stream_index(isVideo ? 0 : 1);
			packet.pos(-1);
			// Takes ownership of the content. A single bad packet is not a reason to stop.
			av_interleaved_write_frame(target, packet);
		}

		if (closed) {
			return;
		} else if (readError != null) {
			throw readError;
		} else if (result != AVERROR_EOF) {
			throw new PlaylistException("This video file is damaged");
		}

		// Everything was sent in advance: the end is when the viewers reach it.
		av_interleaved_write_frame(target, null);
		avio_flush(target.pb());

		if (!Double.isNaN(firstTime)) {
			await(firstTime, startedAt, lastTime);
		}
	}

	/** Waits until playback reaches the given time, while keeping the session up to date. */
	private void await(double firstTime, long startedAt, double time) throws InterruptedException {
		while (!closed) {
			double now = firstTime + (System.nanoTime() - startedAt) / 1e9;
			session.setPosition(Math.max(0, now));

			if (time <= now) {
				return;
			}

			Thread.sleep(Math.clamp((long) ((time - now) * 1000), 1, 100));
		}
	}

	private static int findStream(AVFormatContext context, int type, Set<Integer> codecs) {
		int best = av_find_best_stream(context, type, -1, -1, (PointerPointer<?>) null, 0);

		if (best >= 0 && codecs.contains(context.streams(best).codecpar().codec_id())) {
			return best;
		}

		for (int i = 0; i < context.nb_streams(); i++) {
			AVStream stream = context.streams(i);
			boolean picture = (stream.disposition() & AV_DISPOSITION_ATTACHED_PIC) != 0;

			if (stream.codecpar().codec_type() == type && !picture && codecs.contains(stream.codecpar().codec_id())) {
				return i;
			}
		}

		return -1;
	}

	private static void addStream(AVFormatContext target, AVStream source) throws PlaylistException {
		AVStream stream = avformat_new_stream(target, null);
		check(avcodec_parameters_copy(stream.codecpar(), source.codecpar()));
		stream.codecpar().codec_tag(0);
		stream.time_base(source.time_base());
	}

	private IOException failure(String message) {
		return readError != null ? readError : new PlaylistException(message);
	}

	private static void check(int result) throws PlaylistException {
		if (result < 0) {
			throw new PlaylistException("This video cannot be converted (" + result + ")");
		}
	}

	private static void free(AVIOContext io) {
		// FFmpeg may have replaced the buffer it was given.
		av_free(io.buffer());
		avio_context_free(io);
	}
}
