package com.saas.subscription.config;

import com.saas.common.messaging.Queues;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitMQConfig {

    public static final String EXCHANGE = "billing.exchange";

    // Published by this service
    public static final String SUBSCRIPTION_CREATED_ROUTING_KEY = "subscription.created";
    public static final String SUBSCRIPTION_ACTIVATED_ROUTING_KEY = "subscription.activated";
    public static final String SUBSCRIPTION_CANCELLED_ROUTING_KEY = "subscription.cancelled";

    // Consumed by this service (payment outcomes from payment-service)
    public static final String PAYMENT_SUCCEEDED_QUEUE = "payment.succeeded.queue";
    public static final String PAYMENT_SUCCEEDED_ROUTING_KEY = "payment.succeeded";

    public static final String PAYMENT_FAILED_QUEUE = "payment.failed.queue";
    public static final String PAYMENT_FAILED_ROUTING_KEY = "payment.failed";

    @Bean
    public Declarables paymentSucceededQueue() {
        return Queues.withDeadLetter(PAYMENT_SUCCEEDED_QUEUE, PAYMENT_SUCCEEDED_ROUTING_KEY);
    }

    @Bean
    public Declarables paymentFailedQueue() {
        return Queues.withDeadLetter(PAYMENT_FAILED_QUEUE, PAYMENT_FAILED_ROUTING_KEY);
    }

    // Nothing consumes these yet, but they must be routable or the outbox would stall.
    @Bean
    public Declarables lifecycleQueue() {
        return Queues.withDeadLetter("subscription.lifecycle.queue",
                SUBSCRIPTION_ACTIVATED_ROUTING_KEY, SUBSCRIPTION_CANCELLED_ROUTING_KEY);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter("com.saas.common.event");
    }
}
