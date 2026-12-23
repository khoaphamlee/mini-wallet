package com.khoaphamlee.wallet.admin.application;

import com.khoaphamlee.wallet.auth.application.UserSummary;
import com.khoaphamlee.wallet.wallet.application.WalletDetails;

/** A customer wallet with its owner. */
public record AdminWallet(WalletDetails wallet, UserSummary owner) {}
