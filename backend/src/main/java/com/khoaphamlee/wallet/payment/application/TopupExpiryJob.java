package com.khoaphamlee.wallet.payment.application;

import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.payment.infra.PaymentOrderRepository;
import com.khoaphamlee.wallet.transaction.application.TransactionService;
import com.khoaphamlee.wallet.transaction.domain.FailureReason;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Closes top-ups that nobody paid in time (BR-09). */
@Component
public class TopupExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(TopupExpiryJob.class);

    private final PaymentOrderRepository orders;
    private final TransactionService transactionService;
    private final TransactionTemplate transactionTemplate;
    private final TopupMetrics metrics;
    private final Clock clock;

    public TopupExpiryJob(
            PaymentOrderRepository orders,
            TransactionService transactionService,
            TransactionTemplate transactionTemplate,
            TopupMetrics metrics,
            Clock clock) {
        this.orders = orders;
        this.transactionService = transactionService;
        this.transactionTemplate = transactionTemplate;
        this.metrics = metrics;
        this.clock = clock;
    }

    /**
     * Every order has its own short transaction, so one that cannot be expired does not stop the
     * others, and a callback never waits for the whole run. The next run tries it again.
     */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    public void expireUnpaidTopups() {
        int expired = 0;
        for (UUID orderId : orders.findIdsToExpire(clock.instant())) {
            try {
                if (Boolean.TRUE.equals(transactionTemplate.execute(status -> expire(orderId)))) {
                    expired++;
                }
            } catch (RuntimeException ex) {
                log.error("Could not expire order {}", orderId, ex);
            }
        }
        if (expired > 0) {
            log.info("Expired {} unpaid top-ups", expired);
        }
    }

    /** Uses the same row lock as the callback: whoever comes second finds a closed order. */
    private boolean expire(UUID orderId) {
        PaymentOrder order = orders.findByIdForUpdate(orderId).orElseThrow();
        if (!order.isOpen()) {
            return false;
        }
        order.markExpired();
        transactionService.markFailed(order.getTransactionId(), FailureReason.PAYMENT_EXPIRED);
        metrics.failed(FailureReason.PAYMENT_EXPIRED);
        return true;
    }
}
