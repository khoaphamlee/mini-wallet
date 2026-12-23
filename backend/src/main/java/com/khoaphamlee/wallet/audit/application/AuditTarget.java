package com.khoaphamlee.wallet.audit.application;

import java.util.UUID;

/** What an action was done to, if that is not the actor. */
public record AuditTarget(String type, String id) {

    public static AuditTarget wallet(UUID walletId) {
        return new AuditTarget("WALLET", walletId.toString());
    }
}
