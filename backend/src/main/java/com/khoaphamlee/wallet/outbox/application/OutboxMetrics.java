package com.khoaphamlee.wallet.outbox.application;

import com.khoaphamlee.wallet.outbox.domain.OutboxStatus;
import com.khoaphamlee.wallet.outbox.infra.OutboxEventRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Shows when events, and with them the emails, are stuck. The numbers are read from the database each
 * time Prometheus asks.
 */
@Component
class OutboxMetrics implements MeterBinder {

    private final OutboxEventRepository events;
    private final Clock clock;

    OutboxMetrics(OutboxEventRepository events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        countGauge(registry, OutboxStatus.NEW, events::countNew);
        countGauge(registry, OutboxStatus.FAILED, events::countFailed);
        // The better sign of a problem: under load there are always new events, but none stays for long.
        Gauge.builder("wallet.outbox.oldest.waiting", this::oldestWaitingSeconds)
                .description("How long the oldest NEW event has been waiting")
                .baseUnit("seconds")
                .register(registry);
    }

    private static void countGauge(MeterRegistry registry, OutboxStatus status, Supplier<Number> count) {
        Gauge.builder("wallet.outbox.events", count)
                .description("Events that are waiting (NEW) or were given up (FAILED)")
                .tag("status", status.name())
                .register(registry);
    }

    private double oldestWaitingSeconds() {
        return events.findOldestNewCreatedAt()
                .map(createdAt -> Duration.between(createdAt, clock.instant()).toMillis() / 1000.0)
                .orElse(0.0);
    }
}
