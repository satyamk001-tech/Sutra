# SUTRA — Scalable Unified Task Routing & Automation

[![SUTRA CI](https://github.com/satyamk001-tech/Sutra/actions/workflows/ci.yml/badge.svg)](https://github.com/satyamk001-tech/Sutra/actions/workflows/ci.yml)

> *Connecting tasks. Orchestrating systems. Powering execution.*

SUTRA is a distributed workflow orchestration backend platform built with **Java 21**, **Spring Boot**, **Maven**, and **PostgreSQL** for defining, coordinating, and executing multi-step DAG workflows across concurrent worker instances.

---

## Why SUTRA?

Distributed applications frequently need to coordinate multi-step background work across unreliable processes. That introduces hard systems engineering problems:

- **Duplicate task claiming** when multiple workers poll concurrently
- **Worker crashes mid-task** leaving jobs stuck in flight
- **DAG dependency ordering & fan-in joins** when parallel branches finish at different times
- **Partial failures & retries** without corrupting downstream state
- **Precise delivery semantics** under at-least-once execution

SUTRA is built to solve these problems deliberately with PostgreSQL as the single transactional source of truth before layering external brokers or caches.

---

## Design Principles

- **PostgreSQL as Source of Truth:** All workflow definitions, runs, task states, leases, and execution history live in PostgreSQL. External caches are never the sole store for critical work.
- **At-Least-Once Delivery + Idempotent Execution:** Because a worker can complete an external side effect and crash before acknowledging, SUTRA enforces bounded retries, monotonic lease fencing tokens, and deterministic `(runId, taskId)` idempotency tokens rather than claiming impossible "exactly-once" external side effects.
- **Modular Monolith Before Microservices:** Starts with six enforced Spring Modulith boundaries (`common`, `workflow`, `taskengine`, `workermanagement`, `eventsaudit`, `scheduler`) and a separate runnable worker process sharing PostgreSQL, keeping early focus on orchestration correctness and crash recovery rather than deployment boilerplate.
- **No Long-Lived DB Locks During Work:** Workers claim tasks in short transactions, release database connections immediately, execute handlers outside transactions, renew leases via heartbeats, and acknowledge results with fencing checks.

---

## Architecture Overview

SUTRA separates its pure contracts, orchestration core, control-plane API, and runnable worker process into four Maven modules alongside the React/Three.js control-plane UI (`sutra-ui`):

```text
sutra/
├── sutra-contracts   # Pure Java 21 domain contracts, status enums, RetryPolicy, TaskHandler SPI
├── sutra-core        # Orchestration engine (common, workflow, taskengine, workermanagement, eventsaudit, scheduler) & V1–V8 SQL migrations
├── sutra-api         # Spring Boot REST API (/api/v1), Spring Security + JWT auth, RateLimitFilter, Swagger UI, lease/worker reapers
├── sutra-worker      # Standalone non-web worker process: polling, heartbeats, handler execution
└── sutra-ui          # React + TypeScript + Three.js isometric DAG control plane & frosted bento HUD
```

### Core Execution Mechanics

- **Static DAG Validation:** Iterative topological sort (Kahn's algorithm) rejects cycles, self-loops, unknown parent references, empty graphs, and duplicate keys/edges at registration time.
- **Immutable Definition Versioning & Run Snapshotting:** Workflow definitions are versioned immutably per `(name, version)` and materialized into concrete `tasks` and `task_dependencies` rows on run start.
- **Atomic Claiming (`SKIP LOCKED`):** Workers poll claimable tasks using `WITH candidate AS MATERIALIZED ... FOR NO KEY UPDATE OF t SKIP LOCKED`, bumping a monotonic `fencing_token` and recording a `task_attempts` entry.
- **Fenced Heartbeats & Crash Recovery:** Active workers extend `lease_expires_at` via PostgreSQL `clock_timestamp()` under `fencing_token` checks (`StaleLeaseException` on mismatch), while `sutra-api` sweepers reclaim expired leases from crashed workers.
- **Fan-In Joins & JSONB Dataflow:** Diamond joins unlock downstream tasks atomically under `READ COMMITTED` global lock ordering and merge completed parent outputs into child `input_payload`.
- **Built-In Task Handlers & Auto-Bootstrap:** Ships `order-workflow` domain handlers (`payment.validate`, `inventory.reserve`, `fraud.check`, `shipping.arrange`, `notification.send`), generic pipeline utilities (`noop.echo`, `delay.wait`, SSRF-guarded `http.webhook`), and startup catalog seeding when empty.
- **Retries, Failure Cascade & Cooperative Cancellation:** Failed tasks follow bounded `FIXED` / `EXPONENTIAL` backoff (`RETRY_SCHEDULED`), mark unreachable descendants `UPSTREAM_FAILED` on terminal failure, support manual operator retry and dead-letter inspection, and respond to cooperative cancellation signals via heartbeats.
- **Enterprise Auth, Rate Limiting & SSRF/IDOR Defense:** Supports Spring Security stateless `SecurityFilterChain`, `BCryptPasswordEncoder(12)`, `/api/v1/auth/*` (5-attempt lockout, refresh-token rotation + replay-family revocation, dual-key JWT rotation), per-`(tenant, ip)` token-bucket `RateLimitFilter` (`429`), strict cross-tenant ownership + tenant-scoped `Idempotency-Key` isolation (`V8`), and `OutboundUrlValidator` (blocking loopback, RFC1918, link-local, IPv6 ULA, CGNAT, redirects, and >64 KiB webhook responses).

---

## Technology Stack

| Area | Choice | Purpose |
|------|--------|---------|
| Language | Java 21 LTS | Records, concurrency primitives, long-term support runtime |
| Framework | Spring Boot 4.2 | WebMVC REST APIs (`/api/**`, `/api/v1/**`), SSE, Scheduling, Actuator probes |
| Security | Spring Security, BCrypt, HS256 JWT | Password hashing (`BCryptPasswordEncoder(12)`), refresh rotation, RBAC, token-bucket `429` throttling |
| Build | Apache Maven (multi-module) | Module isolation across contracts, core, API, and worker |
| Database | PostgreSQL 18 | Transactional DAG state, `FOR NO KEY UPDATE SKIP LOCKED`, `JSONB`, partial indexes |
| Migrations | Flyway (`V1`–`V8`) | Versioned SQL DDL in `sutra-core` executed on startup by `sutra-api` |
| Persistence | Spring Data JPA + Spring `JdbcClient` | JPA for workflow definitions; `JdbcClient` + `TransactionTemplate` for atomic queue/lease SQL |
| Caching & Eventing | Redis & Apache Kafka / Redpanda | Optional distributed hot-read workflow cache and transactional outbox event streaming |
| Frontend UI | React 19, TypeScript, Three.js, Vite | 3D isometric DAG visualizer + frosted bento HUD served via non-root `nginx-unprivileged` |
| Monitoring | Micrometer, Prometheus, Grafana | JVM, Hikari, outbox, worker, and throughput telemetry dashboards |
| API Docs | Springdoc OpenAPI (Swagger UI) | Interactive REST API documentation (`ADMIN`-protected when security is enabled) |
| Local Infra | Docker Compose & Kustomize | Hardened local compose stack and non-root Kubernetes manifests (`deploy/k8s`) |
| Testing & Load | JUnit 5, Mockito, Testcontainers, ArchUnit, k6 | Unit, WebMvc security, Spring Modulith, real crash-recovery, and `k6` burst tests |
| CI & Supply Chain | GitHub Actions, Gitleaks, Trivy | SHA-pinned CI workflows, secret-history scanning, and `CRITICAL` CVE checks |

---

## Control Plane API & Observability Surface

All REST resources support both `/api/**` and versioned `/api/v1/**` route prefixes:

| Method | Endpoint | Purpose |
|--------|----------|---------|
| `POST` | `/api/v1/auth/register` | Register a least-privilege `VIEWER` account (`BCrypt`) |
| `POST` | `/api/v1/auth/login` | Authenticate credentials and issue HS256 JWT + refresh token (5-attempt lockout) |
| `POST` | `/api/v1/auth/refresh` | Rotate refresh token and issue a fresh JWT (with reuse-family revocation) |
| `POST` | `/api/v1/auth/logout` | Revoke an active refresh token |
| `GET` | `/api/v1/workflows` (`/paged`) | List registered workflow DAG definitions (or bounded `PagedResponse`) |
| `POST` | `/api/v1/workflows` | Register a validated, versioned workflow DAG definition |
| `GET` | `/api/v1/workflows/{workflowId}` | Retrieve a workflow definition, steps, edges, and retry policies |
| `PATCH` | `/api/v1/workflows/{workflowId}` | Update workflow description metadata |
| `DELETE` | `/api/v1/workflows/{workflowId}` | Delete an unreferenced workflow (`409` if referenced by runs/schedules) |
| `POST` | `/api/v1/workflows/{workflowId}/archive` | Archive a workflow definition to block new runs |
| `GET` | `/api/v1/runs` (`/paged`) | List recent workflow runs (filterable by `status` & `workflowId`, tenant-scoped) |
| `POST` | `/api/v1/workflows/{workflowId}/runs` | Start a workflow run (supports `Idempotency-Key`) |
| `GET` | `/api/v1/runs/{runId}` | Inspect workflow run status and overall progress |
| `GET` | `/api/v1/runs/{runId}/tasks` | Inspect task states, lease metadata, and attempt history |
| `GET` | `/api/v1/runs/{runId}/events` | Inspect chronological execution audit events |
| `GET` | `/api/v1/runs/{runId}/stream` | Stream real-time Server-Sent Events (`run-snapshot`) for an active run |
| `GET` | `/api/v1/tasks/dead-letter` | List terminal `FAILED` tasks with exhausted retry budgets |
| `POST` | `/api/v1/tasks/{taskId}/retry` | Manually retry a terminal `FAILED` task and unblock eligible descendants |
| `POST` | `/api/v1/runs/{runId}/cancel` | Cooperatively cancel an active workflow run |
| `POST` | `/api/v1/runs/{runId}/compensate` | Trigger an idempotent reverse-order Saga compensation run |
| `POST` | `/api/v1/workflows/{workflowId}/schedules` | Register a recurring `CRON` or delayed workflow schedule |
| `GET` | `/api/v1/schedules` | List registered workflow schedules and misfire policies |
| `GET` | `/api/v1/schedules/{scheduleId}` | Inspect a schedule definition and next trigger state |
| `POST` | `/api/v1/schedules/{scheduleId}/pause` | Pause an active workflow schedule |
| `POST` | `/api/v1/schedules/{scheduleId}/resume` | Resume a paused workflow schedule |
| `GET` | `/api/v1/workers` | List registered workers, capacities, and heartbeat status |
| `GET` | `/api/v1/outbox/stats` | Count `PENDING` and `DEAD_LETTERED` events in the transactional outbox |
| `POST` | `/api/v1/outbox/relay` | Manually sweep a batch of pending outbox events (`batchSize`) |
| `GET` / `POST` | `/api/v1/outbox/dead-letters` (`/replay`) | Inspect and replay `DEAD_LETTERED` outbox events |
| `GET` | `/actuator/prometheus` | Expose JVM, Hikari, and SUTRA Micrometer metrics (`ADMIN` required when secured) |

---

## Visual Control Plane (`sutra-ui`)

SUTRA includes a **React + TypeScript + Three.js** visual control plane (`sutra-ui`) built around a two-layer hybrid interface supporting both interactive offline **Demo Simulation** (Diamond Flow, Retry Recovery, Failure Cascade + Manual Retry, Cancel Mid-Flight) and **Live API** polling against `sutra-api`:

- **3D Isometric Topology Stage (Three.js PBR + Bloom):** Renders stepped beveled hardware pedestals (`RoundedBoxGeometry`), clearcoat acrylic shrouds, heatsink cooling fins, local status bounce lighting, `PMREMGenerator`/`RoomEnvironment` IBL reflections, and an `EffectComposer` + `UnrealBloomPass` + `ACESFilmicToneMapping` pipeline—plus a 1-click **Studio Light** / **Unreal Dark** viewport toggle.
- **Tactile Frosted Bento HUD (HTML/CSS Overlay):** Pairs frosted white and cobalt-accented telemetry tiles directly over the WebGL stage for inspecting `TaskStatus`, `fencing_token` attempts, JSON payloads, `execution_events` timelines, live **Worker Fleet** status, **Cron** schedules, custom DAG registration, workflow archiving, parameterized **Run Payload** submission, server-side run status filtering, live **Outbox** flushing, **JSON** snapshot export, `/api/v1/auth/login` JWT sign-in (`X-Sutra-Api-Key` / `Bearer` + `X-Sutra-Tenant-Id`), operator **Retry** / **Cancel** / **Compensate Saga** actions via `sutra-api` SSE streaming, and viewport shortcuts (`Space` / `F` / `R` / `O` / `T`).

### Visual Direction & UI Concept Previews

| Isometric DAG & Cluster Stage | Frosted Bento Telemetry & Controls |
| :---: | :---: |
| ![Isometric 3D Workflow Topology Concept](docs/images/ui-topology-stage.jpg) | ![Frosted Acrylic & Cobalt Telemetry HUD Concept](docs/images/ui-telemetry-bento.jpg) |
| *Procedural 2.5D/isometric stage showing workflow nodes, bundled dependency conduits, and execution signal pulses.* | *Translucent frosted-white and cobalt bento overlay for throughput metrics, task inspection, and operator controls.* |

---

## Quick Start

### Option A: Full-Stack Docker Compose (PostgreSQL + API + Worker + UI)

```bash
# Build and start PostgreSQL 18, sutra-api, sutra-worker, and the nginx-served UI
docker compose --profile fullstack up -d --build

# Optional: include Prometheus (http://localhost:9090) & pre-provisioned Grafana (http://localhost:3001)
docker compose --profile fullstack --profile monitoring up -d --build

# Optional: include Redis hot-read cache & Redpanda Kafka broker
docker compose --profile fullstack --profile cache --profile eventing up -d --build
```

- Visual Control Plane (`sutra-ui`): `http://localhost:3000` (unprivileged non-root nginx on container port `8080`, overrideable via `SUTRA_UI_HOST_PORT`)
- REST API & Swagger UI (`sutra-api`): `http://localhost:8080/swagger-ui.html` (override host port via `SUTRA_API_HOST_PORT`, DB port via `POSTGRES_HOST_PORT`)
- Prometheus Scrape Endpoint: `http://localhost:8080/actuator/prometheus` (requires `ADMIN` auth when `SUTRA_SECURITY_ENABLED=true`; blocked at `sutra-ui` edge proxy)
- Prometheus UI (`monitoring` profile): `http://localhost:9090`
- Grafana Dashboard (`monitoring` profile, `admin` / `${GRAFANA_ADMIN_PASSWORD:-sutra_dev_password}`): `http://localhost:3001`

### Option B: Local Development Mode

```bash
# 1. Start PostgreSQL 18 only (Docker required)
docker compose up -d

# 2. Run control-plane API + Flyway migrations + Swagger UI (http://localhost:8080/swagger-ui.html)
./mvnw -pl sutra-api spring-boot:run

# 3. Start standalone worker runtime
./mvnw -pl sutra-worker spring-boot:run

# 4. Run Three.js visual control plane (http://localhost:5173)
cd sutra-ui && npm install && npm run dev
```

To run unit, WebMvc, ArchUnit, and Spring Modulith tests (no Docker required), the full PostgreSQL integration suite, or the `k6` burst load benchmark:

```bash
./mvnw -B test       # Unit, WebMvc, ArchUnit, Spring Modulith tests
./mvnw -B verify     # Full build + Testcontainers PostgreSQL 18 integration tests
docker run --rm --network sutra_default -v "${PWD}/benchmarks/k6:/scripts:ro" -e SUTRA_API_URL=http://sutra-api:8080 -e SUTRA_MULTI_TENANT=1 grafana/k6:latest run /scripts/order-workflow-load.js
```

**Measured `k6` Baseline** (Docker Compose `postgres` + `sutra-api` + `sutra-worker`, 60s ramp up to 25 multi-tenant VUs on `order-workflow`): **7,199 HTTP requests (`119.51 req/s`)** — **3,599 5-step diamond runs started + queried (`59.75 runs/s`)**, **0.00% failure rate (`7,199/7,199` checks passed)**, **`9.08 ms` avg** latency, **`18.59 ms` P95** latency (`< 500 ms` threshold). Under single-tenant overload (`~98 req/s` from one client IP), `RateLimitFilter` enforces the `50 req/s` (`200` burst) token-bucket cap cleanly with HTTP `429 Too Many Requests` (`0` server `5xx` errors).

### Option C: Kubernetes (Kustomize) & Enterprise Security

```bash
# 1. Provision out-of-band secrets (do not commit credentials to YAML)
kubectl -n sutra create secret generic sutra-secrets \
  --from-literal=POSTGRES_PASSWORD='<STRONG_DB_PASSWORD>' \
  --from-literal=SPRING_DATASOURCE_PASSWORD='<STRONG_DB_PASSWORD>' \
  --from-literal=SUTRA_OIDC_HMAC_SECRET='<32_PLUS_BYTE_RANDOM_SECRET>' \
  --from-literal=SUTRA_API_KEY='<STRONG_16_PLUS_BYTE_KEY>'

# 2. Deploy PostgreSQL 18 StatefulSet, sutra-api, sutra-worker (2 replicas), and non-root sutra-ui
kubectl apply -k deploy/k8s
```

`sutra-config` defaults Kubernetes deployments to `SUTRA_SECURITY_ENABLED=true` and `SUTRA_RBAC_ENABLED=true`, enforced fail-closed at boot by `SecurityStartupValidator`, with all pods running non-root (`readOnlyRootFilesystem: true`, `capabilities.drop: ["ALL"]`) and unprivileged `sutra-ui` serving on container port `8080` with strict CSP/security headers. Set `SUTRA_OIDC_PREVIOUS_HMAC_SECRET=<old-secret>` during zero-downtime key rotation, use [deploy/postgres/init-least-privilege-roles.sql](deploy/postgres/init-least-privilege-roles.sql) for separated DDL/DML PostgreSQL roles, and see [docs/SECURITY_AUDIT.md](docs/SECURITY_AUDIT.md) for the STRIDE threat model and verification summary. Control-plane roles can also be extracted selectively via `--spring.profiles.active=workflow-service`, `scheduler-service`, or `relay-service`.

---

## Roadmap

### Milestone 1 — Core PostgreSQL Orchestration MVP
1. **Workspace, Schema & Persistence Foundation** — 4-module Maven build, module boundaries, Flyway PostgreSQL 18 schema, hybrid JPA/`JdbcClient` setup
2. **Workflow Definitions & Static DAG Validation** — Immutable `(name, version)` workflows, Kahn cycle/reference validation, RFC 9457 error responses
3. **Run Instantiation & Idempotency** — Atomic graph materialization (`tasks` + `task_dependencies`) and `Idempotency-Key` deduplication
4. **Transactional Audit Log & Inspection APIs** — Same-transaction `execution_events`, run/task/event query endpoints, OpenAPI/Swagger UI
5. **Worker Runtime & Atomic Task Claiming** — Standalone `sutra-worker`, capability registration, `SKIP LOCKED` claiming, non-transactional execution
6. **Fenced Heartbeats, Leases & Crash Recovery** — `clock_timestamp()` lease extension, zombie `fencing_token` rejection, expired-lease recovery sweeper
7. **DAG Fan-In Resolution, Dataflow & Completion Rollup** — Safe `READ COMMITTED` diamond joins, JSONB `upstreamOutputs` passing, serialized run completion
8. **Automatic Retries & Downstream Failure Cascade** — Bounded `FIXED`/`EXPONENTIAL` backoff retries, `UPSTREAM_FAILED` propagation, sibling branch draining
9. **Manual Task Retry & Cooperative Run Cancellation** — Operator retry reversal and race-safe `CANCELLING -> CANCELLED` flow
10. **Order Workflow Demo & Adversarial Verification** — End-to-end Order Workflow (`validate-payment` → `reserve-inventory` / `fraud-check` → `arrange-shipment` → `send-confirmation`) with fault/delay injection and Testcontainers + `EXPLAIN ANALYZE` proofs

### Milestone 2 — Scheduling, Outbox Relay, Security & Cloud Operations
1. **Workflow Scheduling:** One-time, delayed, and recurring cron workflow triggers (`workflow_schedules`) with timezone support and `FIRE_NOW` / `SKIP` misfire policies
2. **Transactional Outbox Relay:** `FOR UPDATE SKIP LOCKED` sweeping over `execution_events`, `/api/outbox` stats/relay endpoints, optional SSRF-guarded HTTP webhook sink (`SUTRA_OUTBOX_WEBHOOK_URL`), and Prometheus delivery counters
3. **Observability & Load Testing:** Micrometer Prometheus metrics (`/actuator/prometheus`), pre-provisioned Grafana dashboard, SSE `/api/runs/{runId}/stream`, and `k6` burst load benchmark
4. **Security & Cloud Deployment:** Optional `X-Sutra-Api-Key` control-plane auth, multi-stage Dockerfiles, `fullstack` + `monitoring` Compose profiles, Kubernetes Kustomize manifests (`deploy/k8s`), and GitHub Actions CI

### Milestone 3 — Eventing, Sagas, Scale & Enterprise Operations
1. **Eventing & Sagas:** Apache Kafka `OutboxPublisher` sink (`sutra.outbox.kafka.enabled`), PostgreSQL-backed `IdempotentEventConsumer` (`processed_outbox_events`), and reverse-order Saga compensation DAG orchestration (`POST /api/runs/{runId}/compensate`)
2. **Scale & Service Extraction:** Hot-read workflow definition cache (`InMemoryWorkflowDefinitionCache` + optional `RedisWorkflowDefinitionCache` via `sutra.cache.redis.enabled`) and selective Spring extraction profiles (`workflow-service`, `scheduler-service`, `relay-service`)
3. **Enterprise Security & Distributed Tracing:** Optional HS256 OIDC JWT verification & RBAC role enforcement (`ADMIN`, `OPERATOR`, `VIEWER`), `X-Sutra-Tenant-Id` multi-tenant isolation, and W3C `traceparent` trace context propagation from HTTP edge into `sutra-worker` MDC logs

### Milestone 4 — Application, Container & Supply-Chain Security Hardening
1. **SSRF, Tenant Isolation & Idempotency Scoping:** Hardened outbound webhooks (`OutboundUrlValidator` blocking private/ULA/CGNAT/loopback/metadata ranges + DNS IP pinning + `64 KiB` streaming cap), eliminated client-spoofed `X-Sutra-Role` elevation, enforced cross-tenant ownership checks (`*ForTenant`), and scoped `Idempotency-Key` uniqueness per `(tenant_id, workflow_id, idempotency_key)` (`V8`) alongside outbox DLQ inspection/replay (`V6`).
2. **Spring Security, Auth Lifecycle & API Resilience:** Integrated stateless `SecurityFilterChain`, `BCryptPasswordEncoder(12)`, `/api/v1/auth/{register,login,refresh,logout}` with 5-attempt lockout + refresh rotation + reuse revocation, dual-key JWT rotation, token-bucket `RateLimitFilter` (`429`), bounded Tomcat limits, workflow `PATCH`/`DELETE` + `/paged` APIs, `/api/v1/tasks/dead-letter`, and sanitized `500` `ProblemDetail` errors.
3. **Containers, Kubernetes & CI/CD Security:** Migrated `sutra-ui` to `nginxinc/nginx-unprivileged:1.27-alpine` with strict CSP/security headers, applied `cap_drop: ALL` / `readOnlyRootFilesystem` / non-root UIDs across Compose and Kustomize, removed inline K8s `Secret` literals, added fail-closed `SecurityStartupValidator`, prepared least-privilege DB roles (`V7` + `deploy/postgres/init-least-privilege-roles.sql`), and enabled SHA-pinned CI with `Gitleaks` + `Trivy` scans. See [docs/SECURITY_AUDIT.md](docs/SECURITY_AUDIT.md).
