# Dakiya receiver SDK

This plain Java 21 library verifies Dakiya's timestamped HMAC signatures and provides an in-memory duplicate-event guard. It has no Spring dependency.

```java
var verifier = new SignatureVerifier();
var result = verifier.verify(
    List.of(currentSecret, previousSecret),
    headers.getFirst("Dakiya-Timestamp"),
    headers.getFirst("Dakiya-Signature"),
    rawRequestBody,
    Duration.ofMinutes(5));

if (!result.valid()) {
    return respond(401);
}
if (!idempotencyStore.rememberIfNew(headers.getFirst("Dakiya-Event-Id"))) {
    return respond(200); // this event was already handled
}
return process(rawRequestBody);
```

Create `InMemoryIdempotencyStore` with an expiry suitable for the receiver. It is process-local and loses its entries on restart; use a durable application store when duplicate protection must survive restarts or span several receiver instances.

Build and run tests with `./mvnw verify` (Windows: `mvnw.cmd verify`). The known HMAC vector shared with the backend is in `../../docs/api/signature-test-vectors.json`.
