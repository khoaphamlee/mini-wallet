package com.khoaphamlee.wallet.payment.application;

import com.khoaphamlee.wallet.common.transaction.AfterCommit;
import com.khoaphamlee.wallet.transaction.domain.FailureReason;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** {@code wallet_topups_total}: finished top-ups. Those still waiting for a payment are not counted. */
@Component
public class TopupMetrics {

    private final MeterRegistry registry;

    TopupMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Created now, so they start at 0. Prometheus does not see the first increase of a counter that
        // did not exist before.
        counter("SUCCESS");
        for (FailureReason reason : FailureReason.values()) {
            counter(reason.name());
        }
    }

    void succeeded() {
        AfterCommit.run(() -> counter("SUCCESS").increment());
    }

    void failed(FailureReason reason) {
        AfterCommit.run(() -> counter(reason.name()).increment());
    }

    /** Returns the existing counter if there is one. */
    private Counter counter(String result) {
        return Counter.builder("wallet.topups")
                .description("Finished top-ups by result: SUCCESS or the failure reason")
                .tag("result", result)
                .register(registry);
    }
}
