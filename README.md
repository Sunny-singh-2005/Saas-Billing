# SaaS Billing Platform

**An event-driven, multi-tenant subscription billing backend built with Spring Boot, RabbitMQ and PostgreSQL.**

![Java](https://img.shields.io/badge/Java-21-orange) ![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.5-6DB33F) ![RabbitMQ](https://img.shields.io/badge/RabbitMQ-3-FF6600) ![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-336791) ![Docker](https://img.shields.io/badge/Docker-Compose-2496ED)

Charging a card once is easy. The hard part is everything around it: a service that crashes between saving data and announcing it, a message delivered twice, a declined renewal, a plan upgrade halfway through the month. This project is built around those cases.

> The payment gateway is a **mock**. No real money moves.

## Contents

[Features](#features) · [Architecture](#architecture) · [Quick start](#quick-start) · [API](#api) · [Design decisions](#design-decisions) · [Configuration](#configuration) · [Testing](#testing) · [Limitations](#limitations-and-roadmap)

## Features

- **Self-service signup** that creates a tenant and its first admin together
- **Full subscription lifecycle:** activation, renewal, retries on failed payment, cancel, resume
- **Proration** when changing plans mid-cycle
- **Transactional outbox** with RabbitMQ publisher confirms
- **Duplicate-safe consumers** and dead-letter queues
- **JWT security** on every service, with tenant-scoped data and `ADMIN` / `MEMBER` roles

## Architecture

```mermaid
flowchart LR
    C[Client] --> US[user-service :8081]
    C --> SS[subscription-service :8084]
    C --> BS[billing-service :8082]
    C --> PS[payment-service :8083]
    SS -- REST: plan lookup --> BS
    SS <--> MQ{{RabbitMQ}}
    BS <--> MQ
    PS <--> MQ
    PS --> GW[Mock gateway]
```

Each service owns its own database. They share only `common-lib`: event classes, JWT security and queue setup. The one synchronous call between services is the plan lookup.

### Payment flow

```mermaid
sequenceDiagram
    participant S as subscription
    participant B as billing
    participant P as payment
    S->>B: subscription.created
    B->>P: invoice.created
    P->>P: charge through gateway
    P-->>S: payment.succeeded or payment.failed
    P-->>B: payment.succeeded or payment.failed
```

All messages go through the `billing.exchange` topic exchange.

| Routing key | Publisher | Consumers |
|---|---|---|
| `subscription.created` (billing requested, also used for renewals) | subscription | billing |
| `invoice.created` | billing | payment |
| `payment.succeeded`, `payment.failed` | payment | subscription, billing |
| `subscription.activated`, `subscription.cancelled` | subscription | none yet |

### Subscription lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> ACTIVE: payment succeeds
    PENDING --> PAST_DUE: payment fails
    ACTIVE --> PAST_DUE: renewal fails
    PAST_DUE --> ACTIVE: retry succeeds
    PAST_DUE --> CANCELLED: 4th failure or cancel
    PENDING --> CANCELLED: cancel
    ACTIVE --> CANCELLED: immediate cancel
    ACTIVE --> EXPIRED: scheduled cancel takes effect
```

A past-due subscription keeps access for up to 3 days after its paid period ends. One that never paid has no access.

## Quick start

**You need** Docker with Compose. The smoke test also needs `bash`, `curl` and `jq`.

```bash
cp .env.example .env        # set JWT_SECRET and PLATFORM_ADMIN_KEY
docker compose up --build
```

Once all four services have started, in a second terminal:

```bash
./scripts/smoke-test.sh     # signup → plan → subscribe → waits for ACTIVE
```

The RabbitMQ console is at http://localhost:15672 (`guest` / `guest`).

### See the failure path

In `.env`, set:

```bash
MOCK_PAYMENT_MODE=decline   # or "error" to exercise retries and the DLQ
DUNNING_RETRY_SECONDS=10
```

Run `docker compose up -d`, then create a new subscription. It moves to `PAST_DUE` and, after 4 attempts, to `CANCELLED`. The smoke test reports failure in this mode, as expected.

### Run without Docker

You need Java 21, Maven 3.9+, PostgreSQL and RabbitMQ. Create the databases in `docker/init.sql`, export `JWT_SECRET` and `PLATFORM_ADMIN_KEY`, then:

```bash
mvn clean install
mvn spring-boot:run -pl user-service    # repeat for the other three, one terminal each
```

## API

### Walkthrough

```bash
# 1. Sign up
curl -X POST localhost:8081/api/signup -H "Content-Type: application/json" \
  -d '{"companyName":"Acme","domain":"acme.com","email":"admin@acme.com","password":"secret123"}'

# 2. Log in, then copy data.token from the response
curl -X POST localhost:8081/api/auth/login -H "Content-Type: application/json" \
  -d '{"email":"admin@acme.com","password":"secret123"}'
TOKEN=<paste-token>

# 3. Create a plan (platform operator only)
curl -X POST localhost:8082/api/plans -H "Content-Type: application/json" \
  -H "Authorization: Bearer $TOKEN" -H "X-Platform-Key: <your-platform-key>" \
  -d '{"name":"Pro","price":49.99,"billingCycle":"MONTHLY"}'

# 4. Subscribe using the plan id
curl -X POST localhost:8084/api/subscriptions -H "Content-Type: application/json" \
  -H "Authorization: Bearer $TOKEN" -d '{"planId":"<plan-id>"}'

# 5. Check access
curl localhost:8084/api/subscriptions/<subscription-id>/access -H "Authorization: Bearer $TOKEN"
```

### Endpoints

| Service | Method and path | Access |
|---|---|---|
| user | `POST /api/signup`, `POST /api/auth/login` | Public |
| user | `POST /api/users` | Admin |
| billing | `GET /api/plans`, `GET /api/plans/{id}` | Signed in |
| billing | `POST /api/plans` | Platform key |
| billing | `GET /api/invoices` | Signed in |
| payment | `GET /api/payments`, `GET /api/payments/invoice/{invoiceId}` | Signed in |
| subscription | `GET /api/subscriptions`, `GET /api/subscriptions/{id}`, `GET /api/subscriptions/{id}/access` | Signed in |
| subscription | `POST /api/subscriptions` | Admin |
| subscription | `POST /api/subscriptions/{id}/change-plan` with `{"newPlanId":"..."}` | Admin |
| subscription | `POST /api/subscriptions/{id}/cancel?immediate=false`, `POST /api/subscriptions/{id}/resume` | Admin |

Billing cycles: `MONTHLY`, `YEARLY`, `WEEKLY`, `DAILY`, and `MINUTELY` for testing. Currency is USD.

## Design decisions

**Transactional outbox instead of publishing directly.** Saving a row and sending a message are two systems, and a crash between them loses one. The event is written to `outbox_events` in the same transaction as the change. A relay publishes it and marks it done only after RabbitMQ confirms and routes it.

**Assume every message arrives twice.** Delivery is at-least-once, so:

| Risk | Protection |
|---|---|
| Two invoices for one billing attempt | Unique billing key: subscription, period and attempt |
| Two charges for one invoice | One payment row per invoice, and finished payments are skipped |
| Two periods granted for one payment | Processed payment events are recorded |
| Concurrent updates to a subscription | Optimistic locking with `@Version` |

**Declines and outages are different.** A declined payment is recorded as failed at once. A gateway error is tried 3 times, sent to `invoice.dlq.queue`, and only then counted as a failure.

**Renewals do not drift.** A new period starts when the old one ended, not when the scheduler happened to run.

**Proration settles on the next invoice.** `(new price − old price) × fraction of period remaining` is added to a balance. Payment removes only the amount that was actually invoiced.

**Tenant identity comes from the token.** Request bodies cannot choose a tenant, and another tenant's subscription returns 404.

## Configuration

| Variable | Default | Used by |
|---|---|---|
| `JWT_SECRET` | required, at least 32 characters | all services |
| `PLATFORM_ADMIN_KEY` | required | billing |
| `MOCK_PAYMENT_MODE` | `success` | payment |
| `DUNNING_RETRY_SECONDS` | `86400` | subscription |
| `DB_HOST`, `DB_PORT`, `DB_USERNAME`, `DB_PASSWORD` | `localhost`, `5432`, `postgres`, `postgres` | all services |
| `RABBITMQ_HOST`, `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD` | `localhost`, `guest`, `guest` | all except user |
| `BILLING_URL` | `http://localhost:8082` | subscription |

The default passwords are for local development only.

## Testing

```bash
mvn verify
```

Unit tests cover JWT validation, duplicate events, cross-tenant access, proration and declined payments. GitHub Actions runs the same command on every push and pull request.

## Project structure

```
├── common-lib/             events, JWT security, queue setup
├── user-service/           signup, login, users
├── billing-service/        plans, invoices, outbox
├── payment-service/        gateway port, mock adapter, DLQ handling, outbox
├── subscription-service/   lifecycle, renewals, dunning, proration, outbox
├── docker/init.sql         creates the four databases
├── scripts/smoke-test.sh   end-to-end check
└── docker-compose.yml
```

## Limitations and roadmap

- [ ] Real gateway adapter (Stripe or Razorpay) with webhooks. Move the gateway call out of the database transaction first
- [ ] Integration tests with Testcontainers
- [ ] Database migrations (Flyway) instead of `ddl-auto`
- [ ] Safe outbox relaying with several instances of a service
- [ ] Refunds for payments that arrive after cancellation
- [ ] Plan changes across billing cycles
- [ ] Consumer for lifecycle events, which currently collect in `subscription.lifecycle.queue`
- [ ] Asymmetric JWT signing, so only `user-service` can issue tokens
- [ ] Metrics and distributed tracing

A tenant can have one live subscription at a time.