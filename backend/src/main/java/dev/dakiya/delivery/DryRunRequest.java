package dev.dakiya.delivery;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DryRunRequest(String testUrl, List<UUID> eventIds, String eventType, Instant from, Instant to) { }
