package com.saas.payment.service;

import com.saas.common.event.InvoiceCreatedEvent;
import com.saas.payment.entity.PaymentStatus;
import com.saas.payment.entity.PaymentTransaction;
import com.saas.payment.gateway.PaymentGateway;
import com.saas.payment.gateway.PaymentInitiationResult;
import com.saas.payment.messaging.PaymentEventPublisher;
import com.saas.payment.repository.PaymentRepository;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PaymentServiceTest {
    private final PaymentRepository repository = mock(PaymentRepository.class);
    private final PaymentEventPublisher publisher = mock(PaymentEventPublisher.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final PaymentService service = new PaymentService(repository, publisher, gateway);
    private final InvoiceCreatedEvent event =
            InvoiceCreatedEvent.builder().invoiceId(UUID.randomUUID()).build();

    @Test
    void finishedPaymentIsNeverChargedAgain() {
        for (PaymentStatus status : new PaymentStatus[]{PaymentStatus.SUCCESS, PaymentStatus.FAILED}) {
            when(repository.findByInvoiceId(event.getInvoiceId()))
                    .thenReturn(PaymentTransaction.builder().status(status).build());
            service.processInvoice(event);
        }
        verifyNoInteractions(gateway, publisher);
    }

    @Test
    void declinePublishesFailure() {
        when(gateway.initiate(any())).thenReturn(PaymentInitiationResult.declined("no funds"));
        service.processInvoice(event);
        verify(publisher).publishPaymentFailed(any(), eq("no funds"));
    }
}
