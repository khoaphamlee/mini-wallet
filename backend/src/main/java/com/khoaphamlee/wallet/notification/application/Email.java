package com.khoaphamlee.wallet.notification.application;

/** A plain text email. Not HTML: the note of a transfer is written by another user. */
public record Email(String to, String subject, String text) {

    /** Records print every field by default; never let an email address end up in a log. */
    @Override
    public String toString() {
        return "Email[to=***, subject=" + subject + "]";
    }
}
