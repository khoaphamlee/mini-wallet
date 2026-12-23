package com.khoaphamlee.wallet.payment.application;

import com.khoaphamlee.wallet.common.crypto.Hashing;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.payment.infra.PaymentOrderRepository;
import com.khoaphamlee.wallet.transaction.application.NewTopup;
import com.khoaphamlee.wallet.transaction.application.TransactionService;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates top-up orders (US-06). The balance changes later, when the gateway's callback succeeds. */
@Service
public class TopupService {

    /** BR-03. */
    static final long MIN_AMOUNT = 10_000;

    static final long MAX_AMOUNT = 50_000_000;

    private final WalletService walletService;
    private final TransactionService transactionService;
    private final PaymentOrderRepository orders;
    private final PaymentGateway gateway;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public TopupService(
            WalletService walletService,
            TransactionService transactionService,
            PaymentOrderRepository orders,
            PaymentGateway gateway,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this.walletService = walletService;
        this.transactionService = transactionService;
        this.orders = orders;
        this.gateway = gateway;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * Creates a {@code PENDING} transaction and its payment order. A repeated request with the same key
     * and amount returns the order that already exists.
     *
     * <p>This method is deliberately not {@code @Transactional}. The gateway must be called outside a
     * database transaction, and after a duplicate key error PostgreSQL only allows new queries in a new
     * transaction. {@link TransactionTemplate} covers just the two INSERTs.
     *
     * @throws BusinessException {@code AMOUNT_OUT_OF_RANGE}, {@code IDEMPOTENCY_KEY_REUSED}, {@code
     *     WALLET_NOT_FOUND} or {@code WALLET_LOCKED}
     */
    public TopupResult create(UUID userId, UUID idempotencyKey, long amount) {
        if (amount < MIN_AMOUNT || amount > MAX_AMOUNT) {
            throw new BusinessException(
                    ErrorCode.AMOUNT_OUT_OF_RANGE,
                    "Top-up amount must be between " + MIN_AMOUNT + " and " + MAX_AMOUNT + " VND");
        }

        String requestHash = requestHash(amount);
        Optional<TopupResult> existing = findExisting(userId, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return existing.get();
        }

        UUID userWalletId = walletService.getActiveWalletId(userId);
        UUID systemWalletId = walletService.getSystemTopupWalletId();
        NewTopup topup = new NewTopup(systemWalletId, userWalletId, amount, userId, idempotencyKey, requestHash);

        UUID orderId = UUID.randomUUID();
        // PostgreSQL stores microseconds. Cut the rest now, so a repeated request returns the same value.
        Instant expiresAt = clock.instant().plus(PaymentOrder.TIME_TO_PAY).truncatedTo(ChronoUnit.MICROS);
        String paymentUrl = gateway.createPaymentUrl(orderId, amount, expiresAt);

        try {
            return transactionTemplate.execute(status -> {
                TransactionSummary transaction = transactionService.createPendingTopup(topup);
                PaymentOrder order = orders.save(PaymentOrder.create(
                        orderId, transaction.id(), gateway.provider(), amount, paymentUrl, expiresAt));
                return new TopupResult(transaction, order);
            });
        } catch (DataIntegrityViolationException ex) {
            // Two requests with the same key can both pass the check above. UNIQUE (created_by,
            // idempotency_key) stops the second one, which then returns the first one's order.
            // If there is no such order, another constraint failed: that is a bug, so rethrow it.
            return findExisting(userId, idempotencyKey, requestHash).orElseThrow(() -> ex);
        }
    }

    /**
     * Two requests with the same hash ask for the same top-up. Used for both idempotency layers, Redis and
     * the database. The TOPUP prefix keeps it different from any other kind of request with the same key.
     */
    public String requestHash(long amount) {
        return Hashing.sha256Hex("TOPUP|" + amount);
    }

    private Optional<TopupResult> findExisting(UUID userId, UUID idempotencyKey, String requestHash) {
        return transactionService
                .findByIdempotencyKey(userId, idempotencyKey, requestHash)
                .map(transaction -> new TopupResult(
                        transaction,
                        // Both rows are committed together, so a top-up always has an order.
                        orders.findByTransactionId(transaction.id()).orElseThrow()));
    }
}
