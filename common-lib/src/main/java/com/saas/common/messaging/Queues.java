package com.saas.common.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;

import java.util.ArrayList;
import java.util.List;

public final class Queues {
    public static final String EXCHANGE = "billing.exchange";
    private static final String DEAD = "consumer.dlx";

    private Queues() {
    }

    /** A durable queue bound to the given routing keys, with its own dead-letter queue. */
    public static Declarables withDeadLetter(String name, String... routingKeys) {
        TopicExchange exchange = new TopicExchange(EXCHANGE);
        DirectExchange dlx = new DirectExchange(DEAD);
        Queue queue = QueueBuilder.durable(name)
                .deadLetterExchange(DEAD).deadLetterRoutingKey(name).build();
        Queue dlq = QueueBuilder.durable(name + ".dlq").build();
        List<Declarable> all = new ArrayList<>(List.of(exchange, dlx, queue, dlq));
        Binding dead = BindingBuilder.bind(dlq).to(dlx).with(name);
        all.add(dead);
        for (String key : routingKeys) {
            all.add(BindingBuilder.bind(queue).to(exchange).with(key));
        }
        return new Declarables(all);
    }
}
