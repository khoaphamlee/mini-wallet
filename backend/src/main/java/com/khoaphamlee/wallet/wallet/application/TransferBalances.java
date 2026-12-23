package com.khoaphamlee.wallet.wallet.application;

/** Both balances right after a transfer, for the ledger. The recipient's balance is never shown to the sender. */
public record TransferBalances(long sender, long recipient) {}
