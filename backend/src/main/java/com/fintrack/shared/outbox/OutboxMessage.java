package com.fintrack.shared.outbox;

import java.time.Instant;
import java.util.UUID;

/** Uma linha de {@code outbox_events}; {@code payload} é o JSON com a versão, a correlação e os dados. */
public record OutboxMessage(UUID id, String aggregateType, UUID aggregateId, String eventType, String payload,
        Instant occurredAt) {
}
