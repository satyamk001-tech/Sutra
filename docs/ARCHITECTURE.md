# SUTRA — System Architecture & Engineering Specification Audit

> **Status:** Modular Monolith (Milestones 1–3 Implemented) · Phase 1 Architectural Baseline & Gap Roadmap

---

## 1. Architectural Style & Module Topology

SUTRA follows a **Modular Monolith** architecture enforced at build time by **Spring Modulith** (`ModularityTests`) and **ArchUnit** (`ContractsArchitectureTest`, `ApiBoundaryArchTest`, `WorkerBoundaryArchTest`), paired with profile-driven selective service extraction:

```text
sutra/
├── sutra-contracts     # Pure domain enums, RetryPolicy, ClaimedTask/HeartbeatResult DTOs, TaskHandler SPI
├── sutra-core          # 6 Spring Modulith modules: common, workflow, taskengine, workermanagement, eventsaudit, scheduler
├── sutra-api           # Control-plane REST API, Flyway schema owner (V1–V5), security/tracing filters, reapers, outbox/scheduler pollers
├── sutra-worker        # Standalone non-web worker runtime (Semaphore backpressure, fenced heartbeats, step timeouts)
└── sutra-ui            # React + TypeScript + Three.js PBR topology visualizer & control-plane HUD
```

### Internal Module Responsibilities (`sutra-core`)

| Module | Package | Responsibility | Persistence Strategy |
| :--- | :--- | :--- | :--- |
| **common** | `com.sutra.core.common` | JSONB codec (`JsonbCodec`), UTC timestamp bindings (`PgTimestamps`) | Utility |
| **workflow** | `com.sutra.core.workflow` | Immutable `(name, version)` DAGs, Kahn cycle/reference validation, archiving, hot-read cache (`WorkflowDefinitionCache`) | Spring Data JPA (aggregate graph + fetch joins) |
| **taskengine** | `com.sutra.core.taskengine` | Atomic run/DAG materialization, `SKIP LOCKED` claiming, `fencing_token` heartbeats, `READ COMMITTED` fan-in joins, retries, failure cascade, cancellation, reverse Saga compensation | `JdbcClient` + `TransactionTemplate` |
| **workermanagement** | `com.sutra.core.workermanagement` | Worker registration, live heartbeats, dead-worker marking & orphan task release | `JdbcClient` |
| **eventsaudit** | `com.sutra.core.eventsaudit` | Same-transaction `execution_events` append, `FOR UPDATE SKIP LOCKED` outbox relay, idempotent consumer registry (`processed_outbox_events`) | `JdbcClient` |
| **scheduler** | `com.sutra.core.scheduler` | `ONCE`, `DELAYED`, and Spring `CRON` trigger computation (`zone_id`, `FIRE_NOW`/`SKIP` misfire policies) | `JdbcClient` |

### Selective Service Extraction Profiles

The deployable `sutra-api` artifact ships opt-in Spring profiles (`application-workflow-service.yml`, `application-scheduler-service.yml`, `application-relay-service.yml`) backed by `@ConditionalOnProperty` module switches (`sutra.api.modules.*`) and independent poller toggles (`sutra.scheduler.enabled`, `sutra.outbox.enabled`, `sutra.recovery.enabled`).

---

## 2. Database Engineering (PostgreSQL 18 + Flyway `V1`–`V5`)

PostgreSQL serves as the single transactional source of truth. Database DDL is strictly Flyway-managed (`spring.jpa.hibernate.ddl-auto: validate`, `open-in-view: false`):

| Migration | Schema & Tuning Highlights |
| :--- | :--- |
| `V1__init_schema.sql` | Normalized core tables: `workflows`, `workflow_steps`, `workflow_edges`, `workers`, `workflow_runs`, `tasks`, `task_dependencies`, `task_attempts`, `execution_events` with check & FK constraints |
| `V2__indexes_and_tuning.sql` | Partial claim index (`idx_tasks_claimable`), lease expiry index (`idx_tasks_lease_expiry`), unsatisfied dependency index (`idx_task_deps_child`), outbox index, unique idempotency index (`uq_workflow_runs_idempotency`), `tasks` `fillfactor=70` + tuned autovacuum |
| `V3__workflow_schedules.sql` | `workflow_schedules` + partial due-trigger index (`idx_workflow_schedules_due`) |
| `V4__outbox_relay_index.sql` | Partial index covering `'RECORDED'` and `'PENDING'` outbox rows (`idx_execution_events_outbox_pending`) |
| `V5__v3_enterprise_saga_outbox.sql` | `workflow_steps.compensation_task_type`, `workflow_runs.tenant_id`, `workflow_runs.traceparent`, `idx_workflow_runs_tenant_created`, and `processed_outbox_events` |

### Key Concurrency & Transaction Trade-Offs

1. **PostgreSQL `FOR NO KEY UPDATE OF t SKIP LOCKED` + Monotonic `fencing_token` vs Redis Redlock:**
   Workers claim tasks in sub-millisecond DB transactions, release connections before invoking `TaskHandler.execute(...)`, and validate `fencing_token` on every heartbeat, completion, and failure. Dead or partitioned workers cannot commit stale outputs (`StaleLeaseException`), avoiding distributed-lock clock-skew hazards.
2. **Unified `execution_events` Table (Audit + Transactional Outbox) vs Separate `outbox_events` Table:**
   Recording domain audit events and outbox state in the same table removes duplicate writes during task claiming/fan-in transitions while keeping ordering monotonic via identity `id`.
   *Trade-off:* Separate DLQ retry columns (`retry_count`, `last_error`, `DEAD_LETTERED` status or a dedicated `outbox_dead_letters` archive) should be added before enabling high-volume unreliable downstream brokers.
3. **`READ COMMITTED` Sorted Lock Ordering for Diamond Fan-In Joins:**
   Child dependency rows are locked in deterministic primary-key order on parent completion, avoiding deadlocks and lost wakeups without `SERIALIZABLE` retry overhead.

---

## 3. Existing Codebase Inventory vs Target Production Specification

| Requirement Area | Current Verified Baseline | Remaining Gaps to Close |
| :--- | :--- | :--- |
| **Runtime & Build** | Java 21 target (`pom.xml`, Temurin 21 CI/Docker), Spring Boot 4.2.0, Maven 4-module reactor | Upgrade compiler release & CI/Docker targets to **Java 25** cleanly |
| **Workflow Lifecycle** | Immutable DAG creation, Kahn validation, archive endpoint (`POST /api/workflows/{id}/archive`), LRU & Redis cache | Metadata update (`PATCH`) & safe delete (`DELETE`) for unreferenced workflows |
| **Execution & Reliability** | `SKIP LOCKED`, leases, heartbeats, crash sweeper, retries/exponential backoff, fan-in joins, cancellation, timeouts, Saga compensation, `Semaphore` worker backpressure | Explicit **Dead-Letter Queue** (`outbox_dead_letters` + retry counters + DLQ replay endpoint + terminal task DLQ view) |
| **Database Entities** | `workflows`, `workflow_steps`, `workflow_edges`, `workers`, `workflow_runs`, `tasks`, `task_dependencies`, `task_attempts`, `execution_events`, `workflow_schedules`, `processed_outbox_events` | Add `users` table + BCrypt credential storage and `outbox_dead_letters` migration (`V6`) |
| **Security & Auth** | Optional `ApiKeyAuthFilter` (constant-time `X-Sutra-Api-Key`, HS256 OIDC JWT verification, RBAC roles, `X-Sutra-Tenant-Id`) | Full **Spring Security** integration (`SecurityFilterChain`), `users` `/api/auth/login` + BCrypt `PasswordEncoder`, and **HTTP Rate Limiting** (`429 Too Many Requests`) |
| **API Engineering** | RFC 9457 `ProblemDetail` global handler, Bean Validation, OpenAPI/Swagger, `status`/`workflowId`/`tenantId` filtering | True **cursor/offset pagination** (`PagedResponse<T>`) and **`/api/v1/...` API versioning** |
| **Messaging & Cache Integration** | `KafkaOutboxPublisher` (mock unit tested), `RedisWorkflowDefinitionCache` (mock unit tested), `JdbcIdempotentEventConsumer` (mock unit tested) | End-to-end **Testcontainers Kafka & Redis integration tests** + live Kafka consumer wiring `JdbcIdempotentEventConsumer` |
| **Observability & Load Testing** | Prometheus + Grafana, W3C `traceparent` + MDC worker propagation, `CorrelationIdFilter`, `benchmarks/k6/order-workflow-load.js` | Native **OpenTelemetry SDK / OTLP export** (`micrometer-tracing-bridge-otel`) and recorded **`k6` latency/throughput benchmarks** (`RPS`, `avg`, `p95`, `p99`) |

---

## 4. Implementation Strategy & Incremental Milestones

To preserve all verified behavior (`101` unit/WebMvc/ArchUnit tests + Testcontainers PostgreSQL ITs) without speculative rewrites:

1. **Milestone A — Schema `V6`, Dead-Letter Queues & Pagination/Versioning (`/api/v1`)**
   - Add `V6__users_and_outbox_dlq.sql` (`users`, `outbox_dead_letters`, `execution_events.retry_count` / `last_error` / `DEAD_LETTERED`).
   - Update `OutboxRelayServiceImpl` to move persistently failing events to DLQ after bounded retries and expose `GET /api/outbox/dead-letters` + `POST /api/outbox/dead-letters/{eventId}/replay`.
   - Add workflow metadata `PATCH`/`DELETE`, `PagedResponse<T>` (`page`, `size`, `totalElements`, `hasNext`), and `/api/v1` versioned route aliases while preserving backwards-compatible `/api/...` routes for existing clients & `sutra-ui`.
2. **Milestone B — Production Spring Security, User Auth & Token-Bucket Rate Limiting**
   - Wire Spring Security (`spring-boot-starter-security`) with BCrypt `PasswordEncoder`, `UserService`, and `POST /api/v1/auth/login` issuing signed HS256 JWTs alongside `X-Sutra-Api-Key` automation support.
   - Add configurable per-tenant/IP token-bucket rate-limiting filter (`429 Too Many Requests` + `X-RateLimit-Remaining` / `Retry-After`).
3. **Milestone C — Real Kafka Consumer, Testcontainers Kafka/Redis Verification & Java 25**
   - Add `@KafkaListener` / `OutboxKafkaConsumer` using `IdempotentEventConsumer` cleanly under `@ConditionalOnProperty`.
   - Add Testcontainers `KafkaContainer` and Redis container integration tests verifying real serialization, idempotent replay suppression, and cache eviction.
   - Upgrade Maven `<java.version>25</java.version>`, `.github/workflows/ci.yml` (`java-version: "25"`), and `Dockerfile` base images to Eclipse Temurin 25.
4. **Milestone D — OpenTelemetry OTLP Export & Measured `k6` Benchmarks**
   - Enable Micrometer OpenTelemetry tracing bridge (`management.tracing` + optional OTLP endpoint) across API & worker spans.
   - Execute `k6` (`order-workflow-load.js`) against fullstack Compose and record empirical `RPS`, `avg`, `p95`, `p99`, and concurrent worker throughput numbers in documentation.
