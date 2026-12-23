package com.khoaphamlee.wallet.history.api;

import com.khoaphamlee.wallet.history.application.HistoryService;
import com.khoaphamlee.wallet.transaction.domain.TransactionStatus;
import com.khoaphamlee.wallet.transaction.domain.TransactionType;
import com.khoaphamlee.wallet.transfer.api.TransactionResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The transaction history of the logged-in user. */
@RestController
@RequestMapping("/api/v1/transactions")
public class TransactionController {

    private final HistoryService historyService;

    public TransactionController(HistoryService historyService) {
        this.historyService = historyService;
    }

    @GetMapping
    public TransactionPage list(
            @RequestParam(required = false) TransactionType type,
            @RequestParam(required = false) TransactionStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal Jwt accessToken) {
        return TransactionPage.from(
                historyService.list(userId(accessToken), type, status, from, to, PageRequest.of(page, size)));
    }

    @GetMapping("/{id}")
    public TransactionResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt accessToken) {
        return TransactionPage.toResponse(historyService.get(userId(accessToken), id));
    }

    private static UUID userId(Jwt accessToken) {
        return UUID.fromString(accessToken.getSubject());
    }
}
