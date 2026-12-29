package dev.dakiya.receiver;

public interface IdempotencyStore {
    boolean rememberIfNew(String eventId);
}
