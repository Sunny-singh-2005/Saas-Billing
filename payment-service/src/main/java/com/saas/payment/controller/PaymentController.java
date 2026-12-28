package com.saas.payment.controller;

import com.saas.common.security.AuthUser;
import com.saas.payment.entity.PaymentTransaction;
import com.saas.payment.service.PaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Read-only: payments are made only in response to invoice events. */
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {
    private final PaymentService paymentService;

    @GetMapping
    public List<PaymentTransaction> myPayments(@AuthenticationPrincipal AuthUser caller) {
        return paymentService.getByTenant(caller.tenantId());
    }

    @GetMapping("/invoice/{invoiceId}")
    public PaymentTransaction byInvoice(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID invoiceId) {
        return paymentService.getByInvoiceId(invoiceId, caller.tenantId());
    }
}
