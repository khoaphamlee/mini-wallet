package com.khoaphamlee.wallet.ledger.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.ledger.domain.LedgerEntry;
import java.lang.reflect.Method;
import org.hibernate.annotations.Immutable;
import org.junit.jupiter.api.Test;

/** Guards the insert-only rule: fails if someone switches to {@code JpaRepository}, for example. */
class LedgerEntryRepositoryTests {

    /** Add new read methods to this list on purpose; never add one that updates or deletes. */
    @Test
    void repositoryOnlyInsertsAndReads() {
        assertThat(LedgerEntryRepository.class.getMethods())
                .extracting(Method::getName)
                .containsExactlyInAnyOrder(
                        "saveAll", "findByTransactionIdAndWalletId", "findByWalletIdAndTransactionIdIn");
    }

    @Test
    void entityIsImmutable() {
        assertThat(LedgerEntry.class).hasAnnotation(Immutable.class);
    }
}
