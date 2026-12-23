package com.khoaphamlee.wallet.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.auth.application.UserSummary;
import com.khoaphamlee.wallet.payment.application.TopupSucceeded;
import com.khoaphamlee.wallet.transfer.application.TransferSucceeded;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MoneyReceivedEmailsTests {

    private static final UserSummary AN =
            new UserSummary(UUID.randomUUID(), "an@example.com", "+84900000001", "Nguyễn Văn An");
    private static final UserSummary BINH =
            new UserSummary(UUID.randomUUID(), "binh@example.com", "+84900000002", "Trần Thị Bình");

    /** 18:05 UTC is already the next day in Vietnam. */
    private static final Instant TIME = Instant.parse("2026-12-22T18:05:00Z");

    @Test
    void transferEmailShowsTheMaskedSenderAndTheNote() {
        Email email = MoneyReceivedEmails.forTransfer(transfer(1_250_000, "Tiền ăn trưa"), BINH, AN);

        assertThat(email.to()).isEqualTo("binh@example.com");
        assertThat(email.subject()).isEqualTo("Bạn vừa nhận được 1.250.000 ₫");
        assertThat(email.text()).isEqualTo("""
                Xin chào Trần Thị Bình,

                Ví của bạn vừa nhận được 1.250.000 ₫.

                Người gửi: Nguyễn V*** An
                Lời nhắn: Tiền ăn trưa
                Thời gian: 01:05 23/12/2026
                Mã giao dịch: FT123

                Đây là email tự động, vui lòng không trả lời.
                """);
    }

    /** A note is free text, so a percent sign must not be read as a format. */
    @Test
    void transferEmailWithoutANoteLeavesTheLineOut() {
        assertThat(MoneyReceivedEmails.forTransfer(transfer(1_000, null), BINH, AN)
                        .text())
                .contains("Người gửi: Nguyễn V*** An\nThời gian: ");
        assertThat(MoneyReceivedEmails.forTransfer(transfer(1_000, "giảm 50% %s"), BINH, AN)
                        .text())
                .contains("Lời nhắn: giảm 50% %s\n");
    }

    @Test
    void senderContactDetailsAreNotShown() {
        assertThat(MoneyReceivedEmails.forTransfer(transfer(1_000, null), BINH, AN)
                        .text())
                .doesNotContain("Văn", AN.email(), AN.phone());
    }

    @Test
    void topupEmailShowsAmountTimeAndReference() {
        Email email =
                MoneyReceivedEmails.forTopup(new TopupSucceeded(UUID.randomUUID(), "TU456", AN.id(), 50_000, TIME), AN);

        assertThat(email.to()).isEqualTo("an@example.com");
        assertThat(email.subject()).isEqualTo("Nạp tiền thành công: 50.000 ₫");
        assertThat(email.text())
                .contains("Xin chào Nguyễn Văn An,", "Bạn đã nạp 50.000 ₫", "01:05 23/12/2026", "Mã giao dịch: TU456");
    }

    @Test
    void addressIsNotPrinted() {
        assertThat(new Email("an@example.com", "Hi", "Text").toString()).doesNotContain("an@example.com");
    }

    private static TransferSucceeded transfer(long amount, String note) {
        return new TransferSucceeded(UUID.randomUUID(), "FT123", AN.id(), BINH.id(), amount, note, TIME);
    }
}
