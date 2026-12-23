package com.khoaphamlee.wallet.history.api;

import com.khoaphamlee.wallet.history.application.HistoryItem;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transfer.api.TransactionResponse;
import java.util.List;
import org.springframework.data.domain.Page;

/** One page of a user's transactions, as defined in {@code docs/openapi.yaml}. {@code page} starts at 0. */
public record TransactionPage(
        List<TransactionResponse> content, int page, int size, long totalElements, int totalPages) {

    static TransactionPage from(Page<HistoryItem> items) {
        return new TransactionPage(
                items.getContent().stream().map(TransactionPage::toResponse).toList(),
                items.getNumber(),
                items.getSize(),
                items.getTotalElements(),
                items.getTotalPages());
    }

    static TransactionResponse toResponse(HistoryItem item) {
        TransactionSummary transaction = item.transaction();
        return new TransactionResponse(
                transaction.id(),
                transaction.referenceCode(),
                transaction.type().name(),
                transaction.status().name(),
                item.incoming() ? "IN" : "OUT",
                transaction.amount(),
                item.balanceAfter(),
                item.counterparty() == null
                        ? null
                        : new TransactionResponse.Counterparty(
                                item.counterparty().phone(), item.counterparty().maskedName()),
                transaction.note(),
                transaction.failureReason() == null
                        ? null
                        : transaction.failureReason().name(),
                transaction.createdAt(),
                transaction.completedAt());
    }
}
