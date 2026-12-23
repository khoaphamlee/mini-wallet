package com.khoaphamlee.wallet.notification.application;

import com.khoaphamlee.wallet.auth.application.UserService;
import com.khoaphamlee.wallet.notification.infra.ProcessedEventRepository;
import com.khoaphamlee.wallet.payment.application.TopupSucceeded;
import com.khoaphamlee.wallet.transfer.application.TransferSucceeded;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Tells customers by email that they received money (F9). */
@Service
public class NotificationService {

    private static final String CONSUMER = "money-received-email";

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final ProcessedEventRepository processedEvents;
    private final UserService userService;
    private final MailSender mailSender;
    private final NotificationProperties properties;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    private final Counter sentEmails;
    private final Counter failedEmails;

    public NotificationService(
            ProcessedEventRepository processedEvents,
            UserService userService,
            MailSender mailSender,
            NotificationProperties properties,
            JsonMapper jsonMapper,
            Clock clock,
            MeterRegistry meterRegistry) {
        this.processedEvents = processedEvents;
        this.userService = userService;
        this.mailSender = mailSender;
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
        this.sentEmails = counter(meterRegistry, "SENT");
        this.failedEmails = counter(meterRegistry, "FAILED");
    }

    /**
     * Sends the email for this event, unless it was already sent.
     *
     * <p>The event is saved first and the email is sent before the commit. If sending fails, the event is
     * rolled back too and can be tried again. Only if the application stops between the email and the commit
     * is the email sent twice. The other order could lose it, which is worse.
     *
     * @throws IllegalArgumentException if the event type is not known
     * @throws IllegalStateException if the email could not be sent
     */
    @Transactional
    public void notifyMoneyReceived(UUID eventId, String eventType, String payload) {
        if (!processedEvents.add(CONSUMER, eventId, clock.instant())) {
            log.info("Ignored {} event {}, its email was already sent", eventType, eventId);
            return;
        }
        send(eventId, createEmail(eventType, payload));
        log.info("Sent email for {} event {}", eventType, eventId);
    }

    private Email createEmail(String eventType, String payload) {
        return switch (eventType) {
            case TransferSucceeded.TYPE -> {
                TransferSucceeded event = jsonMapper.readValue(payload, TransferSucceeded.class);
                yield MoneyReceivedEmails.forTransfer(
                        event, userService.getSummary(event.toUserId()), userService.getSummary(event.fromUserId()));
            }
            case TopupSucceeded.TYPE -> {
                TopupSucceeded event = jsonMapper.readValue(payload, TopupSucceeded.class);
                yield MoneyReceivedEmails.forTopup(event, userService.getSummary(event.userId()));
            }
            default -> throw new IllegalArgumentException("No email for event type " + eventType);
        };
    }

    private void send(UUID eventId, Email email) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(email.to());
        message.setSubject(email.subject());
        message.setText(email.text());
        try {
            mailSender.send(message);
            sentEmails.increment();
        } catch (MailException ex) {
            failedEmails.increment();
            // Without the cause: mail servers repeat the address in their error, and this is logged.
            throw new IllegalStateException("Could not send the email for event " + eventId + ": "
                    + ex.getClass().getSimpleName());
        }
    }

    /** Counts attempts: an email that only arrives after two errors is FAILED twice and SENT once. */
    private static Counter counter(MeterRegistry registry, String result) {
        return Counter.builder("wallet.emails")
                .description("Attempts to send an email by result")
                .tag("result", result)
                .register(registry);
    }
}
