package io.github.vinconstantin.minecraftiptv.relay;

import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avformat.*;
import static org.bytedeco.ffmpeg.global.avutil.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVIOContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.avformat.Write_packet_Pointer_BytePointer_int;
import org.bytedeco.ffmpeg.avutil.AVDictionaryEntry;
import org.bytedeco.ffmpeg.avutil.AVRational;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.Pointer;
import org.bytedeco.javacpp.PointerPointer;

import io.github.vinconstantin.minecraftiptv.media.Natives;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks.Track;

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

	private static final Set<Integer> VIDEO_CODECS = Set.of(AV_CODEC_ID_H264, AV_CODEC_ID_HEVC, AV_CODEC_ID_MPEG1VIDEO,
			AV_CODEC_ID_MPEG2VIDEO, AV_CODEC_ID_MPEG4);
	private static final Set<Integer> AUDIO_CODECS = Set.of(AV_CODEC_ID_AAC, AV_CODEC_ID_AC3, AV_CODEC_ID_EAC3, AV_CODEC_ID_MP2,
			AV_CODEC_ID_MP3, AV_CODEC_ID_DTS, AV_CODEC_ID_OPUS, AV_CODEC_ID_TRUEHD);

	private final MediaFiles.Locator locator;
	private final FileSession session;
	private volatile boolean closed;
	/** Everything that is being read, to be able to interrupt it. */
	private final List<HttpFile> files = new CopyOnWriteArrayList<>();
	private final byte[] block = new byte[BLOCK];
	private int filled;

	FileSource(MediaFiles.Locator locator, FileSession session) {
		this.locator = locator;
		this.session = session;
	}

	@Override
	public void run(Consumer<byte[]> output) throws Exception {
		if (!Natives.load().get()) {
			throw new PlaylistException("FFmpeg does not work on this server, so movies cannot be played");
		}

		try {
			remux(locator.locate(), output);
		} catch (IOException e) {
			if (!closed) {
				throw Http.sanitize(e);
			}
		} finally {
			files.forEach(HttpFile::close);
		}
	}

	@Override
	public void close() {
		closed = true;
		files.forEach(HttpFile::close);
	}

	private MediaInput open(String url, int pieceSize) throws IOException {
		HttpFile file = new HttpFile(url, pieceSize);
		files.add(file);

		if (closed) {
			throw new PlaylistException("Closed");
		}

		return new MediaInput(file);
	}

	private void remux(MediaFiles files, Consumer<byte[]> output) throws IOException, InterruptedException {
		// The callback is a local variable so it stays reachable for as long as native code uses it.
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
		AVIOContext outputIo = avio_alloc_context(new BytePointer(av_malloc(BLOCK)), BLOCK, 1, null, null, writer, null);
		AVFormatContext target = new AVFormatContext(null);
		List<MediaInput> inputs = new ArrayList<>();
		SubtitleReader subtitleReader = null;

		try {
			MediaInput main = open(files.video(), files.pieceSize());
			inputs.add(main);
			AVFormatContext source = main.context();
			boolean separateAudio = !files.audios().isEmpty();
			boolean separateSubtitles = !files.subtitles().isEmpty();
			int video = findStream(source, AVMEDIA_TYPE_VIDEO, VIDEO_CODECS);
			List<Integer> audios = findStreams(source, AVMEDIA_TYPE_AUDIO, stream -> AUDIO_CODECS.contains(stream.codecpar().codec_id()));
			List<Integer> subtitles = findStreams(source, AVMEDIA_TYPE_SUBTITLE, SubtitleReader::supports);
			List<Track> audioTracks = separateAudio ? tracks(files.audios()) : audios.stream().map(index -> track(source.streams(index))).toList();
			List<Track> subtitleTracks = separateSubtitles ? tracks(files.subtitles())
					: subtitles.stream().map(index -> track(source.streams(index))).toList();
			int chosenAudio = session.audio().map(choice -> choice.find(audioTracks)).orElse(-1);
			int chosenSubtitle = session.subtitles().map(choice -> choice.find(subtitleTracks)).orElse(-1);

			if (chosenAudio < 0) {
				chosenAudio = separateAudio ? 0 : audios.indexOf(findStream(source, AVMEDIA_TYPE_AUDIO, AUDIO_CODECS));
			}

			if (video < 0) {
				int any = av_find_best_stream(source, AVMEDIA_TYPE_VIDEO, -1, -1, (PointerPointer<?>) null, 0);
				throw new PlaylistException(any < 0 ? "This file contains no video"
						: "Unsupported video format (" + avcodec_get_name(source.streams(any).codecpar().codec_id()).getString() + ")");
			}

			MediaInput audioInput = main;
			int audio = chosenAudio < 0 ? -1 : separateAudio ? 0 : audios.get(chosenAudio);

			if (separateAudio) {
				audioInput = open(files.audios().get(chosenAudio).url(), files.pieceSize());
				inputs.add(audioInput);
				audio = findStream(audioInput.context(), AVMEDIA_TYPE_AUDIO, AUDIO_CODECS);
			}

			MediaInput subtitleInput = main;
			int subtitle = chosenSubtitle < 0 ? -1 : separateSubtitles ? 0 : subtitles.get(chosenSubtitle);

			if (separateSubtitles && subtitle >= 0) {
				try {
					subtitleInput = open(files.subtitles().get(chosenSubtitle).url(), 0);
					inputs.add(subtitleInput);
				} catch (IOException e) {
					// The video is still worth watching without them.
					subtitle = -1;
					chosenSubtitle = -1;
				}
			}

			session.setTracks(new MediaTracks(audioTracks, subtitleTracks, chosenAudio, chosenSubtitle));
			check(avformat_alloc_output_context2(target, null, "mpegts", (String) null));
			target.pb(outputIo);
			addStream(target, main.stream(video));

			if (audio >= 0) {
				addStream(target, audioInput.stream(audio));
			}

			if (subtitle >= 0) {
				subtitleReader = SubtitleReader.open(subtitleInput.stream(subtitle));
				AVStream data = avformat_new_stream(target, null);
				// Metadata is the only kind of stream that MPEG-TS carries without looking into it.
				data.codecpar().codec_type(AVMEDIA_TYPE_DATA);
				data.codecpar().codec_id(AV_CODEC_ID_SMPTE_KLV);
				// Do not hold back the picture until the next subtitle.
				target.max_interleave_delta(500_000);
			}

			List<Selected> selected = new ArrayList<>();
			selected.add(new Selected(main, video, 0));

			if (audio >= 0) {
				selected.add(new Selected(audioInput, audio, 1));
			}

			if (subtitle >= 0) {
				selected.add(new Selected(subtitleInput, subtitle, target.nb_streams() - 1));
			}

			for (MediaInput input : inputs) {
				for (int i = 0; i < input.context().nb_streams(); i++) {
					int index = i;

					if (selected.stream().noneMatch(one -> one.input == input && one.stream == index)) {
						input.stream(i).discard(AVDISCARD_ALL);
					}
				}
			}

			check(avformat_write_header(target, (PointerPointer<?>) null));
			double startTime = source.start_time() == AV_NOPTS_VALUE ? 0 : source.start_time() / (double) AV_TIME_BASE;
			double duration = source.duration() == AV_NOPTS_VALUE ? 0 : Math.max(0, source.duration() / (double) AV_TIME_BASE);
			session.setDuration(duration);

			if (session.position() > 1 && main.isSeekable()) {
				if (!main.seekPicture(startTime + session.position())) {
					throw main.failure("Could not jump to this position");
				}

				if (inputs.size() > 1 && main.load() && !Double.isNaN(main.time())) {
					// The others follow the picture, which can only start at certain places.
					for (MediaInput other : inputs.subList(1, inputs.size())) {
						other.seek(main.time());
					}
				}
			}

			double bitRate = Math.max(source.bit_rate(), 500_000);
			copy(inputs, selected, target, subtitle < 0 ? null : selected.getLast(), subtitleReader, startTime,
					Math.clamp(MAX_LEAD_BYTES * 8 / bitRate, 2, MAX_LEAD_SECONDS));
			av_write_trailer(target);
			avio_flush(outputIo);

			if (filled >= PACKET && !closed) {
				output.accept(Arrays.copyOf(block, filled - filled % PACKET));
			}
		} finally {
			if (subtitleReader != null) {
				subtitleReader.close();
			}

			inputs.forEach(MediaInput::close);

			if (!target.isNull()) {
				avformat_free_context(target);
			}

			// FFmpeg may have replaced the buffer it was given.
			av_free(outputIo.buffer());
			avio_context_free(outputIo);
			writer.close();
		}
	}

	/** A stream that is sent to the viewers. @param output its number there */
	private record Selected(MediaInput input, int stream, int output) {
	}

	/** The input whose next packet comes first, or null when the picture and the sound are over. */
	private static MediaInput next(List<MediaInput> inputs, Selected subtitle) throws IOException {
		MediaInput first = null;
		boolean onlySubtitles = true;

		for (MediaInput input : inputs) {
			if (!input.load()) {
				continue;
			}

			boolean text = subtitle != null && subtitle.input == input && input != inputs.getFirst();
			onlySubtitles &= text;

			if (first == null || Double.isNaN(input.time()) || input.time() < first.time()) {
				first = input;
			}
		}

		return onlySubtitles ? null : first;
	}

	/** @param subtitle one of the selected streams, or null */
	private void copy(List<MediaInput> inputs, List<Selected> selected, AVFormatContext target, Selected subtitle, SubtitleReader subtitleReader,
			double startTime, double lead) throws IOException, InterruptedException {
		double firstTime = Double.NaN;
		double lastTime = 0;
		long startedAt = 0;
		MediaInput input;

		while (!closed && (input = next(inputs, subtitle)) != null) {
			AVPacket packet = input.packet();
			Selected stream = null;

			for (Selected candidate : selected) {
				if (candidate.input == input && candidate.stream == packet.stream_index()) {
					stream = candidate;
				}
			}

			if (stream != null && stream == subtitle) {
				if (subtitleReader != null && !Double.isNaN(firstTime)) {
					writeSubtitle(input.stream(stream.stream), target, packet, subtitleReader, startTime, firstTime);
				}

				input.release();
				continue;
			}

			if (stream == null || Double.isNaN(input.time())) {
				input.release();
				continue;
			}

			if (packet.dts() == AV_NOPTS_VALUE) {
				packet.dts(packet.pts());
			}

			double time = input.time() - startTime;

			if (Double.isNaN(firstTime)) {
				firstTime = time;
				startedAt = System.nanoTime();
			}

			lastTime = Math.max(lastTime, time);
			await(firstTime, startedAt, time - lead);

			// Start one second after zero: with B-frames the first decoding times are below the first picture.
			AVRational in = input.stream(stream.stream).time_base();
			long offset = Math.round((1 - firstTime - startTime) / av_q2d(in));
			packet.dts(packet.dts() + offset);

			if (packet.pts() != AV_NOPTS_VALUE) {
				packet.pts(packet.pts() + offset);
			}

			av_packet_rescale_ts(packet, in, target.streams(stream.output).time_base());
			packet.stream_index(stream.output);
			packet.pos(-1);
			// Takes ownership of the content. A single bad packet is not a reason to stop.
			av_interleaved_write_frame(target, packet);
			input.release();
		}

		if (closed) {
			return;
		}

		// Everything was sent in advance: the end is when the viewers reach it.
		av_interleaved_write_frame(target, null);
		avio_flush(target.pb());

		if (!Double.isNaN(firstTime)) {
			await(firstTime, startedAt, lastTime);
		}
	}

	private static List<Track> tracks(List<MediaFiles.Part> parts) {
		return parts.stream().map(MediaFiles.Part::track).toList();
	}

	private static void writeSubtitle(AVStream source, AVFormatContext target, AVPacket packet, SubtitleReader reader, double startTime,
			double firstTime) {
		if (packet.pts() == AV_NOPTS_VALUE) {
			return;
		}

		double unit = av_q2d(source.time_base());
		double time = packet.pts() * unit - startTime - firstTime;
		SubtitleCue cue = reader.read(packet, (int) Math.clamp(Math.round(packet.duration() * unit * 1000), 0, 600_000));

		if (cue == null || time < 0) {
			return;
		}

		byte[] content = cue.encode();
		int stream = target.nb_streams() - 1;
		AVPacket output = av_packet_alloc();

		if (av_new_packet(output, content.length) >= 0) {
			output.data().put(content, 0, content.length);
			// The same second of delay as the picture.
			long timestamp = Math.round((time + 1) / av_q2d(target.streams(stream).time_base()));
			output.pts(timestamp);
			output.dts(timestamp);
			output.stream_index(stream);
			output.flags(AV_PKT_FLAG_KEY);
			av_interleaved_write_frame(target, output);
		}

		av_packet_free(output);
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

	private static List<Integer> findStreams(AVFormatContext context, int type, Predicate<AVStream> condition) {
		List<Integer> result = new ArrayList<>();

		for (int i = 0; i < context.nb_streams() && result.size() < 100; i++) {
			if (context.streams(i).codecpar().codec_type() == type && condition.test(context.streams(i))) {
				result.add(i);
			}
		}

		return result;
	}

	private static Track track(AVStream stream) {
		return new Track(tag(stream, "language"), tag(stream, "title"));
	}

	private static String tag(AVStream stream, String name) {
		AVDictionaryEntry entry = av_dict_get(stream.metadata(), name, null, 0);
		return entry == null || entry.isNull() ? "" : new String(entry.value().getStringBytes(), StandardCharsets.UTF_8).strip();
	}

	private static void addStream(AVFormatContext target, AVStream source) throws PlaylistException {
		AVStream stream = avformat_new_stream(target, null);
		check(avcodec_parameters_copy(stream.codecpar(), source.codecpar()));
		stream.codecpar().codec_tag(0);
		stream.time_base(source.time_base());
	}

	private static void check(int result) throws PlaylistException {
		if (result < 0) {
			throw new PlaylistException("This video cannot be converted (" + result + ")");
		}
	}
}
