package com.khoaphamlee.wallet.outbox.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.payment.application.PaymentCallback;
import com.khoaphamlee.wallet.payment.application.PaymentCallbackService;
import com.khoaphamlee.wallet.payment.application.TopupResult;
import com.khoaphamlee.wallet.payment.application.TopupService;
import com.khoaphamlee.wallet.payment.application.TopupSucceeded;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transfer.application.TransferCommand;
import com.khoaphamlee.wallet.transfer.application.TransferService;
import com.khoaphamlee.wallet.transfer.application.TransferSucceeded;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import tools.jackson.databind.json.JsonMapper;

/** ADR 0004: an event exists exactly when the money moved. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OutboxServiceTests {

    private static final String PIN = "123456";
    private static final long BALANCE = 1_000_000;
    private static final long AMOUNT = 50_000;

    @MockitoSpyBean
    private OutboxService outboxService;

    @Autowired
    private TransferService transferService;

    @Autowired
    private TopupService topupService;

    @Autowired
    private PaymentCallbackService callbackService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PinService pinService;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        alice = registrationService.register(randomEmail(), randomPhone(), "Alice", "Password1");
        bob = registrationService.register(randomEmail(), randomPhone(), "Bob", "Password1");
        pinService.change(alice.getId(), null, PIN);
        setBalance(alice, BALANCE);
    }

    @Test
    void transferSavesOneEventWithItsDetails() {
        TransactionSummary transaction =
                transferService.transfer(transfer(AMOUNT, "Lunch")).transaction();

        Map<String, Object> event = eventAbout(transaction.id());
        assertThat(event)
                .containsEntry("aggregate_type", "TRANSACTION")
                .containsEntry("event_type", "TransferSucceeded")
                .containsEntry("status", "NEW")
                .containsEntry("attempts", 0)
                .containsEntry("sent_at", null);
        assertThat(jsonMapper.readValue(event.get("payload").toString(), TransferSucceeded.class))
                .isEqualTo(new TransferSucceeded(
                        transaction.id(),
                        transaction.referenceCode(),
                        alice.getId(),
                        bob.getId(),
                        AMOUNT,
                        "Lunch",
                        transaction.createdAt()));
    }

    @Test
    void eventContainsNoSecretsAndNoContactDetails() {
        UUID transactionId =
                transferService.transfer(transfer(AMOUNT, null)).transaction().id();

        assertThat(eventAbout(transactionId).get("payload").toString())
                .doesNotContain(PIN, alice.getEmail(), bob.getEmail(), alice.getPhone(), bob.getPhone())
                .doesNotContainIgnoringCase("pin", "password", "hash");
    }

    @Test
    void repeatedTransferSavesNoSecondEvent() {
        TransferCommand command = transfer(AMOUNT, null);

        UUID first = transferService.transfer(command).transaction().id();
        UUID second = transferService.transfer(command).transaction().id();

        assertThat(second).isEqualTo(first);
        assertThat(eventsAbout(first)).hasSize(1);
    }

    @Test
    void refusedTransferSavesNoEvent() {
        int before = countEvents();

        assertThatThrownBy(() -> transferService.transfer(transfer(BALANCE + 1_000, null)))
                .isInstanceOf(BusinessException.class);

        assertThat(countEvents()).isEqualTo(before);
    }

    /** The other direction: without its event, the transfer must not happen either. */
    @Test
    void moneyDoesNotMoveIfTheEventCannotBeSaved() {
        // The spy itself, without the proxy that asks for a transaction.
        OutboxService spy = AopTestUtils.getUltimateTargetObject(outboxService);
        doThrow(new IllegalStateException("outbox failed")).when(spy).append(any(), any(), any());

        assertThatThrownBy(() -> transferService.transfer(transfer(AMOUNT, null)))
                .hasMessage("outbox failed");

        assertThat(balance(alice)).isEqualTo(BALANCE);
        assertThat(balance(bob)).isZero();
    }

    @Test
    void topupSavesOneEventEvenIfTheCallbackIsRepeated() {
        TopupResult topup = topupService.create(bob.getId(), UUID.randomUUID(), AMOUNT);
        UUID transactionId = topup.transaction().id();
        assertThat(eventsAbout(transactionId)).isEmpty();

        callbackService.handle(callback(topup, PaymentResult.SUCCESS));
        callbackService.handle(callback(topup, PaymentResult.SUCCESS));

        Map<String, Object> event = eventAbout(transactionId);
        assertThat(event).containsEntry("event_type", "TopupSucceeded").containsEntry("status", "NEW");
        TopupSucceeded payload = jsonMapper.readValue(event.get("payload").toString(), TopupSucceeded.class);
        assertThat(payload.transactionId()).isEqualTo(transactionId);
        assertThat(payload.referenceCode()).isEqualTo(topup.transaction().referenceCode());
        assertThat(payload.userId()).isEqualTo(bob.getId());
        assertThat(payload.amount()).isEqualTo(AMOUNT);
        assertThat(payload.occurredAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
    }

    @Test
    void topupThatIsNotCreditedSavesNoEvent() {
        TopupResult failed = topupService.create(bob.getId(), UUID.randomUUID(), AMOUNT);
        TopupResult lockedWallet = topupService.create(bob.getId(), UUID.randomUUID(), AMOUNT);

        callbackService.handle(callback(failed, PaymentResult.FAILED));
        jdbcTemplate.update("UPDATE wallets SET status = 'LOCKED' WHERE user_id = ?", bob.getId());
        callbackService.handle(callback(lockedWallet, PaymentResult.SUCCESS));

        assertThat(eventsAbout(failed.transaction().id())).isEmpty();
        assertThat(eventsAbout(lockedWallet.transaction().id())).isEmpty();
    }

    @Test
    void eventOutsideATransactionIsRefused() {
        assertThatThrownBy(() -> outboxService.append("Test", UUID.randomUUID(), Map.of()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private TransferCommand transfer(long amount, String note) {
        return new TransferCommand(alice.getId(), UUID.randomUUID(), bob.getPhone(), amount, note, PIN);
    }

    private static PaymentCallback callback(TopupResult topup, PaymentResult result) {
        UUID orderId = topup.order().getId();
        return new PaymentCallback(orderId, "MOCK-" + orderId, AMOUNT, result, "{}");
    }

    private Map<String, Object> eventAbout(UUID transactionId) {
        List<Map<String, Object>> events = eventsAbout(transactionId);
        assertThat(events).hasSize(1);
        return events.getFirst();
    }

    private List<Map<String, Object>> eventsAbout(UUID transactionId) {
        return jdbcTemplate.queryForList("SELECT * FROM outbox_events WHERE aggregate_id = ?", transactionId);
    }

    private int countEvents() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM outbox_events", Integer.class);
    }

    private void setBalance(User user, long balance) {
        jdbcTemplate.update("UPDATE wallets SET balance = ? WHERE user_id = ?", balance, user.getId());
    }

    private long balance(User user) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, user.getId());
    }
}
