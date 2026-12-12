package net.conczin.mca.client.gui.immersive_library;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.conczin.mca.Config;
import net.conczin.mca.FamilyTreeTestSupport;
import net.conczin.mca.client.gui.immersive_library.responses.ContentResponse;
import net.conczin.mca.client.gui.immersive_library.responses.ErrorResponse;
import net.conczin.mca.client.gui.immersive_library.responses.IsAuthResponse;
import net.conczin.mca.client.gui.immersive_library.types.Content;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ApiResourceLifecycleTest {
    @BeforeAll
    static void bootstrapMinecraftVersion() {
        FamilyTreeTestSupport.bootstrapMinecraft();
    }

    @Test
    void plainAndCompressedResponsesRemainReadableAcrossRepeatedRequests() throws Exception {
        withServer(server -> {
            server.createContext("/plain", exchange -> send(exchange, 200, "{\"authenticated\":true}"));
            server.createContext("/gzip", exchange -> {
                exchange.getResponseHeaders().set("Content-Encoding", "gzip");
                byte[] body = gzip("{\"authenticated\":true}");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
        }, () -> {
            for (int i = 0; i < 5; i++) {
                assertEquals(new IsAuthResponse(true), Api.request(Api.HttpMethod.GET, IsAuthResponse.class, "plain"));
                assertEquals(new IsAuthResponse(true), Api.request(Api.HttpMethod.GET, IsAuthResponse.class, "gzip"));
            }
        });
    }

    @Test
    void errorBodiesAndEmptyErrorStreamsPreserveErrorResults() throws Exception {
        withServer(server -> {
            server.createContext("/error", exchange -> send(exchange, 429, "{\"message\":\"Too many requests\"}"));
            server.createContext("/empty", exchange -> {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
            });
        }, () -> {
            assertEquals(new ErrorResponse(429, "Too many requests"),
                    Api.request(Api.HttpMethod.GET, IsAuthResponse.class, "error"));
            assertEquals(new ErrorResponse(503, ""),
                    Api.request(Api.HttpMethod.GET, IsAuthResponse.class, "empty"));
        });
    }

    @Test
    void nonJsonErrorBodyKeepsStatusCode() throws Exception {
        withServer(server -> server.createContext("/html", exchange -> send(exchange, 404, "<html>Not Found</html>")), () ->
                assertEquals(new ErrorResponse(404, "<html>Not Found</html>"),
                        Api.request(Api.HttpMethod.GET, IsAuthResponse.class, "html")));
    }

    @Test
    void deletedContentIsNotRequestedAgainAfterNotFound() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        int id = 987_654_321;
        withServer(server -> server.createContext("/v3/content/mca/" + id, exchange -> {
            requests.incrementAndGet();
            send(exchange, 404, "{\"message\":\"Not found\"}");
        }), () -> {
            try {
                SkinCache.sync(id, -2);
                awaitDownload(id);
                assertEquals(1, requests.get());
                for (int i = 0; i < 50; i++) {
                    SkinCache.sync(id, -2);
                }
                awaitDownload(id);
                assertEquals(1, requests.get());

                SkinCache.retryAfter.put(id, System.nanoTime() - 1);
                SkinCache.sync(id, -2);
                awaitDownload(id);
                assertEquals(2, requests.get(), "expired cooldown must allow another download");
            } finally {
                SkinCache.retryAfter.remove(id);
                SkinCache.cachedVersions.remove(id);
            }
        });
    }

    @Test
    void malformedContentDoesNotTriggerAnotherDownloadImmediately() throws Exception {
        assertFailedContentBacksOff(987_654_322, "invalid base64!");
    }

    @Test
    void corruptCachedPngBacksOffUntilExplicitRefresh() throws Exception {
        int id = 987_654_324;
        AtomicInteger requests = new AtomicInteger();
        Content content = new Content(id, 1, "test", 0, Set.of(), "asset", 1, false, Set.of(), "{}", "AQ==");
        String response = new Gson().toJson(new ContentResponse(content));
        withServer(server -> server.createContext("/v3/content/mca/" + id, exchange -> {
            requests.incrementAndGet();
            send(exchange, 200, response);
        }), () -> {
            try {
                SkinCache.sync(id, 1);
                awaitDownload(id);
                SkinCache.sync(id, 1);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (SkinCache.loading.containsKey(id)) {
                    assertTrue(System.nanoTime() < deadline, "decode never finished");
                    Thread.sleep(10);
                }
                for (int i = 0; i < 50; i++) {
                    SkinCache.sync(id, 1);
                }
                awaitDownload(id);
                assertEquals(1, requests.get(), "automatic corruption recovery must observe the retry cooldown");

                SkinCache.enforceSync(id);
                SkinCache.sync(id, 1);
                awaitDownload(id);
                assertEquals(2, requests.get(), "explicit refresh must bypass the cooldown");
            } finally {
                SkinCache.retryAfter.remove(id);
                SkinCache.cachedVersions.remove(id);
                Files.deleteIfExists(SkinCache.CACHE_DIR.resolve(id + ".version"));
                Files.deleteIfExists(SkinCache.CACHE_DIR.resolve(id + ".png"));
                Files.deleteIfExists(SkinCache.CACHE_DIR.resolve(id + ".json"));
            }
        });
    }

    @Test
    void failedContentWriteDoesNotTriggerAnotherDownloadImmediately() throws Exception {
        int id = 987_654_323;
        Path blocked = SkinCache.CACHE_DIR.resolve(id + ".png");
        Files.createDirectories(blocked.getParent());
        Files.createDirectory(blocked);
        Path sentinel = Files.createFile(blocked.resolve("sentinel"));
        try {
            assertFailedContentBacksOff(id, "AQ==");
        } finally {
            Files.delete(sentinel);
            Files.delete(blocked);
        }
    }

    private static void assertFailedContentBacksOff(int id, String encodedData) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        Content content = new Content(id, 1, "test", 0, Set.of(), "asset", 1, false, Set.of(), "{}", encodedData);
        String response = new Gson().toJson(new ContentResponse(content));
        withServer(server -> server.createContext("/v3/content/mca/" + id, exchange -> {
            requests.incrementAndGet();
            send(exchange, 200, response);
        }), () -> {
            try {
                SkinCache.sync(id, -2);
                awaitDownload(id);
                assertEquals(1, requests.get());
                SkinCache.sync(id, -2);
                awaitDownload(id);
                assertEquals(1, requests.get(), "a failed asset must observe the retry cooldown");
            } finally {
                SkinCache.retryAfter.remove(id);
                SkinCache.cachedVersions.remove(id);
                Files.deleteIfExists(SkinCache.CACHE_DIR.resolve(id + ".version"));
                Files.deleteIfExists(SkinCache.CACHE_DIR.resolve(id + ".json"));
            }
        });
    }

    private static void awaitDownload(int id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (SkinCache.requested.containsKey(id)) {
            assertTrue(System.nanoTime() < deadline, "sync never finished");
            Thread.sleep(10);
        }
    }

    @Test
    void postBodyAndMalformedResponseDoNotPreventFollowingRequest() throws Exception {
        AtomicReference<String> received = new AtomicReference<>();
        withServer(server -> {
            server.createContext("/post", exchange -> {
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                send(exchange, 200, "{\"authenticated\":true}");
            });
            server.createContext("/malformed", exchange -> send(exchange, 200, "{invalid"));
        }, () -> {
            assertInstanceOf(ErrorResponse.class,
                    Api.request(Api.HttpMethod.GET, IsAuthResponse.class, "malformed"));
            assertEquals(new IsAuthResponse(true), Api.request(Api.HttpMethod.POST,
                    IsAuthResponse.class, "post", null, Map.of("title", "Test asset")));
            assertTrue(received.get().contains("\"title\":\"Test asset\""));
        });
    }

    private static byte[] gzip(String json) throws IOException {
        try (var bytes = new java.io.ByteArrayOutputStream();
             var gzip = new GZIPOutputStream(bytes)) {
            gzip.write(json.getBytes(StandardCharsets.UTF_8));
            gzip.finish();
            return bytes.toByteArray();
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static void withServer(Configure configure, CheckedRunnable assertions) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String oldUrl = Config.getInstance().immersiveLibraryUrl;
        try {
            configure.configure(server);
            server.start();
            Config.getInstance().immersiveLibraryUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            assertions.run();
        } finally {
            Config.getInstance().immersiveLibraryUrl = oldUrl;
            server.stop(0);
        }
    }

    @FunctionalInterface
    private interface Configure {
        void configure(HttpServer server);
    }

    @FunctionalInterface
    private interface CheckedRunnable {
        void run() throws Exception;
    }
}
