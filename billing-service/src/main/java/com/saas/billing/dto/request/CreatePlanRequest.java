package com.saas.billing.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class CreatePlanRequest {

    @NotBlank
    private String name;

    @NotNull
    @jakarta.validation.constraints.Positive
    private BigDecimal price;

    @NotBlank
    @jakarta.validation.constraints.Pattern(regexp = "MONTHLY|YEARLY|WEEKLY|DAILY|MINUTELY")
    private String billingCycle;
}