package com.khoaphamlee.wallet.admin.api;

import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code PATCH /api/v1/admin/wallets/{id}/status}.
 *
 * @param reason saved in the audit log. Control characters are refused, because PostgreSQL cannot store
 *     {@code \0}
 */
public record UpdateWalletStatusRequest(
        @NotNull WalletStatus status,

        @NotBlank @Size(max = 200) @Pattern(regexp = "\\P{Cntrl}*", message = "must not contain control characters")
        String reason) {}
