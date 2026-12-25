package dev.dakiya.worker;

import dev.dakiya.delivery.ClaimedDelivery;
import dev.dakiya.delivery.DeliveryQueue;
import dev.dakiya.delivery.DeliveryResult;
import dev.dakiya.delivery.DeliverySender;
import dev.dakiya.circuitbreaker.EndpointCircuitBreaker;
import dev.dakiya.ratelimit.EndpointTokenBucket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class DeliveryWorker {
    private final DeliveryQueue queue;
    private final DeliverySender sender;
    private final RetryBackoff retryBackoff;
    private final EndpointCircuitBreaker circuitBreaker;
    private final EndpointTokenBucket tokenBucket;
    private final EndpointConcurrencyLeases concurrencyLeases;
    private final AdaptiveConcurrency adaptiveConcurrency;
    private final long leaseTimeoutMs;
    private final int batchSize;

    public DeliveryWorker(
            DeliveryQueue queue,
            DeliverySender sender,
            RetryBackoff retryBackoff,
            EndpointCircuitBreaker circuitBreaker,
            EndpointTokenBucket tokenBucket,
            EndpointConcurrencyLeases concurrencyLeases,
            AdaptiveConcurrency adaptiveConcurrency,
            @Value("${dakiya.worker.lease-timeout-ms:120000}") long leaseTimeoutMs,
            @Value("${dakiya.worker.batch-size:10}") int batchSize) {
        if (batchSize < 1) throw new IllegalArgumentException("Worker batch size must be positive");
        this.queue = queue;
        this.sender = sender;
        this.retryBackoff = retryBackoff;
        this.circuitBreaker = circuitBreaker;
        this.tokenBucket = tokenBucket;
        this.concurrencyLeases = concurrencyLeases;
        this.adaptiveConcurrency = adaptiveConcurrency;
        this.leaseTimeoutMs = leaseTimeoutMs;
        this.batchSize = batchSize;
    }

    public int runBatch() {
        List<ClaimedDelivery> claimed = queue.claimBatch(batchSize);
        if (claimed.isEmpty()) return 0;

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> tasks = new ArrayList<>(claimed.size());
            for (ClaimedDelivery delivery : claimed) tasks.add(executor.submit(() -> deliver(delivery)));
            for (Future<?> task : tasks) {
                try {
                    task.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Worker batch was interrupted", e);
                } catch (ExecutionException e) {
                    throw new IllegalStateException("Delivery processing failed", e.getCause());
                }
            }
        }
        return claimed.size();
    }

    private void deliver(ClaimedDelivery delivery) {
        EndpointCircuitBreaker.Permit permit = circuitBreaker.acquire(delivery.endpointId());
        if (!permit.allowed()) {
            queue.rescheduleWithoutAttempt(delivery, permit.retryAt() == null ? Instant.now().plusSeconds(1) : permit.retryAt());
            return;
        }
        EndpointTokenBucket.Decision rate = tokenBucket.tryConsume(delivery.endpointId(),
                delivery.rateLimitCapacity(), delivery.rateLimitPerSecond());
        if (!rate.allowed()) {
            circuitBreaker.releaseProbe(delivery.endpointId(), permit);
            queue.rescheduleWithoutAttempt(delivery, Instant.now().plusMillis(Math.max(1, rate.waitMs())));
            return;
        }
        if (!concurrencyLeases.acquire(delivery.endpointId(), delivery.deliveryId(), delivery.concurrencyLimit(), leaseTimeoutMs)) {
            circuitBreaker.releaseProbe(delivery.endpointId(), permit);
            queue.rescheduleWithoutAttempt(delivery, Instant.now().plusMillis(100));
            return;
        }
        try {
            DeliveryResult result = sender.send(delivery);
            circuitBreaker.record(delivery.endpointId(), permit, result.succeeded());
            adaptiveConcurrency.record(delivery.endpointId(), result);
            Instant retryAt = result.retryAfter() != null && result.retryAfter().isAfter(Instant.now())
                    ? result.retryAfter() : result.succeeded() ? null : Instant.now().plus(retryBackoff.delayForAttempt(delivery.attemptNumber()));
            queue.recordResult(delivery, result, retryAt);
        } finally {
            concurrencyLeases.release(delivery.endpointId(), delivery.deliveryId());
        }
    }
}
