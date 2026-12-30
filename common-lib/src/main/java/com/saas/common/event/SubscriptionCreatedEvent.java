package com.saas.common.event;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Published by subscription-service when a subscription is created (PENDING),
 * consumed by billing-service to generate the first invoice.
 */
@Data
@Builder
@lombok.NoArgsConstructor
@lombok.AllArgsConstructor
public class SubscriptionCreatedEvent {

    private UUID subscriptionId;
    private UUID tenantId;
    private UUID userId;
    private UUID planId;
    private BigDecimal amount;
    private String currency;
    private String billingKey; // one per billing attempt
}
