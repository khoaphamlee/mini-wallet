package com.khoaphamlee.wallet.notification.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the emails, read from {@code app.notification.*}.
 *
 * @param from sender of every email, for example {@code Mini Wallet <no-reply@example.com>}
 */
@ConfigurationProperties(prefix = "app.notification")
public record NotificationProperties(String from) {

    /** Fails at startup instead of later, when the first email is sent. */
    public NotificationProperties {
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("app.notification.from is required");
        }
    }
}
