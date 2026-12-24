package com.saas.billing.controller;

import com.saas.billing.dto.response.InvoiceResponse;
import com.saas.billing.mapper.InvoiceMapper;
import com.saas.billing.service.InvoiceService;
import com.saas.common.security.AuthUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read-only: invoices are created only by billing events. */
@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
public class InvoiceController {
    private final InvoiceService invoiceService;

    @GetMapping
    public List<InvoiceResponse> myInvoices(@AuthenticationPrincipal AuthUser caller) {
        return invoiceService.getInvoices(caller.tenantId()).stream().map(InvoiceMapper::toResponse).toList();
    }
}
