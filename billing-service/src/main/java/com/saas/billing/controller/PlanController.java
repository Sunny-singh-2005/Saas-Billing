package com.saas.billing.controller;

import com.saas.billing.dto.request.CreatePlanRequest;
import com.saas.billing.dto.response.PlanResponse;
import com.saas.billing.entity.Plan;
import com.saas.billing.mapper.PlanMapper;
import com.saas.billing.service.PlanService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/plans")
@RequiredArgsConstructor
public class PlanController {

    private final PlanService planService;

    // Plans are the platform's price list, so tenants must not be able to create them.
    @org.springframework.beans.factory.annotation.Value("${platform.admin-key}")
    private String platformKey;

    @PostMapping
    public PlanResponse createPlan(
            @org.springframework.web.bind.annotation.RequestHeader(value = "X-Platform-Key", required = false) String key,
            @Valid @RequestBody CreatePlanRequest request){
        if (platformKey.isBlank() || key == null || !java.security.MessageDigest.isEqual(
                platformKey.getBytes(), key.getBytes())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN);
        }

        Plan plan = planService.createPlan(
                request.getName(),
                request.getPrice(),
                request.getBillingCycle()
        );

        return PlanMapper.toResponse(plan);
    }

    @GetMapping
    public List<PlanResponse> getPlans(){

        return planService.getPlans()
                .stream()
                .map(PlanMapper::toResponse)
                .collect(Collectors.toList());
    }

    @GetMapping("/{id}")
    public PlanResponse getPlan(@PathVariable java.util.UUID id){
        return PlanMapper.toResponse(planService.getPlan(id));
    }
}