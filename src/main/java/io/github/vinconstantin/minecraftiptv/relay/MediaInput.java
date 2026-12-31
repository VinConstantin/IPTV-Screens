package io.github.vinconstantin.minecraftiptv.relay;

import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avformat.*;
import static org.bytedeco.ffmpeg.global.avutil.*;

import java.io.IOException;

import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVIOContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.avformat.Read_packet_Pointer_BytePointer_int;
import org.bytedeco.ffmpeg.avformat.Seek_Pointer_long_int;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.Pointer;
import org.bytedeco.javacpp.PointerPointer;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;

/** One file, opened by FFmpeg, and the next packet of it. Used by a single thread. */
final class MediaInput implements AutoCloseable {
	private static final int IO_ERROR = -5;
	/** AVFMT_FLAG_GENPTS, which the Java bindings do not define. */
	private static final int FLAG_GENERATE_PTS = 0x0001;
	private static final int READ_BUFFER = 128 * 1024;
	/** Longest usual time between two pictures where playback can start, in seconds. */
	private static final double MAX_PICTURE_GAP = 15;

	private final HttpFile file;
	private final AVFormatContext context;
	private final AVIOContext io;
	private final AVPacket packet = av_packet_alloc();
	// Fields, so they stay reachable for as long as native code uses them.
	private final Read_packet_Pointer_BytePointer_int reader;
	private final Seek_Pointer_long_int seeker;
	private boolean opened;
	private boolean loaded;
	private boolean ended;
	private IOException readError;

	/** @param file closed by its owner */
	MediaInput(HttpFile file) throws IOException {
		this.file = file;
		byte[] transfer = new byte[READ_BUFFER];
		reader = new Read_packet_Pointer_BytePointer_int() {
			@Override
			public int call(Pointer opaque, BytePointer target, int size) {
				try {
					int count = file.read(transfer, Math.min(size, transfer.length));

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
		seeker = new Seek_Pointer_long_int() {
			@Override
			public long call(Pointer opaque, long offset, int whence) {
				if ((whence & AVSEEK_SIZE) != 0) {
					return file.size();
				}

				try {
					long target = switch (whence & 3) {
						case 0 -> offset;
						case 1 -> file.position() + offset;
						default -> file.size() + offset;
					};

					if (target < 0) {
						return IO_ERROR;
					}

					file.seek(target);
					return target;
				} catch (IOException e) {
					readError = e;
					return IO_ERROR;
				}
			}
		};
		io = avio_alloc_context(new BytePointer(av_malloc(READ_BUFFER)), READ_BUFFER, 0, null, reader, null, file.isSeekable() ? seeker : null);
		context = avformat_alloc_context();
		context.pb(io);
		// Some AVI files have no presentation times.
		context.flags(context.flags() | FLAG_GENERATE_PTS);

		try {
			// On failure this frees the context.
			opened = avformat_open_input(context, (String) null, null, null) >= 0;

			if (!opened || avformat_find_stream_info(context, (PointerPointer<?>) null) < 0) {
				throw failure("This video file cannot be read");
			}
		} catch (IOException | RuntimeException e) {
			close();
			throw e;
		}
	}

	AVFormatContext context() {
		return context;
	}

	AVStream stream(int index) {
		return context.streams(index);
	}

	boolean isSeekable() {
		return file.isSeekable();
	}

	/** The packet read by {@link #load}, until {@link #release}. */
	AVPacket packet() {
		return packet;
	}

	/** Reads the next packet unless there is already one. Returns false at the end of the file. */
	boolean load() throws IOException {
		if (loaded || ended) {
			return loaded;
		}

		int result = av_read_frame(context, packet);

		if (result >= 0) {
			loaded = true;
		} else if (readError != null) {
			throw readError;
		} else if (result == AVERROR_EOF) {
			ended = true;
		} else {
			throw new PlaylistException("This video file is damaged");
		}

		return loaded;
	}

	/** When the loaded packet is needed, in seconds, or NaN when it does not say. */
	double time() {
		long time = packet.dts() == AV_NOPTS_VALUE ? packet.pts() : packet.dts();
		return time == AV_NOPTS_VALUE ? Double.NaN : time * av_q2d(stream(packet.stream_index()).time_base());
	}

	/** Call it when the packet was used, even if its content was given to somebody else. */
	void release() {
		if (loaded) {
			av_packet_unref(packet);
			loaded = false;
		}
	}

	/** Continues from the last picture before this time. Returns false when that is not possible. */
	boolean seek(double seconds) {
		release();
		ended = false;
		return av_seek_frame(context, -1, (long) (seconds * AV_TIME_BASE), AVSEEK_FLAG_BACKWARD) >= 0;
	}

	/**
	 * Same as {@link #seek}, for a file with a picture. In a fragmented MP4, FFmpeg can land near the beginning when the time
	 * is exactly where a fragment starts, but not when it is slightly earlier.
	 */
	boolean seekPicture(double seconds) throws IOException {
		for (double earlier : new double[] {0, 0.5, 2}) {
			if (!seek(seconds - earlier)) {
				return false;
			}

			if (!load() || Double.isNaN(time()) || seconds - time() < MAX_PICTURE_GAP) {
				return true;
			}
		}

		return true;
	}

	IOException failure(String message) {
		return readError != null ? readError : new PlaylistException(message);
	}

	@Override
	public void close() {
		av_packet_free(packet);

		if (opened) {
			avformat_close_input(context);
		}

		// FFmpeg may have replaced the buffer it was given.
		av_free(io.buffer());
		avio_context_free(io);
		reader.close();
		seeker.close();
	}
}
