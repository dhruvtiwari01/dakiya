package dev.dakiya.worker;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
public class ScheduledDeliveryWorker {
    private final DeliveryWorker worker;

    public ScheduledDeliveryWorker(DeliveryWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${dakiya.worker.poll-interval-ms:1000}")
    public void poll() {
        worker.runBatch();
    }
}
