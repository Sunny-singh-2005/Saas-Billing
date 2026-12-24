package com.saas.billing.config;

import com.saas.common.messaging.Queues;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitMQConfig {
    public static final String EXCHANGE = Queues.EXCHANGE;
    public static final String INVOICE_ROUTING_KEY = "invoice.created";
    public static final String SUBSCRIPTION_QUEUE = "subscription.created.queue";
    public static final String PAID_QUEUE = "billing.payment.succeeded.queue";
    public static final String FAILED_QUEUE = "billing.payment.failed.queue";

    @Bean
    public Declarables subscriptionQueue() {
        return Queues.withDeadLetter(SUBSCRIPTION_QUEUE, "subscription.created");
    }

    @Bean
    public Declarables paidQueue() {
        return Queues.withDeadLetter(PAID_QUEUE, "payment.succeeded");
    }

    @Bean
    public Declarables failedQueue() {
        return Queues.withDeadLetter(FAILED_QUEUE, "payment.failed");
    }

    @Bean
    public MessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter("com.saas.common.event");
    }
}
