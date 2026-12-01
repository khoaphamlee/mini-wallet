package com.khoaphamlee.wallet.wallet.api;

import com.khoaphamlee.wallet.wallet.application.WalletService;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Wallet endpoints for the logged-in user. */
@RestController
@RequestMapping("/api/v1/wallets")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    /** The user id comes only from the verified token, so a user cannot ask for another wallet (NFR-6). */
    @GetMapping("/me")
    public WalletResponse getMyWallet(@AuthenticationPrincipal Jwt accessToken) {
        return WalletResponse.from(walletService.getByUserId(UUID.fromString(accessToken.getSubject())));
    }
}
