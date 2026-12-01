package com.khoaphamlee.wallet.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.khoaphamlee.wallet.ledger.domain.LedgerEntry;
import com.khoaphamlee.wallet.ledger.infra.LedgerEntryRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Unit tests of the sum-to-zero rule: no Spring and no database. */
@ExtendWith(MockitoExtension.class)
class LedgerServiceTests {

    private static final UUID TRANSACTION_ID = UUID.randomUUID();
    private static final UUID ALICE_WALLET = UUID.randomUUID();
    private static final UUID BOB_WALLET = UUID.randomUUID();
    private static final UUID SYSTEM_WALLET = UUID.randomUUID();

    @Mock
    private LedgerEntryRepository entries;

    @InjectMocks
    private LedgerService ledgerService;

    @Captor
    private ArgumentCaptor<List<LedgerEntry>> saved;

    @Test
    void transferWritesTwoCustomerEntriesWithBalances() {
        ledgerService.record(
                TRANSACTION_ID,
                List.of(
                        LedgerLine.forCustomer(ALICE_WALLET, -30_000, 70_000),
                        LedgerLine.forCustomer(BOB_WALLET, 30_000, 30_000)));

        verify(entries).saveAll(saved.capture());
        assertThat(saved.getValue())
                .extracting(
                        LedgerEntry::getTransactionId,
                        LedgerEntry::getWalletId,
                        LedgerEntry::getAmount,
                        LedgerEntry::getBalanceAfter)
                .containsExactly(
                        tuple(TRANSACTION_ID, ALICE_WALLET, -30_000L, 70_000L),
                        tuple(TRANSACTION_ID, BOB_WALLET, 30_000L, 30_000L));
    }

    @Test
    void topUpLeavesTheSystemBalanceEmpty() {
        ledgerService.record(
                TRANSACTION_ID,
                List.of(
                        LedgerLine.forSystem(SYSTEM_WALLET, -50_000),
                        LedgerLine.forCustomer(ALICE_WALLET, 50_000, 50_000)));

        verify(entries).saveAll(saved.capture());
        assertThat(saved.getValue())
                .extracting(LedgerEntry::getWalletId, LedgerEntry::getBalanceAfter)
                .containsExactly(tuple(SYSTEM_WALLET, null), tuple(ALICE_WALLET, 50_000L));
    }

    @Test
    void rejectsLinesThatDoNotSumToZero() {
        List<LedgerLine> oneDongShort = List.of(
                LedgerLine.forCustomer(ALICE_WALLET, -30_000, 70_000),
                LedgerLine.forCustomer(BOB_WALLET, 29_999, 29_999));

        assertThatThrownBy(() -> ledgerService.record(TRANSACTION_ID, oneDongShort))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Ledger lines must sum to zero, got -1");
        verifyNoInteractions(entries);
    }

    /** An empty list sums to zero, so the sum check alone would accept it. */
    @Test
    void rejectsAnEmptyList() {
        assertThatThrownBy(() -> ledgerService.record(TRANSACTION_ID, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A transaction needs at least two ledger lines, got 0");
        verifyNoInteractions(entries);
    }

    @Test
    void rejectsASingleLine() {
        List<LedgerLine> creditOnly = List.of(LedgerLine.forCustomer(ALICE_WALLET, 50_000, 50_000));

        assertThatThrownBy(() -> ledgerService.record(TRANSACTION_ID, creditOnly))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A transaction needs at least two ledger lines, got 1");
        verifyNoInteractions(entries);
    }

    /** 4 × 2^62 = 2^64, which wraps around to exactly 0 in a {@code long}. */
    @Test
    void rejectsASumThatOverflowsBackToZero() {
        long huge = 1L << 62;
        List<LedgerLine> lines = List.of(
                LedgerLine.forSystem(UUID.randomUUID(), huge),
                LedgerLine.forSystem(UUID.randomUUID(), huge),
                LedgerLine.forSystem(UUID.randomUUID(), huge),
                LedgerLine.forSystem(UUID.randomUUID(), huge));
        assertThat(huge + huge + huge + huge).isZero();

        assertThatThrownBy(() -> ledgerService.record(TRANSACTION_ID, lines)).isInstanceOf(ArithmeticException.class);
        verifyNoInteractions(entries);
    }
}
