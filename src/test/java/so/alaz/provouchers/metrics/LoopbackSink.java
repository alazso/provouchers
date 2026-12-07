package so.alaz.provouchers.metrics;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPInputStream;

/**
 * An HTTP server on {@code 127.0.0.1} that keeps the path and the decompressed body of every request and answers
 * each with {@code 200} and {@code {}}, for tests that let a FastStats context send its error reports.
 */
final class LoopbackSink implements AutoCloseable {

    /** The system property a FastStats error service reads its server from when it is created. */
    static final String SERVER_PROPERTY = "faststats.error-tracker-server";

    /** One request the sink received. */
    record Request(String path, String body) {
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();

    private final HttpServer server;

    LoopbackSink() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    /** Points the error services of the contexts built from now on at this sink. */
    void point() {
        System.setProperty(SERVER_PROPERTY, "http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** The body of every request to {@code /v1/error}, in the order they came. */
    List<String> errorBodies() {
        return requests.stream().filter(request -> request.path().equals("/v1/error")).map(Request::body).toList();
    }

    @Override
    public void close() {
        server.stop(0);
        System.clearProperty(SERVER_PROPERTY);
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] raw;
        try (InputStream in = exchange.getRequestBody()) {
            raw = in.readAllBytes();
        }
        byte[] body = "gzip".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Content-Encoding"))
            ? gunzip(raw) : raw;
        requests.add(new Request(exchange.getRequestURI().getPath(), new String(body, StandardCharsets.UTF_8)));
        byte[] reply = "{}".getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, reply.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(reply);
        }
    }

    private static byte[] gunzip(byte[] compressed) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            return in.readAllBytes();
        }
    }
}
