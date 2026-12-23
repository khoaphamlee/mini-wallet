package com.khoaphamlee.wallet.notification.infra;

import com.khoaphamlee.wallet.notification.application.NotificationService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives events from RabbitMQ. After an exception the message is tried again a few times and then moved
 * to the dead-letter queue, see {@code spring.rabbitmq.listener} in {@code application.yaml}.
 */
@Component
public class MoneyReceivedListener {

    private final NotificationService notificationService;

    public MoneyReceivedListener(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @RabbitListener(queues = NotificationQueueConfig.QUEUE)
    void onMessage(Message message) {
        notificationService.notifyMoneyReceived(
                UUID.fromString(message.getMessageProperties().getMessageId()),
                message.getMessageProperties().getType(),
                new String(message.getBody(), StandardCharsets.UTF_8));
    }
}
