package com.khoaphamlee.wallet.payment.api;

import com.khoaphamlee.wallet.common.idempotency.IdempotencyKey;
import com.khoaphamlee.wallet.common.idempotency.IdempotencyService;
import com.khoaphamlee.wallet.payment.application.TopupService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Top-up endpoint for the logged-in user. */
@RestController
@RequestMapping("/api/v1/topups")
public class TopupController {

    private final TopupService topupService;
    private final IdempotencyService idempotencyService;

    public TopupController(TopupService topupService, IdempotencyService idempotencyService) {
        this.topupService = topupService;
        this.idempotencyService = idempotencyService;
    }

    /**
     * The header is optional for Spring, so that {@link IdempotencyKey#parse} can return our own error
     * code when it is missing.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TopupResponse create(
            @RequestHeader(name = IdempotencyKey.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody TopupRequest request,
            @AuthenticationPrincipal Jwt accessToken) {
        UUID key = IdempotencyKey.parse(idempotencyKey);
        UUID userId = UUID.fromString(accessToken.getSubject());
        return idempotencyService.execute(
                userId,
                key,
                topupService.requestHash(request.amount()),
                TopupResponse.class,
                () -> TopupResponse.from(topupService.create(userId, key, request.amount())));
    }
}
