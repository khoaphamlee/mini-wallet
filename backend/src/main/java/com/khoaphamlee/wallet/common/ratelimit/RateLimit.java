package com.khoaphamlee.wallet.common.ratelimit;

/** The limits of BR-14: how many requests one client may send per minute. */
public enum RateLimit {
    LOGIN(5, Scope.IP),
    REGISTER(5, Scope.IP),
    TRANSFER(10, Scope.USER),
    RECIPIENT_LOOKUP(20, Scope.USER);

    /** Who a limit is counted for. {@code USER} only works on endpoints that need a token. */
    enum Scope {
        IP,
        USER
    }

    private final int perMinute;
    private final Scope scope;

    RateLimit(int perMinute, Scope scope) {
        this.perMinute = perMinute;
        this.scope = scope;
    }

    int perMinute() {
        return perMinute;
    }

    Scope scope() {
        return scope;
    }
}
