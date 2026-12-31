package io.github.vinconstantin.minecraftiptv.client.media;

import static org.bytedeco.ffmpeg.global.avfilter.*;
import static org.bytedeco.ffmpeg.global.avutil.av_strdup;

import org.bytedeco.ffmpeg.avfilter.AVFilterContext;
import org.bytedeco.ffmpeg.avfilter.AVFilterGraph;
import org.bytedeco.ffmpeg.avfilter.AVFilterInOut;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.avutil.AVRational;
import org.bytedeco.javacpp.BytePointer;

/** A linear FFmpeg filter chain with one input and one output. */
final class FilterGraph implements AutoCloseable {
	private final AVFilterGraph graph = avfilter_graph_alloc();
	private final AVFilterContext source = new AVFilterContext();
	private final AVFilterContext sink = new AVFilterContext();
	private final double outputTimeBase;

	/** @param audio whether this graph processes sound rather than pictures */
	FilterGraph(boolean audio, String sourceArguments, String chain) {
		AVFilterInOut outputs = avfilter_inout_alloc();
		AVFilterInOut inputs = avfilter_inout_alloc();

		try {
			graph.nb_threads(2);
			check(avfilter_graph_create_filter(source, avfilter_get_by_name(audio ? "abuffer" : "buffer"), "in", sourceArguments, null, graph));
			check(avfilter_graph_create_filter(sink, avfilter_get_by_name(audio ? "abuffersink" : "buffersink"), "out", (String) null, null, graph));
			outputs.name(av_strdup(new BytePointer("in"))).filter_ctx(source).pad_idx(0).next(null);
			inputs.name(av_strdup(new BytePointer("out"))).filter_ctx(sink).pad_idx(0).next(null);
			check(avfilter_graph_parse_ptr(graph, chain, inputs, outputs, null));
			check(avfilter_graph_config(graph, null));
			AVRational timeBase = av_buffersink_get_time_base(sink);
			outputTimeBase = (double) timeBase.num() / timeBase.den();
		} catch (RuntimeException e) {
			close();
			throw e;
		} finally {
			avfilter_inout_free(inputs);
			avfilter_inout_free(outputs);
		}
	}

	private static void check(int result) {
		if (result < 0) {
			throw new IllegalStateException("FFmpeg filter error " + result);
		}
	}

	/** Takes ownership of the content of the frame. */
	boolean send(AVFrame frame) {
		return av_buffersrc_add_frame(source, frame) >= 0;
	}

	boolean receive(AVFrame frame) {
		return av_buffersink_get_frame(sink, frame) >= 0;
	}

	/** Seconds per timestamp unit of the received frames. */
	double outputTimeBase() {
		return outputTimeBase;
	}

	@Override
	public void close() {
		avfilter_graph_free(graph);
	}
}
