package com.khoaphamlee.wallet.payment.application;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.ledger.application.LedgerLine;
import com.khoaphamlee.wallet.ledger.application.LedgerService;
import com.khoaphamlee.wallet.outbox.application.OutboxService;
import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import com.khoaphamlee.wallet.payment.infra.PaymentOrderRepository;
import com.khoaphamlee.wallet.transaction.application.TransactionService;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transaction.domain.FailureReason;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import java.time.Clock;
import java.util.List;
import java.util.OptionalLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Finishes a top-up when the gateway reports its result (US-06). */
@Service
public class PaymentCallbackService {

    private static final Logger log = LoggerFactory.getLogger(PaymentCallbackService.class);

    private final PaymentOrderRepository orders;
    private final TransactionService transactionService;
    private final WalletService walletService;
    private final LedgerService ledgerService;
    private final OutboxService outboxService;
    private final TopupMetrics metrics;
    private final Clock clock;

    public PaymentCallbackService(
            PaymentOrderRepository orders,
            TransactionService transactionService,
            WalletService walletService,
            LedgerService ledgerService,
            OutboxService outboxService,
            TopupMetrics metrics,
            Clock clock) {
        this.orders = orders;
        this.transactionService = transactionService;
        this.walletService = walletService;
        this.ledgerService = ledgerService;
        this.outboxService = outboxService;
        this.metrics = metrics;
        this.clock = clock;
    }

    /**
     * Applies a callback whose signature was already checked. The order, transaction, balance,
     * ledger and event are saved together or not at all.
     *
     * <p>Gateways may send a callback several times, even at the same moment. The first one locks the
     * order row; the others wait, then see that the order is no longer {@code CREATED} and do nothing.
     * Returning normally means "received", so the gateway stops sending it.
     *
     * <p>Lock order: payment order, then the user's wallet. The system wallet is never locked (ADR
     * 0005).
     *
     * @throws BusinessException {@code PAYMENT_ORDER_NOT_FOUND} or {@code AMOUNT_MISMATCH}
     */
    @Transactional
    public void handle(PaymentCallback callback) {
        PaymentOrder order = orders.findByIdForUpdate(callback.orderId())
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_ORDER_NOT_FOUND));

        if (order.getAmount() != callback.amount()) {
            log.warn(
                    "Payment callback for order {} has amount {}, expected {}",
                    order.getId(),
                    callback.amount(),
                    order.getAmount());
            throw new BusinessException(ErrorCode.AMOUNT_MISMATCH);
        }
        if (order.isExpiredWithoutPayment() && callback.result() == PaymentResult.SUCCESS) {
            order.recordLatePayment(callback.providerRef(), callback.rawJson());
            warnPaidTooLate(order);
            return;
        }
        if (!order.isOpen()) {
            log.info(
                    "Ignored {} callback for order {}, which is already {}",
                    callback.result(),
                    order.getId(),
                    order.getStatus());
            return;
        }

        // Checked here too, so the result does not depend on whether the expiry job has already run.
        if (order.isExpiredAt(clock.instant())) {
            expire(order, callback);
        } else if (callback.result() == PaymentResult.FAILED) {
            order.markFailed(callback.providerRef(), callback.rawJson());
            transactionService.markFailed(order.getTransactionId(), FailureReason.PAYMENT_FAILED);
            metrics.failed(FailureReason.PAYMENT_FAILED);
            log.info("Payment failed for order {}", order.getId());
        } else {
            complete(order, callback);
        }
    }

    private void expire(PaymentOrder order, PaymentCallback callback) {
        order.markExpired(callback.providerRef(), callback.rawJson());
        transactionService.markFailed(order.getTransactionId(), FailureReason.PAYMENT_EXPIRED);
        metrics.failed(FailureReason.PAYMENT_EXPIRED);
        if (callback.result() == PaymentResult.SUCCESS) {
            warnPaidTooLate(order);
        }
    }

    private static void warnPaidTooLate(PaymentOrder order) {
        log.warn("Order {} was paid after it expired: refund it manually", order.getId());
    }

    private void complete(PaymentOrder order, PaymentCallback callback) {
        // The gateway has the money, whatever happens to the wallet.
        order.markPaid(callback.providerRef(), callback.rawJson());

        TransactionSummary transaction = transactionService.getById(order.getTransactionId());
        OptionalLong balanceAfter = walletService.creditIfActive(transaction.toWalletId(), order.getAmount());
        if (balanceAfter.isEmpty()) {
            transactionService.markFailed(transaction.id(), FailureReason.WALLET_LOCKED);
            metrics.failed(FailureReason.WALLET_LOCKED);
            log.warn("Order {} was paid but its wallet is locked: refund it manually", order.getId());
            return;
        }

        transactionService.markSucceeded(transaction.id());
        ledgerService.record(
                transaction.id(),
                List.of(
                        LedgerLine.forSystem(transaction.fromWalletId(), -order.getAmount()),
                        LedgerLine.forCustomer(transaction.toWalletId(), order.getAmount(), balanceAfter.getAsLong())));
        outboxService.append(
                TopupSucceeded.TYPE,
                transaction.id(),
                new TopupSucceeded(
                        transaction.id(),
                        transaction.referenceCode(),
                        walletService.getOwnerId(transaction.toWalletId()),
                        order.getAmount(),
                        clock.instant()));
        metrics.succeeded();
        log.info("Top-up succeeded for order {}", order.getId());
    }
}
