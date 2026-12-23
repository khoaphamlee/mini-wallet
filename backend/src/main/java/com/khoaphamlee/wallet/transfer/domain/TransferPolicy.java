package com.khoaphamlee.wallet.transfer.domain;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;

/** How much one customer may send, in whole dong. */
public final class TransferPolicy {

    /** BR-04. */
    public static final long MIN_AMOUNT = 1_000;

    public static final long MAX_AMOUNT = 20_000_000;

    /** BR-05: the total one wallet may send in one Vietnam calendar day. */
    public static final long DAILY_LIMIT = 50_000_000;

    private TransferPolicy() {}

    /** @throws BusinessException {@code AMOUNT_OUT_OF_RANGE} */
    public static void requireAmountInRange(long amount) {
        if (amount < MIN_AMOUNT || amount > MAX_AMOUNT) {
            throw new BusinessException(
                    ErrorCode.AMOUNT_OUT_OF_RANGE,
                    "Transfer amount must be between " + MIN_AMOUNT + " and " + MAX_AMOUNT + " VND");
        }
    }

    /**
     * @param sentToday everything sent today, including this transfer
     * @param amount this transfer, to tell the sender how much is still allowed
     * @throws BusinessException {@code DAILY_LIMIT_EXCEEDED}
     */
    public static void requireWithinDailyLimit(long sentToday, long amount) {
        if (sentToday > DAILY_LIMIT) {
            long remaining = DAILY_LIMIT - (sentToday - amount);
            throw new BusinessException(
                    ErrorCode.DAILY_LIMIT_EXCEEDED,
                    "The daily limit is " + DAILY_LIMIT + " VND; you can still send " + remaining + " VND today");
        }
    }
}
