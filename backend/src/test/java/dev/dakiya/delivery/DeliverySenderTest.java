package dev.dakiya.delivery;

import com.sun.net.httpserver.HttpServer;
import dev.dakiya.endpoint.EndpointUrlValidator;
import dev.dakiya.endpoint.SecretCipher;
import dev.dakiya.signing.HmacSigner;
import java.util.Base64;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DeliverySenderTest {
    @Test
    void readTimeoutIsRecordedWithoutKeepingResponseBody() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                exchange.close();
                return;
            }
            byte[] body = new byte[1024 * 1024];
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            DeliverySender sender = sender(100, 50);
            DeliveryResult result = sender.send(claim("http://127.0.0.1:" + server.getAddress().getPort() + "/slow"));
            assertNull(result.statusCode());
            assertEquals("TIMEOUT", result.errorType());
            assertTrue(result.errorMessage().length() < 100);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void redirectIsNotFollowed() throws Exception {
        AtomicInteger redirectedCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/redirect", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/target", exchange -> {
            redirectedCalls.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            DeliverySender sender = sender(500, 500);
            DeliveryResult result = sender.send(claim("http://127.0.0.1:" + server.getAddress().getPort() + "/redirect"));
            assertEquals(302, result.statusCode());
            assertEquals("HTTP_REDIRECT", result.errorType());
            assertEquals(0, redirectedCalls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retryAfterSecondsIsParsed() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/retry", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Retry-After", "3");
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.start();
        try {
            Instant before = Instant.now().plusSeconds(2);
            DeliveryResult result = sender(500, 500).send(claim("http://127.0.0.1:" + server.getAddress().getPort() + "/retry"));
            assertEquals(429, result.statusCode());
            assertNotNull(result.retryAfter());
            assertTrue(result.retryAfter().isAfter(before));
        } finally { server.stop(0); }
    }

    @Test
    void retryAfterHttpDateIsParsed() throws Exception {
        String date = "Wed, 21 Oct 2037 07:28:00 GMT";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/retry-date", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Retry-After", date);
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.start();
        try {
            DeliveryResult result = sender(500, 500).send(claim("http://127.0.0.1:" + server.getAddress().getPort() + "/retry-date"));
            assertEquals(Instant.parse("2037-10-21T07:28:00Z"), result.retryAfter());
        } finally { server.stop(0); }
    }

    @Test
    void failureCategoriesCoverLocalHttpErrorsAndRefusedConnections() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/bad-request", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(400, -1);
            exchange.close();
        });
        server.createContext("/server-error", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        try {
            DeliverySender sender = sender(500, 500);
            DeliveryResult clientFailure = sender.sendDryRun("http://127.0.0.1:" + server.getAddress().getPort() + "/bad-request", UUID.randomUUID(), "{}", "test secret");
            DeliveryResult serverFailure = sender.sendDryRun("http://127.0.0.1:" + server.getAddress().getPort() + "/server-error", UUID.randomUUID(), "{}", "test secret");
            assertEquals("HTTP_4XX", FailureClassifier.classify(clientFailure.statusCode(), clientFailure.errorType()));
            assertEquals("HTTP_5XX", FailureClassifier.classify(serverFailure.statusCode(), serverFailure.errorType()));
        } finally {
            server.stop(0);
        }

        int refusedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            refusedPort = socket.getLocalPort();
        }
        DeliveryResult refused = sender(500, 500).sendDryRun("http://127.0.0.1:" + refusedPort + "/hook", UUID.randomUUID(), "{}", "test secret");
        assertEquals("CONNECTION_REFUSED", FailureClassifier.classify(refused.statusCode(), refused.errorType()));
    }

    private ClaimedDelivery claim(String url) {
        return new ClaimedDelivery(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                java.util.List.of(new SecretCipher(Base64.getEncoder().encodeToString(new byte[32])).encrypt("test secret")), 1, url, "test", "{}", 100, 10, 4, 0);
    }

    private DeliverySender sender(long connectTimeoutMs, long readTimeoutMs) {
        return new DeliverySender(new EndpointUrlValidator(true, true),
                new SecretCipher(Base64.getEncoder().encodeToString(new byte[32])), new HmacSigner(300),
                connectTimeoutMs, readTimeoutMs);
    }
}
