package com.saas.subscription.service;

import com.saas.subscription.entity.ProcessedEvent;
import com.saas.subscription.repository.ProcessedEventRepository;
import com.saas.subscription.client.BillingClient;
import com.saas.subscription.client.PlanDto;
import com.saas.subscription.dto.response.AccessResponse;
import com.saas.subscription.entity.Subscription;
import com.saas.subscription.entity.SubscriptionStatus;
import com.saas.subscription.messaging.SubscriptionEventPublisher;
import com.saas.subscription.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionService {

    // Grace window during which a PAST_DUE subscription still has access.
    private static final long GRACE_DAYS = 3;

    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionEventPublisher publisher;
    private final BillingClient billingClient;
    private final ProcessedEventRepository processedEvents;

    // Renew this many seconds BEFORE the period actually ends, so the new period is
    // open before the old one lapses → a healthy subscription never loses access.
    @Value("${billing.renewal.lead-time-seconds:15}")
    private long leadTimeSeconds;

    // Spacing between dunning retries after a failed renewal — also serves as the
    // in-flight guard that stops the sweep re-selecting a subscription mid-payment.
    @Value("${billing.dunning.retry-interval-seconds:86400}")
    private long retryIntervalSeconds;

    // After this many failed attempts on one unpaid renewal, give up → CANCELLED.
    @Value("${billing.dunning.max-attempts:4}")
    private int maxDunningAttempts;

    /**
     * Create a PENDING subscription and kick off billing by publishing
     * SubscriptionCreatedEvent. Price/cycle are snapshotted from the plan.
     */
    @Transactional
    public Subscription create(UUID tenantId, UUID userId, UUID planId) {
        if (subscriptionRepository.existsByTenantIdAndStatusIn(tenantId, List.of(
                SubscriptionStatus.PENDING, SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE))) {
            throw conflict("This tenant already has a live subscription");
        }

        PlanDto plan = activePlan(planId);

        Subscription subscription = Subscription.builder()
                .tenantId(tenantId)
                .userId(userId)
                .planId(planId)
                .status(SubscriptionStatus.PENDING)
                .billingCycle(plan.getBillingCycle())
                .amount(plan.getPrice())
                .currency("USD")
                .cancelAtPeriodEnd(false)
                .build();

        Subscription saved = subscriptionRepository.save(subscription);

        requestPayment(saved);

        return saved;
    }

    /**
     * Open a billing period on payment success — the single entry point for BOTH
     * first activation (PENDING → ACTIVE) and a renewal of an already-ACTIVE
     * subscription. The two are told apart by whether a period already exists.
     *
     * Idempotent, keyed on the paying invoice: a re-delivered payment event carries
     * an invoiceId we've already applied and is a no-op; a renewal carries a new
     * invoiceId and advances the period. (Keying on status instead would either skip
     * real renewals or double-advance on re-delivery.)
     */
    @Transactional
    public Subscription activate(UUID subscriptionId, UUID invoiceId) {

        Subscription subscription = getById(subscriptionId);

        // A payment that lands AFTER the subscription was cancelled must not
        // resurrect it — the money was taken for a period we won't grant.
        // Handling that is refund territory (out of scope); we just refuse to
        // reopen and make the situation loud in the logs.
        if (subscription.getStatus() == SubscriptionStatus.CANCELLED
                || subscription.getStatus() == SubscriptionStatus.EXPIRED) {
            log.warn("Payment for invoice {} arrived on {} subscription {} — ignoring "
                            + "(candidate for refund)",
                    invoiceId, subscription.getStatus(), subscriptionId);
            return subscription;
        }

        if (processedEvents.existsById("paid:" + invoiceId)) {
            log.info("Subscription {} already applied invoice {} (idempotent skip)",
                    subscriptionId, invoiceId);
            return subscription;
        }

        processedEvents.save(new ProcessedEvent("paid:" + invoiceId));
        LocalDateTime now = LocalDateTime.now();
        boolean firstActivation = subscription.getCurrentPeriodEnd() == null;

        // Anti-drift: a renewal's new period begins exactly when the old one ended,
        // NOT at wall-clock `now` (which lags the scheduler tick) — otherwise the
        // billing anniversary creeps later every cycle. First activation starts now.
        LocalDateTime periodStart = firstActivation ? now : subscription.getCurrentPeriodEnd();
        LocalDateTime periodEnd = computePeriodEnd(periodStart, subscription.getBillingCycle());

        subscription.setStatus(SubscriptionStatus.ACTIVE);
        if (subscription.getStartDate() == null) {
            subscription.setStartDate(now);
        }
        subscription.setCurrentPeriodStart(periodStart);
        subscription.setCurrentPeriodEnd(periodEnd);
        subscription.setNextBillingDate(periodEnd);
        subscription.setLastPaidInvoiceId(invoiceId);
        subscription.setPaymentAttempts(0);   // clean slate — this period is paid

        // Remove only what the paid invoice actually used; anything added since stays.
        subscription.setProrationBalance(balanceOf(subscription).subtract(usedBalance(subscription)));
        clearPendingBilling(subscription);
        Subscription saved = subscriptionRepository.save(subscription);

        publisher.publishSubscriptionActivated(saved);

        log.info("Subscription {} {} — period {} → {}", subscriptionId,
                firstActivation ? "ACTIVATED" : "RENEWED", periodStart, periodEnd);
        return saved;
    }

    /**
     * A renewal payment failed. Move the subscription into PAST_DUE (access
     * continues through the grace window) and schedule a dunning retry — the sweep
     * will pick PAST_DUE subs up again. After {@code maxDunningAttempts} the
     * subscription is given up on and CANCELLED.
     *
     * Idempotent, keyed on the failing invoice, so a re-delivered failure event
     * doesn't inflate the attempt count.
     */
    @Transactional
    public Subscription handlePaymentFailure(UUID subscriptionId, UUID invoiceId, String reason) {

        Subscription subscription = getById(subscriptionId);

        // Already terminal — a straggling failure event changes nothing.
        if (subscription.getStatus() == SubscriptionStatus.CANCELLED
                || subscription.getStatus() == SubscriptionStatus.EXPIRED) {
            log.info("Ignoring payment failure for {} subscription {}",
                    subscription.getStatus(), subscriptionId);
            return subscription;
        }

        if (processedEvents.existsById("failed:" + invoiceId)
                || processedEvents.existsById("paid:" + invoiceId)) {
            return subscription;
        }
        processedEvents.save(new ProcessedEvent("failed:" + invoiceId));
        clearPendingBilling(subscription);
        int attempts = subscription.getPaymentAttempts() + 1;
        subscription.setPaymentAttempts(attempts);
        subscription.setLastFailedInvoiceId(invoiceId);

        if (attempts >= maxDunningAttempts) {
            subscription.setStatus(SubscriptionStatus.CANCELLED);
            subscription.setNextBillingDate(null);   // stop the dunning cycle
            log.warn("Subscription {} CANCELLED after {} failed attempts (reason: {})",
                    subscriptionId, attempts, reason);
            Subscription saved = subscriptionRepository.save(subscription);
            publisher.publishSubscriptionCancelled(saved);
            return saved;
        } else {
            subscription.setStatus(SubscriptionStatus.PAST_DUE);
            subscription.setNextBillingDate(LocalDateTime.now().plusSeconds(retryIntervalSeconds));
            log.warn("Subscription {} PAST_DUE (attempt {}/{}, retry in {}s, reason: {})",
                    subscriptionId, attempts, maxDunningAttempts, retryIntervalSeconds, reason);
        }

        return subscriptionRepository.save(subscription);
    }

    /**
     * Mid-cycle plan change with proration, "settle on next invoice" style (what
     * Stripe does by default). The plan switches IMMEDIATELY — entitlement follows
     * the new plan right away, upgrade or downgrade. The money is made fair via
     * {@code prorationBalance}: the customer already paid oldPrice for this whole
     * period but will only use the new plan for the remaining fraction of it, so
     *
     *   delta = (newPrice − oldPrice) × (time remaining / period length)
     *
     * is added to the balance (positive = owes extra, negative = credit) and folded
     * into the NEXT renewal invoice. No second mid-cycle payment flow needed, and
     * dunning retries stay correct because the balance is only cleared when a
     * renewal payment actually succeeds.
     */
    @Transactional
    public Subscription changePlan(UUID subscriptionId, UUID newPlanId) {

        Subscription subscription = getById(subscriptionId);

        if (subscription.getStatus() != SubscriptionStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Plan can only be changed on an ACTIVE subscription (status: "
                            + subscription.getStatus() + ")");
        }
        if (newPlanId.equals(subscription.getPlanId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Subscription is already on plan " + newPlanId);
        }

        if (subscription.getPendingBillingKey() != null) {
            throw conflict("A renewal payment is in progress; try again shortly");
        }
        PlanDto newPlan = activePlan(newPlanId);
        if (!newPlan.getBillingCycle().equalsIgnoreCase(subscription.getBillingCycle())) {
            throw conflict("Changing between billing cycles is not supported: cancel and subscribe again");
        }

        BigDecimal delta = prorationDelta(subscription, newPlan.getPrice());
        BigDecimal oldPrice = subscription.getAmount();

        subscription.setProrationBalance(balanceOf(subscription).add(delta));
        subscription.setPlanId(newPlanId);
        subscription.setAmount(newPlan.getPrice());
        // New cycle takes effect from the next period; the current period's dates
        // are already paid for and stay as they are.
        subscription.setBillingCycle(newPlan.getBillingCycle());

        Subscription saved = subscriptionRepository.save(subscription);

        log.info("Subscription {} plan change {} → {} ({} → {}): proration delta {}, balance now {}",
                subscriptionId, oldPrice, newPlan.getPrice(),
                delta.signum() >= 0 ? "UPGRADE" : "DOWNGRADE",
                newPlan.getName(), delta, saved.getProrationBalance());

        return saved;
    }

    /**
     * The unused-time formula. Fraction is computed in seconds so it works for any
     * cycle length (including MINUTELY test plans); result is money, so 2 decimals.
     */
    private BigDecimal prorationDelta(Subscription sub, BigDecimal newPrice) {

        LocalDateTime now = LocalDateTime.now();

        long totalSeconds = Duration.between(
                sub.getCurrentPeriodStart(), sub.getCurrentPeriodEnd()).getSeconds();
        long remainingSeconds = Math.max(0,
                Duration.between(now, sub.getCurrentPeriodEnd()).getSeconds());

        if (totalSeconds <= 0) {
            return BigDecimal.ZERO;
        }

        BigDecimal fraction = BigDecimal.valueOf(remainingSeconds)
                .divide(BigDecimal.valueOf(totalSeconds), 6, RoundingMode.HALF_UP);

        return newPrice.subtract(sub.getAmount())
                .multiply(fraction)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** Null-safe read — rows created before the column existed hold NULL. */
    private BigDecimal balanceOf(Subscription sub) {
        return sub.getProrationBalance() == null ? BigDecimal.ZERO : sub.getProrationBalance();
    }

    /**
     * Cancel a subscription. Two modes, mirroring Stripe:
     *
     * Default (cancel at period end) — the customer paid for the current period, so
     * they keep it. We only set a flag; the subscription stays ACTIVE and the renewal
     * sweep, on seeing the flag, EXPIRES it instead of re-invoicing. Reversible via
     * {@link #resume} until the period actually ends.
     *
     * Immediate — access ends right now (CANCELLED). Used for hard terminations.
     * PENDING and PAST_DUE cancels are always immediate: PENDING never had a paid
     * period to run out, and a PAST_DUE customer's paid period is already over —
     * cancelling means "stop dunning me".
     */
    @Transactional
    public Subscription cancel(UUID subscriptionId, boolean immediate) {

        Subscription subscription = getById(subscriptionId);

        switch (subscription.getStatus()) {
            case CANCELLED, EXPIRED -> {
                // Idempotent: cancelling something already dead is a no-op.
                log.info("Subscription {} already {} — cancel is a no-op",
                        subscriptionId, subscription.getStatus());
                return subscription;
            }
            case PENDING, PAST_DUE -> {
                return cancelNow(subscription);
            }
            default -> { // ACTIVE
                if (immediate) {
                    return cancelNow(subscription);
                }
                subscription.setCancelAtPeriodEnd(true);
                Subscription saved = subscriptionRepository.save(subscription);
                log.info("Subscription {} will cancel at period end ({})",
                        subscriptionId, subscription.getCurrentPeriodEnd());
                // No event yet — access hasn't ended. The sweep publishes
                // SubscriptionCancelledEvent when it actually expires.
                return saved;
            }
        }
    }

    /**
     * Undo a scheduled cancellation — the customer changed their mind before the
     * period ran out. Only possible while the subscription is still ACTIVE; once
     * it has expired or been cancelled, the road back is a new subscription.
     */
    @Transactional
    public Subscription resume(UUID subscriptionId) {

        Subscription subscription = getById(subscriptionId);

        if (subscription.getStatus() != SubscriptionStatus.ACTIVE
                || !subscription.isCancelAtPeriodEnd()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Only an ACTIVE subscription with a scheduled cancellation can be resumed"
                            + " (status: " + subscription.getStatus() + ")");
        }

        subscription.setCancelAtPeriodEnd(false);
        Subscription saved = subscriptionRepository.save(subscription);

        log.info("Subscription {} resumed — cancellation revoked, will renew on {}",
                subscriptionId, subscription.getNextBillingDate());
        return saved;
    }

    /** Hard stop: access ends now, billing stops, event goes out. */
    private Subscription cancelNow(Subscription subscription) {

        subscription.setStatus(SubscriptionStatus.CANCELLED);
        subscription.setNextBillingDate(null);      // drop out of the sweep
        subscription.setCancelAtPeriodEnd(false);   // superseded by the hard cancel
        // Close the entitlement window so checkAccess's validUntil is honest.
        subscription.setCurrentPeriodEnd(LocalDateTime.now());

        Subscription saved = subscriptionRepository.save(subscription);
        publisher.publishSubscriptionCancelled(saved);

        log.info("Subscription {} CANCELLED immediately", saved.getId());
        return saved;
    }

    /**
     * The recurring-billing heartbeat. Finds every ACTIVE subscription whose period
     * has ended and re-invoices it, dropping each back into the same
     * billing → payment → activate chain used at first subscribe. Called by the
     * scheduler; each subscription is handled independently so one failure can't
     * stall the batch.
     */
    // One transaction for the whole sweep: @Transactional proxies don't apply to
    // internal calls (startRenewal/expireIfPeriodOver are private), so the entry
    // point carries the transaction. Fine at our batch sizes; a high-volume system
    // would run one transaction per subscription.
    @Transactional
    public void runDueRenewals() {

        // Bill AHEAD: pull in subscriptions whose period ends within the lead window,
        // so the renewal completes before the old period lapses (no access gap).
        // PAST_DUE subs are swept too — those are dunning retries.
        LocalDateTime cutoff = LocalDateTime.now().plusSeconds(leadTimeSeconds);
        List<Subscription> due = subscriptionRepository
                .findByStatusInAndNextBillingDateLessThanEqual(
                        List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE), cutoff);

        if (due.isEmpty()) {
            return;
        }
        log.info("Renewal sweep: {} subscription(s) due", due.size());

        for (Subscription sub : due) {
            try {
                if (sub.isCancelAtPeriodEnd()) {
                    expireIfPeriodOver(sub);
                } else {
                    startRenewal(sub);
                }
            } catch (Exception e) {
                log.error("Renewal kickoff failed for subscription {}: {}",
                        sub.getId(), e.getMessage(), e);
            }
        }
    }

    /**
     * A cancel-at-period-end subscription reached the sweep. Bill-ahead selects
     * subscriptions {@code leadTimeSeconds} BEFORE the period ends — early renewal
     * is desirable, early expiry would rob the customer of paid-for time — so we
     * expire only once the period has genuinely lapsed, and otherwise leave it for
     * a later sweep.
     */
    private void expireIfPeriodOver(Subscription sub) {

        if (LocalDateTime.now().isBefore(sub.getCurrentPeriodEnd())) {
            return; // picked up early by the lead window — not yet
        }

        sub.setStatus(SubscriptionStatus.EXPIRED);
        sub.setNextBillingDate(null);   // drop out of the sweep
        Subscription saved = subscriptionRepository.save(sub);

        publisher.publishSubscriptionCancelled(saved);

        log.info("Subscription {} EXPIRED — scheduled cancellation took effect at {}",
                saved.getId(), saved.getCurrentPeriodEnd());
    }

    private void startRenewal(Subscription sub) {
        sub.setNextBillingDate(LocalDateTime.now().plusSeconds(retryIntervalSeconds));
        requestPayment(sub);
        subscriptionRepository.save(sub);
    }

    /**
     * Asks billing for one invoice. The key identifies the period and attempt, so a
     * sweep that runs again while a payment is in flight cannot charge twice.
     */
    private void requestPayment(Subscription sub) {
        String period = sub.getCurrentPeriodEnd() == null ? "initial" : sub.getCurrentPeriodEnd().toString();
        String key = sub.getId() + ":" + period + ":" + sub.getPaymentAttempts();
        if (key.equals(sub.getPendingBillingKey())) {
            return;
        }
        BigDecimal charge = sub.getAmount().add(balanceOf(sub)).max(BigDecimal.ZERO);
        sub.setPendingBillingKey(key);
        sub.setPendingBalanceUsed(charge.subtract(sub.getAmount()));
        publisher.publishSubscriptionCreated(sub, charge, key);
    }

    private void clearPendingBilling(Subscription sub) {
        sub.setPendingBillingKey(null);
        sub.setPendingBalanceUsed(null);
    }

    private BigDecimal usedBalance(Subscription sub) {
        return sub.getPendingBalanceUsed() == null ? BigDecimal.ZERO : sub.getPendingBalanceUsed();
    }

    private PlanDto activePlan(UUID planId) {
        PlanDto plan = billingClient.getPlan(planId);
        if (!Boolean.TRUE.equals(plan.getActive())) {
            throw conflict("Plan is not active");
        }
        return plan;
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    /** Lookup for API callers: another tenant's ID looks like it does not exist. */
    public Subscription getOwned(UUID id, UUID tenantId) {
        Subscription subscription = getById(id);
        if (!subscription.getTenantId().equals(tenantId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Subscription not found: " + id);
        }
        return subscription;
    }

    public Subscription getById(UUID id) {
        return subscriptionRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Subscription not found: " + id));
    }

    public List<Subscription> getByTenant(UUID tenantId) {
        return subscriptionRepository.findByTenantId(tenantId);
    }

    /**
     * The single source of truth for "does this tenant get the software".
     */
    public AccessResponse checkAccess(UUID subscriptionId) {

        Subscription s = getById(subscriptionId);
        LocalDateTime now = LocalDateTime.now();

        boolean withinPeriod = s.getCurrentPeriodEnd() != null
                && !now.isAfter(s.getCurrentPeriodEnd());

        boolean hasAccess;
        String reason;

        switch (s.getStatus()) {
            case ACTIVE -> {
                hasAccess = withinPeriod;
                if (!withinPeriod) {
                    reason = "period expired";
                } else if (s.isCancelAtPeriodEnd()) {
                    reason = "active, cancels at period end";
                } else {
                    reason = "active subscription";
                }
            }
            case PAST_DUE -> {
                boolean withinGrace = s.getCurrentPeriodEnd() != null
                        && !now.isAfter(s.getCurrentPeriodEnd().plusDays(GRACE_DAYS));
                hasAccess = withinGrace;
                reason = withinGrace ? "past due, within grace" : "grace expired";
            }
            default -> {
                hasAccess = false;
                reason = "status " + s.getStatus();
            }
        }

        return AccessResponse.builder()
                .subscriptionId(s.getId())
                .tenantId(s.getTenantId())
                .hasAccess(hasAccess)
                .status(s.getStatus().name())
                .validUntil(s.getCurrentPeriodEnd())
                .reason(reason)
                .build();
    }

    private LocalDateTime computePeriodEnd(LocalDateTime start, String billingCycle) {
        if (billingCycle == null) {
            return start.plusMonths(1);
        }
        return switch (billingCycle.toUpperCase()) {
            case "YEARLY"   -> start.plusYears(1);
            case "WEEKLY"   -> start.plusWeeks(1);
            case "DAILY"    -> start.plusDays(1);
            // For watching renewals live in dev — create a plan with billingCycle
            // MINUTELY and the subscription re-bills every minute.
            case "MINUTELY" -> start.plusMinutes(1);
            default         -> start.plusMonths(1); // MONTHLY
        };
    }
}
