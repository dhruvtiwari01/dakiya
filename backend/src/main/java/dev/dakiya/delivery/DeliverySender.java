package dev.dakiya.delivery;

import dev.dakiya.endpoint.EndpointUrlValidator;
import dev.dakiya.endpoint.SecretCipher;
import dev.dakiya.signing.HmacSigner;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DeliverySender {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final EndpointUrlValidator urlValidator;
    private final SecretCipher secretCipher;
    private final HmacSigner signer;
    private final OkHttpClient client;

    public DeliverySender(
            EndpointUrlValidator urlValidator,
            SecretCipher secretCipher,
            HmacSigner signer,
            @Value("${dakiya.worker.connect-timeout-ms:3000}") long connectTimeoutMs,
            @Value("${dakiya.worker.read-timeout-ms:10000}") long readTimeoutMs) {
        if (connectTimeoutMs < 1 || readTimeoutMs < 1) throw new IllegalArgumentException("HTTP timeouts must be positive");
        this.urlValidator = urlValidator;
        this.secretCipher = secretCipher;
        this.signer = signer;
        Dns validatingDns = hostname -> {
            try {
                // OkHttp uses this exact validated address list for the socket connection.
                return urlValidator.resolveAndValidate(hostname);
            } catch (UnknownHostException e) {
                throw e;
            }
        };
        this.client = new OkHttpClient.Builder()
                .dns(validatingDns)
                .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(Duration.ofMillis(connectTimeoutMs + readTimeoutMs))
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build();
    }

    public DeliveryResult send(ClaimedDelivery delivery) {
        long startedAt = System.nanoTime();
        try {
            URI uri = urlValidator.validate(delivery.endpointUrl());
            byte[] body = delivery.payload().getBytes(StandardCharsets.UTF_8);
            String timestamp = Long.toString(java.time.Instant.now().getEpochSecond());
            byte[] secret = secretCipher.decryptBytes(delivery.encryptedEndpointSecret());
            String signature;
            try {
                signature = signer.sign(secret, timestamp, body);
            } finally {
                Arrays.fill(secret, (byte) 0);
            }
            Request request = new Request.Builder()
                    .url(uri.toURL())
                    .header("Content-Type", "application/json")
                    .header("Dakiya-Event-Id", delivery.eventId().toString())
                    .header("Dakiya-Timestamp", timestamp)
                    .header("Dakiya-Signature", signature)
                    .post(RequestBody.create(body, JSON))
                    .build();
            try (Response response = client.newCall(request).execute()) {
                int status = response.code();
                String errorType = status >= 200 && status < 300 ? null : classifyStatus(status);
                String errorMessage = errorType == null ? null : "Receiver returned HTTP " + status;
                return new DeliveryResult(status, elapsedMs(startedAt), errorType, errorMessage, parseRetryAfter(response.header("Retry-After")));
            }
        } catch (IllegalArgumentException e) {
            return new DeliveryResult(null, elapsedMs(startedAt), "UNSAFE_ENDPOINT", "Endpoint address is not permitted", null);
        } catch (IOException e) {
            String errorType = classifyException(e);
            return new DeliveryResult(null, elapsedMs(startedAt), errorType, safeMessage(errorType), null);
        }
    }

    private Instant parseRetryAfter(String value) {
        if (value == null || value.isBlank()) return null;
        try { return Instant.now().plusSeconds(Math.max(0, Long.parseLong(value.trim()))); }
        catch (NumberFormatException ignored) {
            try { return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
            catch (DateTimeParseException invalid) { return null; }
        }
    }

    private String classifyStatus(int status) {
        if (status >= 300 && status < 400) return "HTTP_REDIRECT";
        if (status >= 400 && status < 500) return "HTTP_4XX";
        if (status >= 500) return "HTTP_5XX";
        return "HTTP_NON_SUCCESS";
    }

    private String classifyException(IOException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof UnknownHostException) return "DNS";
            if (cause instanceof SSLException) return "TLS";
            if (cause instanceof SocketTimeoutException) return "TIMEOUT";
        }
        return "NETWORK_ERROR";
    }

    private String safeMessage(String type) {
        return switch (type) {
            case "DNS" -> "Endpoint name could not be resolved safely";
            case "TLS" -> "TLS connection failed";
            case "TIMEOUT" -> "HTTP request timed out";
            default -> "HTTP connection failed";
        };
    }

    private long elapsedMs(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
