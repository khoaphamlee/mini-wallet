package com.khoaphamlee.wallet.notification.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.khoaphamlee.wallet.RabbitMqConfiguration;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.notification.infra.NotificationQueueConfig;
import com.khoaphamlee.wallet.outbox.application.OutboxRelay;
import com.khoaphamlee.wallet.payment.application.PaymentCallback;
import com.khoaphamlee.wallet.payment.application.PaymentCallbackService;
import com.khoaphamlee.wallet.payment.application.TopupResult;
import com.khoaphamlee.wallet.payment.application.TopupService;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transfer.application.TransferCommand;
import com.khoaphamlee.wallet.transfer.application.TransferService;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.stubbing.Stubber;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/** F9 from the transfer to the mailbox, with a real RabbitMQ and Mailpit as the mail server. */
@SpringBootTest(
        properties = {
            "spring.rabbitmq.listener.simple.auto-startup=true",
            "spring.rabbitmq.listener.simple.retry.initial-interval=50ms",
            "spring.rabbitmq.listener.simple.retry.multiplier=1"
        })
@Import({TestcontainersConfiguration.class, RabbitMqConfiguration.class, NotificationTests.MailpitConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class NotificationTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String PIN = "123456";
    private static final long AMOUNT = 50_000;

    @TestConfiguration(proxyBeanMethods = false)
    static class MailpitConfiguration {

        @Bean
        GenericContainer<?> mailpitContainer() {
            return new GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.35")).withExposedPorts(1025, 8025);
        }

        @Bean
        DynamicPropertyRegistrar mailProperties(GenericContainer<?> mailpitContainer) {
            return registry -> {
                registry.add("spring.mail.host", mailpitContainer::getHost);
                registry.add("spring.mail.port", () -> mailpitContainer.getMappedPort(1025));
            };
        }
    }

    @MockitoSpyBean
    private MailSender mailSender;

    @Autowired
    private OutboxRelay relay;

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
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GenericContainer<?> mailpitContainer;

    @Autowired
    private MeterRegistry meterRegistry;

    private RestClient mailpit;
    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        mailpit = RestClient.create(
                "http://" + mailpitContainer.getHost() + ":" + mailpitContainer.getMappedPort(8025) + "/api/v1");
        alice = registrationService.register(randomEmail(), randomPhone(), "Nguyen Van Alice", "Password1");
        bob = registrationService.register(randomEmail(), randomPhone(), "Bob", "Password1");
        pinService.change(alice.getId(), null, PIN);
        jdbcTemplate.update("UPDATE wallets SET balance = 1000000 WHERE user_id = ?", alice.getId());
    }

    @Test
    void recipientOfATransferGetsAnEmail(CapturedOutput output) {
        TransactionSummary transaction = transfer("Ăn trưa");

        relay.publishNewEvents();

        JsonNode email = awaitEmail(bob);
        assertThat(email.get("Subject").asString()).isEqualTo("Bạn vừa nhận được 50.000 ₫");
        assertThat(email.get("From").get("Address").asString()).isEqualTo("no-reply@mini-wallet.local");
        assertThat(email.get("Text").asString())
                .contains("Xin chào Bob", "Nguyen V*** Alice", "Ăn trưa", transaction.referenceCode());
        assertThat(countEmails(alice)).isZero();
        assertThat(output.getAll()).doesNotContain(alice.getEmail(), bob.getEmail());
    }

    @Test
    void ownerOfAToppedUpWalletGetsAnEmail() {
        TopupResult topup = topupService.create(bob.getId(), UUID.randomUUID(), AMOUNT);
        UUID orderId = topup.order().getId();
        callbackService.handle(new PaymentCallback(orderId, "MOCK-" + orderId, AMOUNT, PaymentResult.SUCCESS, "{}"));

        relay.publishNewEvents();

        assertThat(awaitEmail(bob).get("Subject").asString()).isEqualTo("Nạp tiền thành công: 50.000 ₫");
    }

    /** RabbitMQ and the relay both promise "at least once". */
    @Test
    void eventDeliveredTwiceSendsOneEmail(CapturedOutput output) {
        UUID eventId = eventAbout(transfer(null));
        relay.publishNewEvents();
        awaitEmail(bob);

        jdbcTemplate.update("UPDATE outbox_events SET status = 'NEW' WHERE id = ?", eventId);
        relay.publishNewEvents();

        await().atMost(TIMEOUT).until(() -> output.getAll().contains("Ignored TransferSucceeded event " + eventId));
        assertThat(countEmails(bob)).isEqualTo(1);
    }

    @Test
    void failedDeliveryIsTriedAgain() {
        failToSend().doCallRealMethod().when(mailSender).send(any(SimpleMailMessage.class));
        double sent = emails("SENT");
        double failed = emails("FAILED");
        UUID eventId = eventAbout(transfer(null));

        relay.publishNewEvents();

        awaitEmail(bob);
        assertThat(countEmails(bob)).isEqualTo(1);
        verify(mailSender, times(2)).send(any(SimpleMailMessage.class));
        await().atMost(TIMEOUT).until(() -> isProcessed(eventId));
        assertThat(emails("FAILED") - failed).isEqualTo(1);
        assertThat(emails("SENT") - sent).isEqualTo(1);
    }

    /** The first try and three more. The event is not saved as processed, so it can be sent again by hand. */
    @Test
    void messageGoesToTheDeadLetterQueueIfTheMailServerStaysDown(CapturedOutput output) {
        failToSend().when(mailSender).send(any(SimpleMailMessage.class));
        UUID eventId = eventAbout(transfer(null));

        relay.publishNewEvents();

        Message dead = rabbitTemplate.receive(NotificationQueueConfig.DEAD_LETTER_QUEUE, TIMEOUT.toMillis());
        assertThat(dead).isNotNull();
        assertThat(dead.getMessageProperties().getMessageId()).isEqualTo(eventId.toString());
        verify(mailSender, times(4)).send(any(SimpleMailMessage.class));
        assertThat(isProcessed(eventId)).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT balance FROM wallets WHERE user_id = ?", Long.class, bob.getId()))
                .isEqualTo(AMOUNT);
        assertThat(output.getAll())
                .contains("Could not send the email for event " + eventId)
                .doesNotContain(bob.getEmail());
    }

    @Test
    void unknownMessageGoesToTheDeadLetterQueueAndTheNextOneIsHandled() {
        UUID unknown = UUID.randomUUID();
        rabbitTemplate.send(
                NotificationQueueConfig.QUEUE,
                MessageBuilder.withBody("{}".getBytes(StandardCharsets.UTF_8))
                        .setMessageId(unknown.toString())
                        .setType("SomethingElse")
                        .build());
        transfer(null);

        relay.publishNewEvents();

        awaitEmail(bob);
        Message dead = rabbitTemplate.receive(NotificationQueueConfig.DEAD_LETTER_QUEUE, TIMEOUT.toMillis());
        assertThat(dead).isNotNull();
        assertThat(dead.getMessageProperties().getMessageId()).isEqualTo(unknown.toString());
    }

    /** Real mail servers repeat the address in the error. */
    private Stubber failToSend() {
        return doThrow(new MailSendException("550 <" + bob.getEmail() + "> mailbox unavailable"));
    }

    private TransactionSummary transfer(String note) {
        return transferService
                .transfer(new TransferCommand(alice.getId(), UUID.randomUUID(), bob.getPhone(), AMOUNT, note, PIN))
                .transaction();
    }

    private UUID eventAbout(TransactionSummary transaction) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM outbox_events WHERE aggregate_id = ?", UUID.class, transaction.id());
    }

    private boolean isProcessed(UUID eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) = 1 FROM processed_events WHERE event_id = ?", Boolean.class, eventId);
    }

    private JsonNode awaitEmail(User user) {
        await().atMost(TIMEOUT).until(() -> countEmails(user) > 0);
        String id = search(user).get("messages").get(0).get("ID").asString();
        return mailpit.get().uri("/message/{id}", id).retrieve().body(JsonNode.class);
    }

    private int countEmails(User user) {
        return search(user).get("messages").size();
    }

    private JsonNode search(User user) {
        return mailpit.get()
                .uri("/search?query={query}", "to:" + user.getEmail())
                .retrieve()
                .body(JsonNode.class);
    }

    private double emails(String result) {
        return meterRegistry
                .get("wallet.emails")
                .tag("result", result)
                .counter()
                .count();
    }
}
