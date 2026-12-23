package com.khoaphamlee.wallet.admin.api;

import com.khoaphamlee.wallet.admin.application.AdminWalletService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin only: {@code SecurityConfig} requires the role {@code ADMIN} for everything below {@code /admin}. */
@RestController
@RequestMapping("/api/v1/admin/wallets")
public class AdminWalletController {

    private final AdminWalletService adminWalletService;

    public AdminWalletController(AdminWalletService adminWalletService) {
        this.adminWalletService = adminWalletService;
    }

    @GetMapping("/{id}")
    public AdminWalletResponse get(@PathVariable UUID id) {
        return AdminWalletResponse.from(adminWalletService.get(id));
    }

    @PatchMapping("/{id}/status")
    public AdminWalletResponse changeStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateWalletStatusRequest request,
            @AuthenticationPrincipal Jwt accessToken) {
        return AdminWalletResponse.from(adminWalletService.changeStatus(
                UUID.fromString(accessToken.getSubject()),
                id,
                request.status(),
                request.reason().strip()));
    }
}
