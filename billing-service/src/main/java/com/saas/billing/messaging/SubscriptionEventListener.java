package com.saas.billing.messaging;

import com.saas.billing.config.RabbitMQConfig;
import com.saas.billing.service.InvoiceService;
import com.saas.common.event.PaymentFailedEvent;
import com.saas.common.event.PaymentSucceededEvent;
import com.saas.common.event.SubscriptionCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SubscriptionEventListener {
    private final InvoiceService invoiceService;

    @RabbitListener(queues = RabbitMQConfig.SUBSCRIPTION_QUEUE)
    public void onBillingRequested(SubscriptionCreatedEvent event) {
        invoiceService.createFromEvent(event);
    }

    @RabbitListener(queues = RabbitMQConfig.PAID_QUEUE)
    public void onPaid(PaymentSucceededEvent event) {
        invoiceService.markPaid(event.getInvoiceId());
    }

    @RabbitListener(queues = RabbitMQConfig.FAILED_QUEUE)
    public void onFailed(PaymentFailedEvent event) {
        invoiceService.markFailed(event.getInvoiceId());
    }
}
