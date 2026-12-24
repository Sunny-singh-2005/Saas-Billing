package com.saas.billing.service;

import com.saas.billing.entity.Invoice;
import com.saas.billing.messaging.InvoiceEventPublisher;
import com.saas.billing.repository.InvoiceRepository;
import com.saas.common.event.SubscriptionCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InvoiceService {
    private final InvoiceRepository invoiceRepository;
    private final InvoiceEventPublisher publisher;

    /**
     * Idempotent: one invoice per billing key. The unique constraint on the column
     * covers two deliveries racing each other (the loser rolls back and is redelivered).
     */
    @Transactional
    public void createFromEvent(SubscriptionCreatedEvent event) {
        if (event.getBillingKey() == null) {
            throw new IllegalArgumentException("billingKey is required");
        }
        if (invoiceRepository.existsByBillingKey(event.getBillingKey())) {
            return;
        }
        Invoice invoice = invoiceRepository.save(Invoice.builder()
                .tenantId(event.getTenantId())
                .userId(event.getUserId())
                .subscriptionId(event.getSubscriptionId())
                .billingKey(event.getBillingKey())
                .amount(event.getAmount())
                .currency(event.getCurrency())
                .status("PENDING")
                .dueDate(LocalDateTime.now().plusDays(7))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        publisher.publishInvoiceCreated(invoice);
    }

    @Transactional
    public void markPaid(UUID invoiceId) {
        invoiceRepository.findById(invoiceId).ifPresent(i -> update(i, "PAID"));
    }

    @Transactional
    public void markFailed(UUID invoiceId) {
        invoiceRepository.findById(invoiceId)
                .filter(i -> !"PAID".equals(i.getStatus()))
                .ifPresent(i -> update(i, "FAILED"));
    }

    public List<Invoice> getInvoices(UUID tenantId) {
        return invoiceRepository.findByTenantId(tenantId);
    }

    private void update(Invoice invoice, String status) {
        invoice.setStatus(status);
        invoice.setUpdatedAt(LocalDateTime.now());
    }
}
