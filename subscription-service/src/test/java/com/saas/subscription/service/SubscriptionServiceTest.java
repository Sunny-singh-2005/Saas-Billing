package com.saas.subscription.service;

import com.saas.subscription.client.BillingClient;
import com.saas.subscription.entity.Subscription;
import com.saas.subscription.entity.SubscriptionStatus;
import com.saas.subscription.messaging.SubscriptionEventPublisher;
import com.saas.subscription.repository.ProcessedEventRepository;
import com.saas.subscription.repository.SubscriptionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SubscriptionServiceTest {
    private final SubscriptionRepository repository = mock(SubscriptionRepository.class);
    private final ProcessedEventRepository processed = mock(ProcessedEventRepository.class);
    private final SubscriptionEventPublisher publisher = mock(SubscriptionEventPublisher.class);
    private final SubscriptionService service =
            new SubscriptionService(repository, publisher, mock(BillingClient.class), processed);
    private final UUID id = UUID.randomUUID();

    private Subscription stored() {
        Subscription s = Subscription.builder().id(id).tenantId(UUID.randomUUID())
                .status(SubscriptionStatus.ACTIVE).billingCycle("MONTHLY").amount(BigDecimal.TEN)
                .prorationBalance(new BigDecimal("5")).pendingBalanceUsed(new BigDecimal("3")).build();
        when(repository.findById(id)).thenReturn(Optional.of(s));
        when(repository.save(any())).thenReturn(s);
        return s;
    }

    @Test
    void otherTenantsSubscriptionIsNotFound() {
        stored();
        assertThrows(ResponseStatusException.class, () -> service.getOwned(id, UUID.randomUUID()));
    }

    @Test
    void duplicatePaymentEventChangesNothing() {
        Subscription s = stored();
        UUID invoice = UUID.randomUUID();
        when(processed.existsById("paid:" + invoice)).thenReturn(true);
        service.activate(id, invoice);
        assertNull(s.getCurrentPeriodEnd());
        verifyNoInteractions(publisher);
    }

    @Test
    void paymentKeepsProrationAddedAfterInvoicing() {
        Subscription s = stored();
        service.activate(id, UUID.randomUUID());
        assertEquals(new BigDecimal("2"), s.getProrationBalance());
    }
}
