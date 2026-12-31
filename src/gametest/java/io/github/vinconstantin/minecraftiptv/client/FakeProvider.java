package io.github.vinconstantin.minecraftiptv.client;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import javax.imageio.ImageIO;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** A local Xtream Codes server with generated videos, which only accepts one stream at a time. */
final class FakeProvider implements AutoCloseable {
	static final String USER = "tester";
	static final String PASSWORD = "hunter2";
	private static final double LIVE_SECONDS = 60;

	private final HttpServer server;
	private final byte[] live = media("live.ts");
	private final byte[] movie = media("movie.mkv");
	final AtomicInteger activeStreams = new AtomicInteger();
	final AtomicInteger refusedStreams = new AtomicInteger();

	FakeProvider() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/player_api.php", this::api);
		server.createContext("/art/", FakeProvider::art);
		server.createContext("/live/", exchange -> stream(exchange, true));
		server.createContext("/movie/", exchange -> stream(exchange, false));
		server.createContext("/series/", exchange -> stream(exchange, false));
		server.createContext("/youtube/", this::youtube);
		server.start();
	}

	String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	private static byte[] media(String name) throws IOException {
		try (InputStream in = FakeProvider.class.getResourceAsStream("/media/" + name)) {
			return in.readAllBytes();
		}
	}

	/** The files of a video. Like the real site, it wants to be asked for pieces. */
	private void youtube(HttpExchange exchange) throws IOException {
		byte[] file = media(exchange.getRequestURI().getPath().substring("/youtube/".length()));
		String range = exchange.getRequestHeaders().getFirst("Range");
		int dash = range == null ? -1 : range.indexOf('-');

		if (range == null || dash == range.length() - 1) {
			exchange.sendResponseHeaders(200, file.length);
			exchange.getResponseBody().write(file);
		} else {
			int start = Integer.parseInt(range.substring("bytes=".length(), dash));
			int end = Math.min(file.length - 1, Integer.parseInt(range.substring(dash + 1)));
			exchange.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + end + "/" + file.length);
			exchange.sendResponseHeaders(206, end - start + 1);
			exchange.getResponseBody().write(file, start, end - start + 1);
		}

		exchange.close();
	}

	/** A colored picture: /art/<width>x<height>/<color>.png */
	private static void art(HttpExchange exchange) throws IOException {
		String[] path = exchange.getRequestURI().getPath().split("[/x.]");
		BufferedImage image = new BufferedImage(Integer.parseInt(path[2]), Integer.parseInt(path[3]), BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = image.createGraphics();
		graphics.setColor(Color.getHSBColor(Integer.parseInt(path[4]) / 30F, 0.7F, 0.8F));
		graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
		graphics.setColor(Color.WHITE);
		graphics.fillOval(image.getWidth() / 4, image.getHeight() / 4, image.getWidth() / 2, image.getHeight() / 2);
		graphics.dispose();
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		ImageIO.write(image, "png", file);
		exchange.sendResponseHeaders(200, file.size());
		exchange.getResponseBody().write(file.toByteArray());
		exchange.close();
	}

	private void api(HttpExchange exchange) throws IOException {
		String query = exchange.getRequestURI().getQuery();
		String answer;
		String art = url() + "/art/";

		if (!query.contains("username=" + USER + "&password=" + PASSWORD)) {
			// What some real providers do.
			exchange.sendResponseHeaders(404, -1);
			exchange.close();
			return;
		} else if (query.contains("get_live_categories")) {
			answer = "[{\"category_id\":\"1\",\"category_name\":\"News\"},{\"category_id\":\"2\",\"category_name\":\"Sports\"}]";
		} else if (query.contains("get_live_streams")) {
			StringBuilder channels = new StringBuilder("[");

			for (int i = 1; i <= 30; i++) {
				channels.append(i == 1 ? "" : ",").append("{\"name\":\"Channel ").append(i).append("\",\"stream_icon\":\"").append(art).append("300x200/").append(i).append(".png\",\"stream_id\":").append(i)
						.append(",\"category_id\":\"").append(i <= 20 ? 1 : 2).append("\"}");
			}

			answer = channels.append("]").toString();
		} else if (query.contains("get_vod_categories")) {
			answer = "[{\"category_id\":\"5\",\"category_name\":\"Films\"}]";
		} else if (query.contains("get_vod_streams")) {
			StringBuilder movies = new StringBuilder("[{\"name\":\"Bars, the Movie (2026)\",\"stream_id\":100,\"category_id\":\"5\",\"container_extension\":\"mkv\",\"stream_icon\":\"" + art + "400x600/4.png\"}");

			for (int i = 1; i <= 39; i++) {
				movies.append(",{\"name\":\"A Film With Quite a Long Name, Part ").append(i).append("\",\"stream_id\":").append(100 + i)
						.append(",\"category_id\":\"5\",\"container_extension\":\"mkv\",\"stream_icon\":\"").append(art).append("400x600/").append(i % 30)
						.append(".png\"}");
			}

			answer = movies.append("]").toString();
		} else if (query.contains("get_series_info")) {
			answer = "{\"info\":{\"name\":\"Test Show\"},\"episodes\":{\"1\":["
					+ "{\"id\":\"201\",\"episode_num\":1,\"title\":\"Test Show S01E01\",\"container_extension\":\"mkv\",\"season\":1},"
					+ "{\"id\":\"202\",\"episode_num\":2,\"title\":\"Test Show S01E02\",\"container_extension\":\"mkv\",\"season\":1}],"
					+ "\"2\":[{\"id\":\"203\",\"episode_num\":1,\"title\":\"Test Show S02E01\",\"container_extension\":\"mkv\",\"season\":2}]}}";
		} else if (query.contains("get_series_categories")) {
			answer = "[]";
		} else if (query.contains("get_series")) {
			answer = "[{\"name\":\"Test Show\",\"series_id\":9,\"category_id\":\"7\",\"cover\":\"" + art + "400x600/20.png\"}]";
		} else {
			answer = "{\"user_info\":{\"auth\":1,\"status\":\"Active\",\"max_connections\":\"1\"}}";
		}

		byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(200, bytes.length);
		exchange.getResponseBody().write(bytes);
		exchange.close();
	}

	private void stream(HttpExchange exchange, boolean isLive) throws IOException {
		if (activeStreams.incrementAndGet() > 1) {
			activeStreams.decrementAndGet();
			refusedStreams.incrementAndGet();
			exchange.sendResponseHeaders(403, -1);
			exchange.close();
			return;
		}

		try (OutputStream out = openBody(exchange, isLive)) {
			if (isLive) {
				sendLive(out);
			} else {
				int start = rangeStart(exchange);
				// In small pieces, to notice soon when the client leaves.
				for (int i = start; i < movie.length; i += 16384) {
					out.write(movie, i, Math.min(16384, movie.length - i));
					out.flush();
				}
			}
		} catch (IOException | InterruptedException e) {
			// The client left.
		} finally {
			activeStreams.decrementAndGet();
			exchange.close();
		}
	}

	private static int rangeStart(HttpExchange exchange) {
		String range = exchange.getRequestHeaders().getFirst("Range");
		return range == null ? 0 : Integer.parseInt(range.substring("bytes=".length(), range.indexOf('-')));
	}

	private OutputStream openBody(HttpExchange exchange, boolean isLive) throws IOException {
		if (isLive) {
			exchange.sendResponseHeaders(200, 0);
		} else {
			int start = rangeStart(exchange);
			exchange.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + (movie.length - 1) + "/" + movie.length);
			exchange.sendResponseHeaders(206, movie.length - start);
		}

		return exchange.getResponseBody();
	}

	/** Four seconds at once like real providers, then at the speed of the video. */
	private void sendLive(OutputStream out) throws IOException, InterruptedException {
		double bytesPerSecond = live.length / LIVE_SECONDS;
		long startedAt = System.nanoTime();

		for (int sent = 0; sent < live.length;) {
			double due = (4 + (System.nanoTime() - startedAt) / 1e9) * bytesPerSecond;

			if (sent < due) {
				// Deliberately not a multiple of the packet size.
				int count = Math.min(5000, live.length - sent);
				out.write(live, sent, count);
				out.flush();
				sent += count;
			} else {
				Thread.sleep(10);
			}
		}
	}

	@Override
	public void close() {
		server.stop(0);
	}
}
