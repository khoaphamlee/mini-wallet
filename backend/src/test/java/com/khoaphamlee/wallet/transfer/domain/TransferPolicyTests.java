package com.khoaphamlee.wallet.transfer.domain;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.common.error.BusinessException;
import org.junit.jupiter.api.Test;

/** BR-04 and BR-05. Plain unit test: no Spring, no database. */
class TransferPolicyTests {

    @Test
    void amountRangeIncludesBothEnds() {
        assertThatCode(() -> TransferPolicy.requireAmountInRange(1_000)).doesNotThrowAnyException();
        assertThatCode(() -> TransferPolicy.requireAmountInRange(20_000_000)).doesNotThrowAnyException();
        assertThatThrownBy(() -> TransferPolicy.requireAmountInRange(999)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> TransferPolicy.requireAmountInRange(20_000_001))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void dailyTotalMayReachTheLimit() {
        assertThatCode(() -> TransferPolicy.requireWithinDailyLimit(50_000_000, 20_000_000))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> TransferPolicy.requireWithinDailyLimit(50_000_001, 20_000_000))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("you can still send 19999999 VND today");
    }
}
