package com.khoaphamlee.wallet.common.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** Times are stored in UTC, but business days follow the calendar in Vietnam (BR-05). */
public final class VietnamTime {

    /** The same zone as text, for annotations. */
    public static final String ZONE_ID = "Asia/Ho_Chi_Minh";

    public static final ZoneId ZONE = ZoneId.of(ZONE_ID);

    private VietnamTime() {}

    /** Midnight in Vietnam at the start of this day. */
    public static Instant startOfDay(LocalDate day) {
        return day.atStartOfDay(ZONE).toInstant();
    }

    /** Midnight in Vietnam at the start of the day that contains this moment. */
    public static Instant startOfDay(Instant moment) {
        return moment.atZone(ZONE).toLocalDate().atStartOfDay(ZONE).toInstant();
    }

    /** Midnight in Vietnam at the end of that day, which already belongs to the next day. */
    public static Instant startOfNextDay(Instant moment) {
        return moment.atZone(ZONE).toLocalDate().plusDays(1).atStartOfDay(ZONE).toInstant();
    }
}
