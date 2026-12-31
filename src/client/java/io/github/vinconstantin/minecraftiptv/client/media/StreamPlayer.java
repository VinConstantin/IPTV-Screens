package io.github.vinconstantin.minecraftiptv.client.media;

import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avformat.*;
import static org.bytedeco.ffmpeg.global.avutil.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

import org.bytedeco.ffmpeg.avcodec.AVCodec;
import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVIOContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.avformat.Read_packet_Pointer_BytePointer_int;
import org.bytedeco.ffmpeg.avutil.AVDictionaryEntry;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.avutil.AVRational;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.Pointer;
import org.bytedeco.javacpp.PointerPointer;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;
import io.github.vinconstantin.minecraftiptv.relay.SubtitleCue;

/**
 * Plays one MPEG-TS stream: a demuxer thread feeds a video and an audio thread. Sound goes straight to the sound
 * card, pictures are picked up by the render thread with {@link #pollFrame}.
 */
public final class StreamPlayer implements AutoCloseable {
	/** AVFMT_FLAG_CUSTOM_IO, which the Java bindings do not define. */
	private static final int FLAG_CUSTOM_IO = 0x0080;
	private static final int IO_BUFFER = 64 * 1024;
	/** Compressed data kept in memory. When full, the server is no longer acknowledged and slows down. */
	private static final long MAX_QUEUED_BYTES = 48L * 1024 * 1024;
	private static final int SAMPLE_RATE = 48_000;
	private static final int BYTES_PER_SAMPLE = 4;
	private static final int LINE_SAMPLES = SAMPLE_RATE / 5;
	/** A larger difference between picture and clock is a jump in the stream, not a delay. */
	private static final double DISCONTINUITY_SECONDS = 10;
	private static final double LATE_SECONDS = 0.1;

	private final ByteFeed feed = new ByteFeed();
	private final PlaybackClock clock = new PlaybackClock();
	private final AtomicReference<VideoFrame> latest = new AtomicReference<>();
	private final ArrayBlockingQueue<VideoFrame> recycled = new ArrayBlockingQueue<>(3);
	private final double bufferSeconds;
	private volatile int maxHeight;
	private volatile float leftVolume;
	private volatile float rightVolume;
	private volatile boolean closed;
	private volatile boolean ended;
	/** Whether the audio thread is responsible for the clock. */
	private volatile boolean audioClock;
	private volatile long playedSamples;
	private final int wantedAudio;
	private final SubtitleQueue subtitles = new SubtitleQueue();
	private volatile List<MediaTracks.Track> audioTracks = List.of();
	private volatile int selectedAudio = -1;

	/** @param audio number of the audio track, or -1 for the best one */
	public StreamPlayer(int maxHeight, double bufferSeconds, int audio) {
		this.wantedAudio = audio;
		this.maxHeight = maxHeight;
		this.bufferSeconds = bufferSeconds;
		thread("demux", this::demux);
	}

	private static Thread thread(String name, Runnable task) {
		return Thread.ofPlatform().daemon().name("iptv-" + name).start(task);
	}

	public void feed(byte[] data) {
		feed.add(data);
	}

	public int takeConsumed() {
		return feed.takeConsumed();
	}

	public void setMaxHeight(int maxHeight) {
		this.maxHeight = maxHeight;
	}

	public void setVolume(float left, float right) {
		leftVolume = left;
		rightVolume = right;
	}

	/** The newest picture if there is one since the last call. Give it back with {@link #recycle}. */
	public VideoFrame pollFrame() {
		return latest.getAndSet(null);
	}

	public void recycle(VideoFrame frame) {
		recycled.offer(frame);
	}

	/** True when this player stopped by itself, because the stream ended or cannot be decoded. */
	public boolean hasEnded() {
		return ended;
	}

	public boolean isClosed() {
		return closed;
	}

	/** Empty until the stream was analyzed. */
	public List<MediaTracks.Track> audioTracks() {
		return audioTracks;
	}

	public int selectedAudio() {
		return selectedAudio;
	}

	/** What to show over the current picture. */
	public List<Subtitle> subtitles() {
		double now = clock.now();
		return Double.isNaN(now) ? List.of() : subtitles.at(now);
	}

	/** Number of audio samples sent to the sound card so far. */
	public long playedSamples() {
		return playedSamples;
	}

	/** Returns immediately; the threads release their native memory on their own. */
	@Override
	public void close() {
		closed = true;
		feed.close();
	}

	private void demux() {
		AVFormatContext format = avformat_alloc_context();
		byte[] transfer = new byte[IO_BUFFER];
		// Local variables keep the callback reachable for as long as native code uses it.
		Read_packet_Pointer_BytePointer_int reader = new Read_packet_Pointer_BytePointer_int() {
			@Override
			public int call(Pointer opaque, BytePointer target, int size) {
				int count = feed.read(transfer, Math.min(size, transfer.length));

				if (count <= 0) {
					return AVERROR_EOF;
				}

				target.put(transfer, 0, count);
				return count;
			}
		};
		AVIOContext io = avio_alloc_context(new BytePointer(av_malloc(IO_BUFFER)), IO_BUFFER, 0, null, reader, null, null);
		AVPacket packet = av_packet_alloc();
		PacketQueue video = null;
		PacketQueue audio = null;
		Thread videoThread = null;
		Thread audioThread = null;
		boolean opened = false;

		try {
			format.pb(io);
			format.flags(format.flags() | FLAG_CUSTOM_IO);
			format.probesize(5_000_000);
			format.max_analyze_duration(3L * AV_TIME_BASE);
			// On failure this frees the format context.
			int result = avformat_open_input(format, (String) null, av_find_input_format("mpegts"), null);

			if (result < 0) {
				format = null;
				throw new IllegalStateException("cannot open the stream (" + result + ")");
			}

			opened = true;

			if (avformat_find_stream_info(format, (PointerPointer<?>) null) < 0) {
				throw new IllegalStateException("cannot analyze the stream");
			}

			int videoIndex = av_find_best_stream(format, AVMEDIA_TYPE_VIDEO, -1, -1, (PointerPointer<?>) null, 0);
			int audioIndex = findAudio(format, videoIndex);
			int subtitleIndex = findSubtitles(format);
			AVCodecContext videoCodec = videoIndex < 0 ? null : openCodec(format.streams(videoIndex));
			AVCodecContext audioCodec = audioIndex < 0 ? null : openCodec(format.streams(audioIndex));

			if (videoCodec == null && audioCodec == null) {
				throw new IllegalStateException("no supported video or audio");
			}

			audioClock = audioCodec != null;

			if (videoCodec != null) {
				AVRational timeBase = format.streams(videoIndex).time_base();
				PacketQueue queue = new PacketQueue(av_q2d(timeBase));
				int num = timeBase.num();
				int den = timeBase.den();
				video = queue;
				videoThread = thread("video", () -> guard("video", () -> playVideo(videoCodec, queue, num, den), videoCodec, queue));
			}

			if (audioCodec != null) {
				AVRational timeBase = format.streams(audioIndex).time_base();
				PacketQueue queue = new PacketQueue(av_q2d(timeBase));
				int num = timeBase.num();
				int den = timeBase.den();
				audio = queue;
				audioThread = thread("audio", () -> guard("audio", () -> playAudio(audioCodec, queue, num, den), audioCodec, queue));
			}

			while (!closed && av_read_frame(format, packet) >= 0) {
				if (packet.stream_index() == videoIndex && video != null) {
					video.add(packet);
				} else if (packet.stream_index() == audioIndex && audio != null) {
					audio.add(packet);
				} else if (packet.stream_index() == subtitleIndex && packet.pts() != AV_NOPTS_VALUE) {
					readSubtitle(packet, packet.pts() * av_q2d(format.streams(subtitleIndex).time_base()));
				}

				av_packet_unref(packet);

				while (!closed && (video == null ? 0 : video.bytes()) + (audio == null ? 0 : audio.bytes()) > MAX_QUEUED_BYTES) {
					Thread.sleep(10);
				}
			}
		} catch (Exception e) {
			if (!closed) {
				MinecraftIptv.LOGGER.warn("Playback failed: {}", e.getMessage());
			}
		} finally {
			finish(video, videoThread);
			finish(audio, audioThread);
			feed.close();
			ended = true;
			av_packet_free(packet);

			if (opened) {
				avformat_close_input(format);
			}

			// FFmpeg may have replaced the buffer it was given.
			av_free(io.buffer());
			avio_context_free(io);
			reader.close();
		}
	}

	private int findAudio(AVFormatContext format, int videoIndex) {
		int best = av_find_best_stream(format, AVMEDIA_TYPE_AUDIO, -1, videoIndex, (PointerPointer<?>) null, 0);
		List<Integer> streams = new ArrayList<>();
		List<MediaTracks.Track> tracks = new ArrayList<>();

		for (int i = 0; i < format.nb_streams(); i++) {
			if (format.streams(i).codecpar().codec_type() == AVMEDIA_TYPE_AUDIO) {
				AVDictionaryEntry language = av_dict_get(format.streams(i).metadata(), "language", null, 0);
				streams.add(i);
				tracks.add(new MediaTracks.Track(language == null || language.isNull() ? "" : language.value().getString(), ""));
			}
		}

		int chosen = wantedAudio >= 0 && wantedAudio < streams.size() ? streams.get(wantedAudio) : best;
		selectedAudio = streams.indexOf(chosen);
		audioTracks = List.copyOf(tracks);
		return chosen;
	}

	/** The data stream that the server adds next to a movie. */
	private static int findSubtitles(AVFormatContext format) {
		for (int i = 0; i < format.nb_streams(); i++) {
			if (format.streams(i).codecpar().codec_id() == AV_CODEC_ID_SMPTE_KLV) {
				return i;
			}
		}

		return -1;
	}

	private void readSubtitle(AVPacket packet, double time) {
		byte[] content = new byte[packet.size()];
		packet.data().get(content, 0, content.length);

		try {
			subtitles.add(time, SubtitleCue.decode(content));
		} catch (IOException e) {
			// Channels can carry something else in such a stream.
		}
	}

	private void finish(PacketQueue queue, Thread thread) {
		if (queue != null) {
			if (closed) {
				queue.close();
			} else {
				queue.finish();
			}
		}

		while (thread != null && thread.isAlive()) {
			try {
				thread.join(100);

				if (closed) {
					queue.close();
				}
			} catch (InterruptedException e) {
				closed = true;
				queue.close();
			}
		}
	}

	private static AVCodecContext openCodec(AVStream stream) {
		AVCodec codec = avcodec_find_decoder(stream.codecpar().codec_id());

		if (codec == null) {
			return null;
		}

		AVCodecContext context = avcodec_alloc_context3(codec);
		avcodec_parameters_to_context(context, stream.codecpar());
		context.pkt_timebase(stream.time_base());

		if (stream.codecpar().codec_type() == AVMEDIA_TYPE_VIDEO) {
			context.thread_count(Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4));
		}

		if (avcodec_open2(context, codec, (PointerPointer<?>) null) < 0) {
			avcodec_free_context(context);
			return null;
		}

		return context;
	}

	private void guard(String name, Runnable task, AVCodecContext codec, PacketQueue queue) {
		try {
			task.run();
		} catch (Exception e) {
			MinecraftIptv.LOGGER.warn("The {} decoder stopped", name, e);
		} finally {
			// Also discards the packets that arrive from now on.
			queue.close();
			avcodec_free_context(codec);
		}
	}

	private void playVideo(AVCodecContext codec, PacketQueue queue, int timeBaseNum, int timeBaseDen) {
		AVFrame decoded = av_frame_alloc();
		AVFrame filtered = av_frame_alloc();
		FilterGraph filter = null;
		String filterKey = "";
		boolean waitForKeyframe = true;
		int skippedPackets = 0;
		long lastShown = 0;

		try {
			AVPacket packet;

			while ((packet = queue.take()) != null) {
				// Joining a live stream between two keyframes would show garbage.
				if (waitForKeyframe && (packet.flags() & AV_PKT_FLAG_KEY) == 0 && skippedPackets++ < 1000) {
					av_packet_free(packet);
					continue;
				}

				waitForKeyframe = false;
				skippedPackets = 0;
				avcodec_send_packet(codec, packet);
				av_packet_free(packet);

				while (!closed && avcodec_receive_frame(codec, decoded) >= 0) {
					double time = decoded.best_effort_timestamp() == AV_NOPTS_VALUE
							? Double.NaN : (double) decoded.best_effort_timestamp() * timeBaseNum / timeBaseDen;
					double late = awaitTime(time, queue);

					if (late > 3 && late < DISCONTINUITY_SECONDS) {
						// This computer cannot keep up: jump to the next keyframe.
						waitForKeyframe = true;
					}

					if (late > LATE_SECONDS && late < DISCONTINUITY_SECONDS && System.nanoTime() - lastShown < 250_000_000L) {
						av_frame_unref(decoded);
						continue;
					}

					int[] size = outputSize(decoded, maxHeight);
					String key = decoded.width() + "x" + decoded.height() + ":" + decoded.format() + ":" + decoded.colorspace()
							+ ":" + decoded.color_range() + ">" + size[0] + "x" + size[1];

					if (filter == null || !key.equals(filterKey)) {
						if (filter != null) {
							filter.close();
							filter = null;
						}

						filter = videoFilter(decoded, size[0], size[1], timeBaseNum, timeBaseDen);
						filterKey = key;
					}

					decoded.pts(decoded.best_effort_timestamp());

					if (filter.send(decoded)) {
						while (filter.receive(filtered)) {
							publish(filtered);
							lastShown = System.nanoTime();
							av_frame_unref(filtered);
						}
					}

					av_frame_unref(decoded);
				}
			}
		} finally {
			if (filter != null) {
				filter.close();
			}

			av_frame_free(decoded);
			av_frame_free(filtered);
		}
	}

	/** Size of the texture: the displayed proportions, no larger than the source or the user's limit. */
	static int[] outputSize(int width, int height, int aspectNum, int aspectDen, int maxHeight) {
		double pixelAspect = aspectNum > 0 && aspectDen > 0 ? (double) aspectNum / aspectDen : 1;
		int outputHeight = Math.max(2, Math.min(height, maxHeight));
		int outputWidth = (int) Math.round(width * pixelAspect * outputHeight / height / 2) * 2;
		return new int[] {Math.clamp(outputWidth, 2, 4096), outputHeight};
	}

	private static int[] outputSize(AVFrame frame, int maxHeight) {
		AVRational aspect = frame.sample_aspect_ratio();
		return outputSize(frame.width(), frame.height(), aspect.num(), aspect.den(), maxHeight);
	}

	private static FilterGraph videoFilter(AVFrame frame, int width, int height, int timeBaseNum, int timeBaseDen) {
		String source = String.format(Locale.ROOT, "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=1/1:colorspace=%d:range=%d",
				frame.width(), frame.height(), frame.format(), timeBaseNum, timeBaseDen, frame.colorspace(), frame.color_range());
		// Untagged HD channels use BT.709, while FFmpeg would assume BT.601.
		String matrix = frame.colorspace() == AVCOL_SPC_UNSPECIFIED && frame.height() >= 720 ? ":in_color_matrix=bt709" : "";
		return new FilterGraph(false, source, String.format(Locale.ROOT,
				"bwdif=mode=send_frame:deint=interlaced,scale=%d:%d:flags=bilinear%s,format=rgba", width, height, matrix));
	}

	/** Waits until a picture is due and returns how late it is, in seconds. */
	private double awaitTime(double time, PacketQueue queue) {
		if (Double.isNaN(time)) {
			return 0;
		}

		long started = System.nanoTime();

		while (!closed) {
			double now = clock.now();
			double waited = (System.nanoTime() - started) / 1e9;

			if (Double.isNaN(now)) {
				if (audioClock && waited < 5 + bufferSeconds) {
					sleep(5);
					continue;
				}

				// No sound: the first picture starts the clock.
				queue.awaitSeconds(bufferSeconds);
				audioClock = false;
				clock.setFromSystem(time);
				return 0;
			}

			double early = time - now;

			if (Math.abs(early) > DISCONTINUITY_SECONDS) {
				if (!audioClock) {
					clock.setFromSystem(time);
				} else if (waited < 0.04) {
					// The audio thread will reach the same jump soon; keep a sane pace meanwhile.
					sleep(5);
					continue;
				}

				return 0;
			}

			if (early <= 0) {
				if (!audioClock && early < -1 && queue.isEmpty()) {
					// The network was late: rebuild the buffer instead of rushing through what follows.
					queue.awaitSeconds(bufferSeconds);
					clock.setFromSystem(time);
					return 0;
				}

				return -early;
			}

			if (waited > 5 + bufferSeconds) {
				return 0;
			}

			sleep(Math.clamp((long) (early * 1000), 1, 10));
		}

		return 0;
	}

	private void publish(AVFrame frame) {
		int width = frame.width();
		int height = frame.height();
		int rowBytes = width * 4;
		VideoFrame target = recycled.poll();

		if (target == null || target.width() != width || target.height() != height) {
			target = new VideoFrame(ByteBuffer.allocateDirect(rowBytes * height), width, height);
		}

		ByteBuffer pixels = target.pixels().clear();
		int stride = frame.linesize(0);
		ByteBuffer source = new BytePointer(frame.data(0)).capacity((long) stride * (height - 1) + rowBytes).asByteBuffer();

		if (stride == rowBytes) {
			pixels.put(source);
		} else {
			for (int y = 0; y < height; y++) {
				pixels.put(y * rowBytes, source, y * stride, rowBytes);
			}
		}

		pixels.clear();
		VideoFrame unused = latest.getAndSet(target);

		if (unused != null) {
			recycled.offer(unused);
		}
	}

	private void playAudio(AVCodecContext codec, PacketQueue queue, int timeBaseNum, int timeBaseDen) {
		SourceDataLine line = openLine();

		if (line == null) {
			audioClock = false;
			AVPacket packet;

			while ((packet = queue.take()) != null) {
				av_packet_free(packet);
			}

			return;
		}

		AVFrame decoded = av_frame_alloc();
		AVFrame filtered = av_frame_alloc();
		FilterGraph filter = null;
		String filterKey = "";
		byte[] samples = new byte[0];
		long written = 0;
		float[] volume = {leftVolume, rightVolume};

		try {
			line.start();
			queue.awaitSeconds(bufferSeconds);
			AVPacket packet;

			while (true) {
				if (queue.isEmpty() && !closed) {
					// Ran dry: wait for a comfortable amount of data rather than stuttering.
					queue.awaitSeconds(bufferSeconds);
				}

				packet = queue.take();

				if (packet == null) {
					break;
				}

				avcodec_send_packet(codec, packet);
				av_packet_free(packet);

				while (!closed && avcodec_receive_frame(codec, decoded) >= 0) {
					String layout = channelLayout(decoded);
					String key = decoded.sample_rate() + ":" + decoded.format() + ":" + layout;

					if (filter == null || !key.equals(filterKey)) {
						if (filter != null) {
							filter.close();
							filter = null;
						}

						filter = new FilterGraph(true, String.format(Locale.ROOT, "time_base=%d/%d:sample_rate=%d:sample_fmt=%s:channel_layout=%s",
								timeBaseNum, timeBaseDen, decoded.sample_rate(), av_get_sample_fmt_name(decoded.format()).getString(), layout),
								"aresample=" + SAMPLE_RATE + ",aformat=sample_fmts=s16:channel_layouts=stereo");
						filterKey = key;
					}

					decoded.pts(decoded.best_effort_timestamp());

					if (filter.send(decoded)) {
						while (!closed && filter.receive(filtered)) {
							int count = filtered.nb_samples();
							int length = count * BYTES_PER_SAMPLE;

							if (samples.length < length) {
								samples = new byte[length];
							}

							new BytePointer(filtered.data(0)).capacity(length).get(samples, 0, length);
							applyVolume(samples, count, volume);
							written += line.write(samples, 0, length) / BYTES_PER_SAMPLE;
							playedSamples = written;

							if (filtered.pts() != AV_NOPTS_VALUE) {
								double end = filtered.pts() * filter.outputTimeBase() + (double) count / SAMPLE_RATE;
								long pending = Math.clamp(written - line.getLongFramePosition(), 0, LINE_SAMPLES);
								clock.setFromAudio(end - (double) pending / SAMPLE_RATE);
							}

							av_frame_unref(filtered);
						}
					}

					av_frame_unref(decoded);
				}
			}
		} finally {
			if (filter != null) {
				filter.close();
			}

			av_frame_free(decoded);
			av_frame_free(filtered);
			line.stop();
			line.flush();
			line.close();
		}
	}

	private static String channelLayout(AVFrame frame) {
		if (frame.ch_layout().order() == AV_CHANNEL_ORDER_UNSPEC) {
			av_channel_layout_default(frame.ch_layout(), frame.ch_layout().nb_channels());
		}

		byte[] name = new byte[128];
		int length = av_channel_layout_describe(frame.ch_layout(), name, name.length);
		// The returned length includes the terminating zero.
		return length <= 1 ? "stereo" : new String(name, 0, Math.min(length, name.length) - 1, StandardCharsets.US_ASCII);
	}

	private static SourceDataLine openLine() {
		AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 2, true, false);

		try {
			SourceDataLine line = AudioSystem.getSourceDataLine(format);
			line.open(format, LINE_SAMPLES * BYTES_PER_SAMPLE);
			return line;
		} catch (LineUnavailableException | IllegalArgumentException | SecurityException e) {
			MinecraftIptv.LOGGER.warn("No sound output available: {}", e.getMessage());
			return null;
		}
	}

	/** Moves progressively to the requested volume, since sudden changes are audible as clicks. */
	private void applyVolume(byte[] samples, int count, float[] current) {
		float stepLeft = (leftVolume - current[0]) / count;
		float stepRight = (rightVolume - current[1]) / count;

		for (int i = 0; i < count; i++) {
			current[0] += stepLeft;
			current[1] += stepRight;
			scale(samples, i * BYTES_PER_SAMPLE, current[0]);
			scale(samples, i * BYTES_PER_SAMPLE + 2, current[1]);
		}
	}

	private static void scale(byte[] samples, int offset, float volume) {
		int sample = (short) (samples[offset] & 0xFF | samples[offset + 1] << 8);
		int scaled = Math.clamp(Math.round(sample * volume), Short.MIN_VALUE, Short.MAX_VALUE);
		samples[offset] = (byte) scaled;
		samples[offset + 1] = (byte) (scaled >> 8);
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
