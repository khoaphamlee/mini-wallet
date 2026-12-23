package com.khoaphamlee.wallet.transfer.domain;

/**
 * Hides part of a full name, so the sender can recognise the recipient but a stranger cannot learn the
 * whole name from a phone number (US-07).
 */
public final class NameMask {

    private static final String HIDDEN = "***";

    private NameMask() {}

    /**
     * Keeps the first and the last word and masks the words between them: {@code NGUYEN VAN A} becomes
     * {@code NGUYEN V*** A}. Shorter names have nothing in between, so the first word is masked
     * instead: {@code Pham Khoa} becomes {@code P*** Khoa}, and {@code Khoa} becomes {@code K***}.
     *
     * <p>There are always three stars, so the mask does not reveal how long a word is.
     */
    public static String mask(String fullName) {
        String[] words = fullName.strip().split("\\s+");
        int last = words.length - 1;
        if (last < 2) {
            words[0] = maskWord(words[0]);
        }
        for (int i = 1; i < last; i++) {
            words[i] = maskWord(words[i]);
        }
        return String.join(" ", words);
    }

    /** Uses code points, because some characters take two {@code char} values. */
    private static String maskWord(String word) {
        return word.isEmpty() ? HIDDEN : Character.toString(word.codePointAt(0)) + HIDDEN;
    }
}
