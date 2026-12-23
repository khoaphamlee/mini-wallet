package com.khoaphamlee.wallet.notification.infra;

import com.khoaphamlee.wallet.payment.application.TopupSucceeded;
import com.khoaphamlee.wallet.transfer.application.TransferSucceeded;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The queue with the events that somebody received money. Spring creates it at the first connection to
 * RabbitMQ. RabbitMQ refuses to change the arguments of a queue that exists, so a change needs a new name.
 */
@Configuration(proxyBeanMethods = false)
public class NotificationQueueConfig {

    public static final String QUEUE = "notification.money-received";

    /** Messages that could not be processed, for a person to look at. */
    public static final String DEAD_LETTER_QUEUE = QUEUE + ".dead";

    @Bean
    Declarables notificationQueues(TopicExchange eventsExchange) {
        Queue queue = QueueBuilder.durable(QUEUE)
                .deadLetterExchange("") // the default exchange: the routing key is the name of the queue
                .deadLetterRoutingKey(DEAD_LETTER_QUEUE)
                .build();
        return new Declarables(
                queue,
                QueueBuilder.durable(DEAD_LETTER_QUEUE).build(),
                BindingBuilder.bind(queue).to(eventsExchange).with(TransferSucceeded.TYPE),
                BindingBuilder.bind(queue).to(eventsExchange).with(TopupSucceeded.TYPE));
    }
}
