package com.khoaphamlee.wallet.payment.application;

import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;

/** A top-up transaction together with its payment order. */
public record TopupResult(TransactionSummary transaction, PaymentOrder order) {}
