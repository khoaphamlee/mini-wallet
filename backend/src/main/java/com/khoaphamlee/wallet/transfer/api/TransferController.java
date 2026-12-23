package com.khoaphamlee.wallet.transfer.api;

import com.khoaphamlee.wallet.common.idempotency.IdempotencyKey;
import com.khoaphamlee.wallet.common.idempotency.IdempotencyService;
import com.khoaphamlee.wallet.common.ratelimit.RateLimit;
import com.khoaphamlee.wallet.common.ratelimit.RateLimited;
import com.khoaphamlee.wallet.transfer.application.TransferCommand;
import com.khoaphamlee.wallet.transfer.application.TransferService;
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

/** Transfers from the logged-in user's wallet. The sender always comes from the token. */
@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {

    private final TransferService transferService;
    private final IdempotencyService idempotencyService;

    public TransferController(TransferService transferService, IdempotencyService idempotencyService) {
        this.transferService = transferService;
        this.idempotencyService = idempotencyService;
    }

    /**
     * The header is optional for Spring, so that {@link IdempotencyKey#parse} can return our own error
     * code when it is missing.
     */
    @PostMapping
    @RateLimited(RateLimit.TRANSFER)
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse create(
            @RequestHeader(name = IdempotencyKey.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody TransferRequest request,
            @AuthenticationPrincipal Jwt accessToken) {
        TransferCommand command = new TransferCommand(
                UUID.fromString(accessToken.getSubject()),
                IdempotencyKey.parse(idempotencyKey),
                request.toPhone(),
                request.amount(),
                request.note(),
                request.pin());
        return idempotencyService.execute(
                command.senderId(),
                command.idempotencyKey(),
                transferService.requestHash(command),
                TransactionResponse.class,
                () -> TransactionResponse.from(transferService.transfer(command)));
    }
}
