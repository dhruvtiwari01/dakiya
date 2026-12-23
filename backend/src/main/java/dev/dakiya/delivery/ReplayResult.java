package dev.dakiya.delivery;

import java.util.UUID;

public record ReplayResult(UUID deliveryId, UUID replayedFrom, boolean queued) {
}
