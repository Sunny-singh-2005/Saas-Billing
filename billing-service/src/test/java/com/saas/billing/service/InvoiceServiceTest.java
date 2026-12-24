package com.saas.billing.service;

import com.saas.billing.messaging.InvoiceEventPublisher;
import com.saas.billing.repository.InvoiceRepository;
import com.saas.common.event.SubscriptionCreatedEvent;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class InvoiceServiceTest {
    private final InvoiceRepository repository = mock(InvoiceRepository.class);
    private final InvoiceEventPublisher publisher = mock(InvoiceEventPublisher.class);
    private final InvoiceService service = new InvoiceService(repository, publisher);

    @Test
    void redeliveredEventCreatesNoSecondInvoice() {
        when(repository.existsByBillingKey("k1")).thenReturn(true);
        service.createFromEvent(SubscriptionCreatedEvent.builder().billingKey("k1").build());
        verify(repository, never()).save(any());
        verifyNoInteractions(publisher);
    }
}
