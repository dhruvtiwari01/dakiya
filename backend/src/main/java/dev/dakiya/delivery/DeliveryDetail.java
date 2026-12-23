package dev.dakiya.delivery;

import java.util.List;

public record DeliveryDetail(DeliverySummary delivery, List<AttemptView> attempts) {
}
