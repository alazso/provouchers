package so.alaz.provouchers.platform;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Closing the webhook client while a post is in flight. */
class DiscordWebhookTest {

    /**
     * The server holds each request it receives until this is released, by a test or after it, or for at most 30
     * seconds, so a post stays in flight until then.
     */
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch received = new CountDownLatch(1);
    private ExecutorService handlers;
    private HttpServer server;
    private String url;

    @BeforeEach
    void startServer() throws Exception {
        handlers = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            received.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.setExecutor(handlers);
        server.start();
        url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/hook";
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop(0);
        handlers.shutdownNow();
    }

    @Test
    void closeGivesUpOnAStalledPostAfterTheWaitAndFailsItThroughItsCallback() throws Exception {
        DiscordWebhook webhook = new DiscordWebhook();
        CompletableFuture<String> failure = new CompletableFuture<>();
        webhook.post(url, "hello", failure::complete);
        assertThat(received.await(10, TimeUnit.SECONDS)).isTrue();

        long started = System.nanoTime();
        webhook.close(Duration.ofMillis(200));
        long waited = System.nanoTime() - started;

        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(200).toNanos());
        assertThat(waited).isLessThan(Duration.ofSeconds(5).toNanos());
        assertThat(failure.get(10, TimeUnit.SECONDS)).isNotBlank();
    }

    @Test
    void closeReturnsOnceThePostInFlightHasFinished() throws Exception {
        DiscordWebhook webhook = new DiscordWebhook();
        CompletableFuture<String> failure = new CompletableFuture<>();
        webhook.post(url, "hello", failure::complete);
        assertThat(received.await(10, TimeUnit.SECONDS)).isTrue();
        release.countDown();

        long started = System.nanoTime();
        webhook.close(Duration.ofSeconds(30));

        assertThat(System.nanoTime() - started).isLessThan(Duration.ofSeconds(10).toNanos());
        assertThat(failure).isNotDone();
    }

    @Test
    void anInterruptEndsTheWaitAndStaysSet() throws Exception {
        DiscordWebhook webhook = new DiscordWebhook();
        CompletableFuture<String> failure = new CompletableFuture<>();
        webhook.post(url, "hello", failure::complete);
        assertThat(received.await(10, TimeUnit.SECONDS)).isTrue();

        Thread.currentThread().interrupt();
        try {
            long started = System.nanoTime();
            webhook.close(Duration.ofSeconds(30));
            assertThat(System.nanoTime() - started).isLessThan(Duration.ofSeconds(5).toNanos());
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }
        assertThat(failure.get(10, TimeUnit.SECONDS)).isNotBlank();
    }
}
