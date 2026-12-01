package com.khoaphamlee.wallet.payment.api;

import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /api/v1/topups}.
 *
 * @param amount whole dong. {@code Long}, not {@code long}, so a missing amount is a validation error
 *     instead of 0. The range (BR-03) is checked in the service, because it returns 422 and not 400.
 */
public record TopupRequest(@NotNull Long amount) {}
