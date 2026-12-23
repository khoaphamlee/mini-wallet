package com.khoaphamlee.wallet.transfer.application;

import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.UserService;
import com.khoaphamlee.wallet.auth.application.UserSummary;
import com.khoaphamlee.wallet.common.crypto.Hashing;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.ledger.application.LedgerLine;
import com.khoaphamlee.wallet.ledger.application.LedgerService;
import com.khoaphamlee.wallet.outbox.application.OutboxService;
import com.khoaphamlee.wallet.transaction.application.NewTransfer;
import com.khoaphamlee.wallet.transaction.application.TransactionService;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transfer.domain.TransferPolicy;
import com.khoaphamlee.wallet.wallet.application.TransferBalances;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Moves money from one customer to another (US-08, ADR 0003). */
@Service
public class TransferService {

    private final PinService pinService;
    private final UserService userService;
    private final WalletService walletService;
    private final TransactionService transactionService;
    private final LedgerService ledgerService;
    private final OutboxService outboxService;
    private final TransactionTemplate transactionTemplate;
    private final TransferMetrics metrics;

    public TransferService(
            PinService pinService,
            UserService userService,
            WalletService walletService,
            TransactionService transactionService,
            LedgerService ledgerService,
            OutboxService outboxService,
            TransactionTemplate transactionTemplate,
            TransferMetrics metrics) {
        this.pinService = pinService;
        this.userService = userService;
        this.walletService = walletService;
        this.transactionService = transactionService;
        this.ledgerService = ledgerService;
        this.outboxService = outboxService;
        this.transactionTemplate = transactionTemplate;
        this.metrics = metrics;
    }

    /**
     * Transfers money, or returns the original result if this key was already used for the same request.
     *
     * <p>This method is deliberately not {@code @Transactional}. The PIN check is slow on purpose, so it
     * must finish before the wallets are locked, and it commits its own counter. After a failure, looking
     * for an existing transfer needs a new transaction. {@link TransactionTemplate} covers only
     * {@link #moveMoney}.
     *
     * @throws BusinessException the reason why no money was moved
     */
    public TransferResult transfer(TransferCommand command) {
        try {
            return transferOrReturnExisting(command);
        } catch (RuntimeException ex) {
            metrics.failed(ex);
            throw ex;
        }
    }

    private TransferResult transferOrReturnExisting(TransferCommand command) {
        TransferPolicy.requireAmountInRange(command.amount());
        UUID senderId = command.senderId();
        String toPhone = userService.normalizePhone(command.toPhone());
        String note = cleanNote(command.note());
        String requestHash = requestHash(command);

        Optional<TransferResult> existing = findExisting(senderId, command.idempotencyKey(), requestHash);
        if (existing.isPresent()) {
            return existing.get();
        }

        pinService.verify(senderId, command.pin());
        UserSummary recipient = userService.findActiveByPhone(toPhone).orElseThrow(TransferService::recipientNotFound);
        if (recipient.id().equals(senderId)) {
            throw new BusinessException(ErrorCode.SELF_TRANSFER_NOT_ALLOWED);
        }
        UUID fromWalletId = walletService.getActiveWalletId(senderId);
        UUID toWalletId = walletService.findWalletId(recipient.id()).orElseThrow(TransferService::recipientNotFound);
        NewTransfer transfer = new NewTransfer(
                fromWalletId, toWalletId, command.amount(), note, senderId, command.idempotencyKey(), requestHash);

        try {
            TransferResult result = transactionTemplate.execute(status -> moveMoney(transfer, recipient));
            metrics.succeeded(command.amount());
            return result;
        } catch (BusinessException | DataIntegrityViolationException ex) {
            // The same request may have succeeded while this one waited for the wallet locks. It may even
            // have used up the balance, so INSUFFICIENT_BALANCE would be the wrong answer here. UNIQUE
            // (created_by, idempotency_key) stops a second transfer; return the first one instead.
            return findExisting(senderId, command.idempotencyKey(), requestHash).orElseThrow(() -> ex);
        }
    }

    /** One database transaction: balances, transaction, ledger and event are saved together, or not at all. */
    private TransferResult moveMoney(NewTransfer transfer, UserSummary recipient) {
        long amount = transfer.amount();
        TransferBalances balances = walletService.transfer(transfer.fromWalletId(), transfer.toWalletId(), amount);
        TransactionSummary transaction = transactionService.createTransfer(transfer);

        // The sender's wallet is locked now, so no other transfer can change this total. This transfer is
        // already part of it, and its own time decides the day, even right at midnight.
        long sentToday = transactionService.sumTransfersSentOnDayOf(transfer.fromWalletId(), transaction.createdAt());
        TransferPolicy.requireWithinDailyLimit(sentToday, amount);

        ledgerService.record(
                transaction.id(),
                List.of(
                        LedgerLine.forCustomer(transfer.fromWalletId(), -amount, balances.sender()),
                        LedgerLine.forCustomer(transfer.toWalletId(), amount, balances.recipient())));
        outboxService.append(
                TransferSucceeded.TYPE,
                transaction.id(),
                new TransferSucceeded(
                        transaction.id(),
                        transaction.referenceCode(),
                        transfer.createdBy(),
                        recipient.id(),
                        amount,
                        transaction.note(),
                        transaction.createdAt()));
        return new TransferResult(transaction, balances.sender(), Recipient.from(recipient));
    }

    /** Built from saved data, so a repeated request gets the same answer as the first one. */
    private Optional<TransferResult> findExisting(UUID senderId, UUID idempotencyKey, String requestHash) {
        return transactionService
                .findByIdempotencyKey(senderId, idempotencyKey, requestHash)
                .map(transaction -> new TransferResult(
                        transaction,
                        ledgerService.getBalanceAfter(transaction.id(), transaction.fromWalletId()),
                        Recipient.from(userService.getSummary(walletService.getOwnerId(transaction.toWalletId())))));
    }

    /**
     * Two requests with the same hash ask for the same transfer. Used for both idempotency layers, Redis
     * and the database.
     *
     * <p>The TRANSFER prefix keeps this hash different from a top-up with the same key. The note comes last
     * because it is free text and may contain the separator. The PIN is left out: it is a secret, and a
     * client may retry with a corrected one.
     *
     * @throws BusinessException {@code VALIDATION_ERROR} if the phone number is not valid
     */
    public String requestHash(TransferCommand command) {
        String toPhone = userService.normalizePhone(command.toPhone());
        String note = cleanNote(command.note());
        return Hashing.sha256Hex("TRANSFER|" + toPhone + "|" + command.amount() + "|" + (note == null ? "" : note));
    }

    private static String cleanNote(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }

    private static BusinessException recipientNotFound() {
        return new BusinessException(ErrorCode.RECIPIENT_NOT_FOUND);
    }
}
