package com.saas.subscription.controller;

import com.saas.common.security.AuthUser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.saas.subscription.dto.request.ChangePlanRequest;
import com.saas.subscription.dto.request.CreateSubscriptionRequest;
import com.saas.subscription.dto.response.AccessResponse;
import com.saas.subscription.dto.response.SubscriptionResponse;
import com.saas.subscription.mapper.SubscriptionMapper;
import com.saas.subscription.service.SubscriptionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/subscriptions")
@RequiredArgsConstructor
public class SubscriptionController {

    private final SubscriptionService subscriptionService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public SubscriptionResponse create(@AuthenticationPrincipal AuthUser caller, @Valid @RequestBody CreateSubscriptionRequest request) {
        return SubscriptionMapper.toResponse(
                subscriptionService.create(caller.tenantId(), caller.userId(), request.getPlanId()));
    }

    @GetMapping
    public List<SubscriptionResponse> mine(@AuthenticationPrincipal AuthUser caller) {
        return subscriptionService.getByTenant(caller.tenantId()).stream()
                .map(SubscriptionMapper::toResponse)
                .collect(Collectors.toList());
    }

    @GetMapping("/{id}")
    public SubscriptionResponse get(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id) {
        return SubscriptionMapper.toResponse(subscriptionService.getOwned(id, caller.tenantId()));
    }

    @GetMapping("/{id}/access")
    public AccessResponse access(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id) {
        subscriptionService.getOwned(id, caller.tenantId());
        return subscriptionService.checkAccess(id);
    }

    @PostMapping("/{id}/change-plan")
    @PreAuthorize("hasRole('ADMIN')")
    public SubscriptionResponse changePlan(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id,
                                           @Valid @RequestBody ChangePlanRequest request) {
        subscriptionService.getOwned(id, caller.tenantId());
        return SubscriptionMapper.toResponse(subscriptionService.changePlan(id, request.getNewPlanId()));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('ADMIN')")
    public SubscriptionResponse cancel(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id,
                                       @RequestParam(defaultValue = "false") boolean immediate) {
        subscriptionService.getOwned(id, caller.tenantId());
        return SubscriptionMapper.toResponse(subscriptionService.cancel(id, immediate));
    }

    @PostMapping("/{id}/resume")
    @PreAuthorize("hasRole('ADMIN')")
    public SubscriptionResponse resume(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id) {
        subscriptionService.getOwned(id, caller.tenantId());
        return SubscriptionMapper.toResponse(subscriptionService.resume(id));
    }
}
