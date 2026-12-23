package com.khoaphamlee.wallet.transaction.domain;

import com.khoaphamlee.wallet.common.time.VietnamTime;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * Readable transaction code for users and support, for example {@code TX2611097K3M9QX2AB}: {@code TX},
 * the date in Vietnam, then 10 random characters.
 *
 * <p>10 characters from an alphabet of 32 are 50 random bits. Even with a million transactions in one
 * day, the chance of a single collision is below 0.05%, and the UNIQUE constraint would reject it.
 */
public final class ReferenceCode {

    private static final String PREFIX = "TX";
    private static final int RANDOM_LENGTH = 10;

    /** Digits and capital letters without I, L, O and U, which are easy to misread. */
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyMMdd").withZone(VietnamTime.ZONE);
    private static final SecureRandom RANDOM = new SecureRandom();

    private ReferenceCode() {}

    public static String generate(Instant now) {
        StringBuilder code = new StringBuilder(PREFIX).append(DATE.format(now));
        for (int i = 0; i < RANDOM_LENGTH; i++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
