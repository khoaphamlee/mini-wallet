package com.khoaphamlee.wallet.reconciliation.application;

import com.khoaphamlee.wallet.common.time.VietnamTime;
import com.khoaphamlee.wallet.reconciliation.infra.ReconciliationRepository;
import com.khoaphamlee.wallet.reconciliation.infra.ReconciliationRepository.TransactionDifference;
import com.khoaphamlee.wallet.reconciliation.infra.ReconciliationRepository.WalletDifference;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Checks every night that balances and ledger agree (US-12).
 *
 * <p>It only reports differences and never corrects a customer balance: a wrong balance has a cause,
 * and changing it automatically would hide that.
 */
@Component
public class ReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);

    private final ReconciliationRepository repository;

    /** Differences found by the last run. 0 after a restart, until the next run. */
    private final AtomicInteger differences = new AtomicInteger();

    public ReconciliationJob(ReconciliationRepository repository, MeterRegistry meterRegistry) {
        this.repository = repository;
        Gauge.builder("wallet.reconciliation.mismatches", differences, AtomicInteger::get)
                .description("Differences between balances and ledger found by the last reconciliation")
                .register(meterRegistry);
    }

    @Scheduled(cron = "0 0 2 * * *", zone = VietnamTime.ZONE_ID)
    public void reconcile() {
        List<WalletDifference> wallets = repository.findWalletDifferences();
        for (WalletDifference wallet : wallets) {
            log.error(
                    "Reconciliation: wallet {} has balance {}, but its ledger sums to {}",
                    wallet.walletId(),
                    wallet.balance(),
                    wallet.ledgerSum());
        }

        List<TransactionDifference> transactions = repository.findTransactionDifferences();
        for (TransactionDifference transaction : transactions) {
            log.error(
                    "Reconciliation: transaction {} is {} with {} ledger entries that sum to {}",
                    transaction.transactionId(),
                    transaction.status(),
                    transaction.entries(),
                    transaction.ledgerSum());
        }

        long ledgerSum = repository.sumLedger();
        if (ledgerSum != 0) {
            log.error("Reconciliation: the whole ledger sums to {} instead of 0", ledgerSum);
        }

        differences.set(wallets.size() + transactions.size() + (ledgerSum == 0 ? 0 : 1));
        repository.updateSystemWallets();

        if (wallets.isEmpty() && transactions.isEmpty() && ledgerSum == 0) {
            log.info("Reconciliation finished without differences");
        } else {
            log.error(
                    "Reconciliation found differences in {} wallets and {} transactions (at most {} of each are listed)",
                    wallets.size(),
                    transactions.size(),
                    ReconciliationRepository.MAX_DIFFERENCES);
        }
    }
}
