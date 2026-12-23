package com.khoaphamlee.wallet.transfer.application;

import com.khoaphamlee.wallet.common.error.BusinessException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** {@code wallet_transfers_total} and {@code wallet_transfer_amount}. A repeated request is not counted again. */
@Component
class TransferMetrics {

    private final MeterRegistry registry;
    private final Counter succeeded;
    private final Counter unexpectedErrors;
    private final DistributionSummary amount;

    TransferMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Created now, so they start at 0. Prometheus does not see the first increase of a counter that
        // did not exist before.
        this.succeeded = counter("SUCCESS");
        this.unexpectedErrors = counter("ERROR");
        this.amount = DistributionSummary.builder("wallet.transfer.amount")
                .description("Money sent by successful transfers, in VND")
                .register(registry);
    }

    void succeeded(long transferred) {
        succeeded.increment();
        amount.record(transferred);
    }

    void failed(RuntimeException ex) {
        if (ex instanceof BusinessException businessException) {
            counter(businessException.errorCode().name()).increment();
        } else {
            unexpectedErrors.increment();
        }
    }

    /** Returns the existing counter if there is one. */
    private Counter counter(String result) {
        return Counter.builder("wallet.transfers")
                .description("Transfers by result: SUCCESS, an error code, or ERROR")
                .tag("result", result)
                .register(registry);
    }
}
