package com.khoaphamlee.wallet.transfer.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Plain unit test: no Spring, no database. */
class NameMaskTests {

    @ParameterizedTest
    @CsvSource({
        "NGUYEN VAN A, NGUYEN V*** A",
        "Nguyễn Thị Minh Anh, Nguyễn T*** M*** Anh",
        "Lê Đức Ánh, Lê Đ*** Ánh",
        "Pham Khoa, P*** Khoa",
        "Khoa, K***",
        "A, A***",
        "'  Pham   Le  Khoa ', Pham L*** Khoa",
    })
    void hidesPartOfTheName(String fullName, String expected) {
        assertThat(NameMask.mask(fullName)).isEqualTo(expected);
    }

    @Test
    void neverCutsACharacterInHalf() {
        assertThat(NameMask.mask("\uD83D\uDE00abc")).isEqualTo("\uD83D\uDE00***");
    }

    @Test
    void emptyNameDoesNotFail() {
        assertThat(NameMask.mask(" ")).isEqualTo("***");
    }
}
