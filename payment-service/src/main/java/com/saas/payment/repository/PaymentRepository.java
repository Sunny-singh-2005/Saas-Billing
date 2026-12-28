package com.saas.payment.repository;

import com.saas.payment.entity.PaymentTransaction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<PaymentTransaction, Long> {
    PaymentTransaction findByInvoiceId(UUID invoiceId);

    Optional<PaymentTransaction> findByInvoiceIdAndTenantId(UUID invoiceId, UUID tenantId);

    List<PaymentTransaction> findByTenantId(UUID tenantId);
}
