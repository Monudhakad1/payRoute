# PayRoute

A payment orchestration engine that routes each payment to the healthiest gateway, fails over
only when it is safe, and never charges a customer twice.

![Java](https://img.shields.io/badge/Java-21-orange) ![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-green)
![MySQL](https://img.shields.io/badge/MySQL-8-blue) ![Redis](https://img.shields.io/badge/Redis-7-red)
![Kafka](https://img.shields.io/badge/Kafka-3-black) ![Docker](https://img.shields.io/badge/Docker-Compose-2496ED)

## Highlights

- **Idempotent API.** A Redis `SET NX` claim plus a database unique key: a retried request returns
  the original payment, and a reused key with a different body gets `409`.
- **Explicit state machine.** Every status change goes through one validated `transitionTo`
  method, protected by optimistic locking.
- **Double-entry ledger.** Append-only (database triggers block UPDATE and DELETE), written in the
  same transaction as the final payment status.
- **Safe failure handling.** A timeout is treated as *unknown*, not *failed*. The payment goes
  `PENDING` and is resolved against the gateway with `SELECT … FOR UPDATE SKIP LOCKED`. It never
  fails over blindly.
- **Adaptive routing.** Thompson sampling over decayed per-segment success rates kept in Redis,
  combined with Resilience4j circuit breakers.
- **Events and webhooks.** Kafka lifecycle events published after commit, with deduplicating
  consumers. HMAC-signed merchant webhooks with retry and a dead-letter state.
- **Observability.** Micrometer metrics, Prometheus, and a provisioned Grafana dashboard.

## Architecture

```
            ┌─────────────┐
 Client ───►│  REST API   │──► Idempotency (Redis + unique key)
            └──────┬──────┘
                   ▼
            ┌─────────────┐    stats    ┌───────┐
            │ Routing     │◄───────────►│ Redis │
            │ engine      │             └───────┘
            └──────┬──────┘
                   ▼
            ┌─────────────┐  timeouts + circuit breakers  ┌──────────────┐
            │ Gateway     │──────────────────────────────►│ Gateways A–C │
            │ adapter     │◄──────── callbacks ───────────└──────────────┘
            └──────┬──────┘
                   ▼
   ┌───────────────────────────────┐      after commit     ┌───────┐
   │ MySQL: payments, attempts,    │──────────────────────►│ Kafka │──► webhooks, audit
   │ ledger, transitions (Flyway)  │                       └───────┘
   └───────────────────────────────┘
```

## Payment flow

1. `POST /v1/payments` with an `Idempotency-Key` header creates the payment.
2. The routing engine picks a gateway, and an attempt row is written before the call.
3. The gateway's result is a sealed `GatewayOutcome`:

   | Outcome | Result |
   |---|---|
   | Succeeded | `SUCCESS`, with ledger entries in the same transaction |
   | Hard decline | `FAILED` |
   | Safe error (connection refused, circuit open) | Fail over, up to 3 attempts |
   | Timeout or unknown | `PENDING`, resolved by a background poller |

4. A late gateway confirmation settles the payment. A second confirmed charge is flagged
   `DUPLICATE_CHARGE` and never booked twice.

## Routing results

Measured with the included offline simulator on **100,000 synthetic payments** (seed 42). The
scenario includes a full outage, a gradual degradation and a bank-specific failure. These are
simulation results, not production traffic.

| Algorithm | Success rate | Time to shift away from an outage |
|---|---|---|
| Static weights | 86.5% | never |
| Rolling success rate | 91.7% | 322 s |
| Thompson sampling | 92.3% | 196 s |

## Tech stack

| Area | Tools |
|---|---|
| Backend | Java 21, Spring Boot 3.3, Spring Data JPA, Flyway, Resilience4j |
| Data | MySQL 8, Redis 7, Apache Kafka |
| Observability | Micrometer, Prometheus, Grafana |
| Testing | JUnit 5, Testcontainers, AssertJ, Mockito |
| DevOps | Docker, Docker Compose, Nginx, GitHub Actions |
| Extras | Next.js ops console, Python (scikit-learn, FastAPI) success scorer |

## Project structure

```
src/             Spring Boot service
mock-gateway/    Configurable gateway simulator (latency, failures, timeouts)
console/         Next.js operations console
ml-scorer/       Python success-probability model used as a routing prior
observability/   Prometheus config and Grafana dashboard
scripts/         Chaos test script
deploy/          Nginx and production configuration
```

## Getting started

**Requirements:** JDK 21, Maven, Docker. Node 22 is needed for the console.

```bash
# 1. Infrastructure
docker compose up -d mysql redis kafka prometheus grafana

# 2. Mock gateways (repeat for 9002/gw_b and 9003/gw_c)
mvn -f mock-gateway/pom.xml package
PORT=9001 GATEWAY_NAME=gw_a CALLBACK_URL=http://localhost:8080/v1/gateway-callbacks \
  java -jar mock-gateway/target/mock-gateway.jar

# 3. Application (http://localhost:8080)
mvn spring-boot:run

# 4. Console (http://localhost:3000)
cd console && npm install && npm run dev
```

Grafana is at http://localhost:3001. Or run everything in Docker:
`docker compose --profile app up -d --build`.

### Try it

```bash
curl -X POST http://localhost:8080/v1/payments \
  -H "Content-Type: application/json" -H "Idempotency-Key: order-1001" \
  -d '{"amount_minor": 49900, "currency": "INR", "order_id": "1001"}'
```

Send the same request again: it returns the same payment with `Idempotent-Replayed: true`.

## Testing

```bash
mvn verify
```

The suite has 89 tests. Integration tests run against real MySQL, Redis and Kafka through
Testcontainers, so Docker must be running. `scripts/chaos.sh` degrades a gateway under load and
reports how routing reacts.

## Roadmap

- Transactional outbox, to guarantee event delivery if the app crashes after commit
- Refund and settlement APIs
- Per-merchant API keys and rate limiting
- Integration with a real payment gateway sandbox
