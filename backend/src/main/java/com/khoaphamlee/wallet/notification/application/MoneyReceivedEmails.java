package com.khoaphamlee.wallet.notification.application;

import com.khoaphamlee.wallet.auth.application.UserSummary;
import com.khoaphamlee.wallet.common.time.VietnamTime;
import com.khoaphamlee.wallet.payment.application.TopupSucceeded;
import com.khoaphamlee.wallet.transfer.application.Recipient;
import com.khoaphamlee.wallet.transfer.application.TransferSucceeded;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Writes the emails in Vietnamese, with amounts and times as in the frontend. */
final class MoneyReceivedEmails {

    private static final Locale VIETNAMESE = Locale.forLanguageTag("vi-VN");

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(VietnamTime.ZONE);

    private MoneyReceivedEmails() {}

    /** The sender's name is masked, as everywhere else that another user sees it. */
    static Email forTransfer(TransferSucceeded event, UserSummary recipient, UserSummary sender) {
        String amount = formatVnd(event.amount());
        String note = event.note() == null ? "" : "Lời nhắn: " + event.note() + "\n";
        return new Email(recipient.email(), "Bạn vừa nhận được " + amount, """
                Xin chào %s,

                Ví của bạn vừa nhận được %s.

                Người gửi: %s
                %sThời gian: %s
                Mã giao dịch: %s

                Đây là email tự động, vui lòng không trả lời.
                """.formatted(
                        recipient.fullName(),
                        amount,
                        Recipient.from(sender).maskedName(),
                        note,
                        formatTime(event.occurredAt()),
                        event.referenceCode()));
    }

    static Email forTopup(TopupSucceeded event, UserSummary owner) {
        String amount = formatVnd(event.amount());
        return new Email(owner.email(), "Nạp tiền thành công: " + amount, """
                Xin chào %s,

                Bạn đã nạp %s vào ví thành công.

                Thời gian: %s
                Mã giao dịch: %s

                Đây là email tự động, vui lòng không trả lời.
                """.formatted(
                        owner.fullName(), amount, formatTime(event.occurredAt()), event.referenceCode()));
    }

    private static String formatVnd(long amount) {
        return String.format(VIETNAMESE, "%,d ₫", amount);
    }

    private static String formatTime(Instant time) {
        return DATE_TIME.format(time);
    }
}
