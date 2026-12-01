package com.khoaphamlee.wallet.transaction.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ReferenceCodeTests {

    @Test
    void usesTheDateInVietnam() {
        // 18:00 UTC on 9 November is already 01:00 on 10 November in Vietnam.
        String code = ReferenceCode.generate(Instant.parse("2026-11-09T18:00:00Z"));

        assertThat(code).matches("TX261110[0-9A-HJKMNP-TV-Z]{10}").hasSizeLessThanOrEqualTo(20);
    }

    @Test
    void codesAreDifferent() {
        Instant now = Instant.now();

        assertThat(ReferenceCode.generate(now)).isNotEqualTo(ReferenceCode.generate(now));
    }
}
