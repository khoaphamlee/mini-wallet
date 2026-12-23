package com.khoaphamlee.wallet.outbox.infra;

import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Where all events are published. The routing key is the event type, so a consumer binds its own queue
 * to the types it needs, and the publisher does not know its consumers.
 */
@Configuration(proxyBeanMethods = false)
public class EventsExchangeConfig {

    @Bean
    TopicExchange eventsExchange() {
        return ExchangeBuilder.topicExchange("wallet.events").durable(true).build();
    }
}
