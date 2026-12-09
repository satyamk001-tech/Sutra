# SUTRA — Application Security Assessment & STRIDE Threat Model

> **Assessment Scope:** Full repository static & configuration audit of `sutra-contracts`, `sutra-core`, `sutra-api`, `sutra-worker`, `sutra-ui`, `deploy/k8s`, `compose.yaml`, `Dockerfile`, and `.github/workflows/ci.yml`.
> **Status:** Post-Sprint 3 Hardening Complete — Findings 1–6 **REMEDIATED** across application security, container/Kubernetes hardening, database least-privilege preparation, and supply-chain CI scanning.

---

## 1. Executive Summary

SUTRA exhibits solid foundational engineering controls in several critical subsystems: parameterized JDBC/JPA queries (mitigating SQL injection), constant-time API key comparison (`MessageDigest.isEqual`) + HS256 JWT verification in `ApiKeyAuthFilter`, `followRedirects(Redirect.NEVER)` + loopback/site-local checks in outbound webhook dispatch, and non-root container execution in `sutra-api` and `sutra-worker`.

However, **three High-severity** and **four Medium/Low-severity** security gaps currently prevent production deployment without hardening:
1. **Fail-open security & self-asserted `X-Sutra-Role` privilege escalation** when using API key authentication.
2. **Cross-tenant Broken Object Level Authorization (BOLA / IDOR)** on run, task, event, SSE stream, and schedule endpoints (`tenant_id` is stored on `workflow_runs` but not enforced in object lookups or mutations).
3. **SSRF DNS-rebinding (TOCTOU), IPv6 ULA (`fc00::/7`), and unbounded response buffering** in `HttpWebhookTaskHandler` / `WebhookOutboxPublisher`.
4. **Unrestricted resource consumption & public operational endpoints** (no rate limiter, unauthenticated `/actuator/prometheus` and `/v3/api-docs`, root `nginx` container without security headers, unpinned CI actions, and shared DB super-role).

---

## 2. System Architecture & Trust Boundaries

| Boundary | Components Crossing Boundary | Assets Exposed |
| :--- | :--- | :--- |
| **B1: Internet / Browser -> `sutra-ui` (nginx) -> `sutra-api`** | HTTP JSON, SSE (`text/event-stream`), Swagger UI, Actuator | Workflow definitions, run payloads, task outputs, JWT/API keys, Prometheus metrics |
| **B2: `sutra-api` / `sutra-worker` -> PostgreSQL 18** | JDBC over TCP (`5432`) | All workflow metadata, tenant run/task state, leases, execution audit log |
| **B3: `sutra-api` -> Redis & Kafka** | RESP (`6379`), Kafka wire (`9092`) | Cached DAG definitions, outbox domain event envelopes |
| **B4: `sutra-worker` -> External Targets (`http.webhook`)** | Outbound HTTP/HTTPS | Internal VPC services, cloud instance metadata (`169.254.169.254`), partner webhooks |
| **B5: GitHub Repo -> CI/CD -> Container Runtime** | GitHub Actions, Docker images, Kubernetes YAML | Build artifacts, CI tokens, deployment secrets |

---

## 3. Attack Surface Analysis

1. **Control-Plane HTTP API (`/api/**`, `/swagger-ui.html`, `/v3/api-docs`, `/actuator/**`)**: Handles workflow CRUD/archiving, run creation (`inputPayload`), task retries, Saga compensation, schedule crons, outbox relay, and SSE streams.
2. **Task Handler Execution (`sutra-worker`)**: Processes untrusted JSON `input_payload` in `http.webhook` (`url`, `method`, `headers`, `body`, `timeoutMs`) and `delay.wait`.
3. **Container & Orchestration Layer**: `compose.yaml`, `deploy/k8s/*.yaml`, `sutra-ui/nginx.conf`, and `sutra-ui/Dockerfile`.
4. **CI/CD Supply Chain**: `.github/workflows/ci.yml`.

---

## 4. STRIDE Threat Model

| STRIDE Category | Threat Scenario | Existing Mitigation | Gap / Residual Exposure |
| :--- | :--- | :--- | :--- |
| **S — Spoofing** | Attacker spoofs `X-Sutra-Tenant-Id` or `X-Sutra-Role: ADMIN` | HS256 JWT validates `tenant_id` & `role` when using JWT | Static API key path trusts client-supplied `X-Sutra-Role` & `X-Sutra-Tenant-Id` (`ApiKeyAuthFilter.java:129`) |
| **T — Tampering** | Malicious worker tampers with completed task outside lease | Monotonic `fencing_token` + `StaleLeaseException` | Workers share full DB credentials with API; no signed worker token attestation |
| **R — Repudiation** | Operator triggers destructive cancel/archive/relay without attribution | Append-only `execution_events` + `CorrelationIdFilter` MDC | Actor identity (`sub` / user ID) is not persisted into `execution_events` |
| **I — Information Disclosure** | Cross-tenant IDOR reads another tenant's run/output; SSRF reads metadata; Prometheus leaks internals | Loopback IP block in `HttpWebhookTaskHandler`; non-secret `ProblemDetail` handlers | No `tenant_id` check on `GET /api/runs/{runId}` (IDOR); `/actuator/prometheus` bypasses `ApiKeyAuthFilter`; SSRF omits IPv6 ULA & TOCTOU DNS pinning |
| **D — Denial of Service** | Flood of `POST /api/workflows/{id}/runs`; oversized webhook response OOM; deep workflow JSON | Worker `Semaphore` backpressure; Hikari `statement_timeout=15s`; `workflow_steps` bounded per request | No HTTP rate limiter (`429`); `HttpWebhookTaskHandler` calls `BodyHandlers.ofString()` without max response byte cap |
| **E — Elevation of Privilege** | `VIEWER` sends `X-Sutra-Role: ADMIN` header; root `nginx` container compromise | Optional RBAC (`sutra.security.rbac-enabled`); non-root `sutra` user in API/Worker images | Client-controlled `X-Sutra-Role` header overrides least privilege on API-key auth; `sutra-ui` container runs as `root` on port 80 |

---

## 5. Verified Vulnerability Findings

### Finding 1 — [HIGH] Client-Controlled Privilege Escalation via `X-Sutra-Role` Header & Fail-Open Defaults
- **Location:** [ApiKeyAuthFilter.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-api/src/main/java/com/sutra/api/web/ApiKeyAuthFilter.java#L125-L133), [application.yml](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-api/src/main/resources/application.yml#L68-L71), [configmap-secret.yaml](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/deploy/k8s/configmap-secret.yaml#L12-L23)
- **What is wrong:** When `sutra.security.enabled=true` and `rbac-enabled=true`, callers authenticating with the shared `X-Sutra-Api-Key` have their RBAC role read directly from the unverified `X-Sutra-Role` HTTP request header (`parseRole(request.getHeader(ROLE_HEADER))`). Furthermore, `sutra.security.enabled` defaults to `false` in `application.yml` and Kubernetes `sutra-config`.
- **Why it is dangerous / Impact:** A `VIEWER` or automated CI script holding an API key can self-escalate to `ADMIN` on any request by sending `X-Sutra-Role: ADMIN`, allowing workflow creation/archiving across the control plane.
- **Remediation:** Bind roles server-side (per-user DB roles via Spring Security + BCrypt + signed JWTs, or per-key server-configured role mapping) rather than trusting `X-Sutra-Role`; enforce `sutra.security.enabled=true` in production overlays and reject placeholder secrets on startup.
- **Verification:** WebMvc / Spring Security integration test verifying `X-Sutra-Role: ADMIN` header cannot elevate a `VIEWER` token or key (`403 Forbidden`).

---

### Finding 2 — [HIGH] Cross-Tenant Broken Object Level Authorization (BOLA / IDOR)
- **Location:** [WorkflowRunController.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-api/src/main/java/com/sutra/api/run/WorkflowRunController.java#L101-L148), [WorkflowRunServiceImpl.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-core/src/main/java/com/sutra/core/taskengine/internal/WorkflowRunServiceImpl.java#L118-L165), [ScheduleController.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-api/src/main/java/com/sutra/api/scheduler/ScheduleController.java#L54-L70)
- **What is wrong:** `workflow_runs` persists `tenant_id`, and `ApiKeyAuthFilter` extracts `tenant_id` from verified JWTs into `TenantAndTraceContext`, **yet** single-resource read and mutation paths (`getRun`, `listTasksForRun`, `listEventsForRun`, `manualRetryTask`, `cancelRun`, `compensateRun`) query strictly by primary UUID (`runId` / `taskId`) without validating ownership against the authenticated caller's `tenantId`. Also, `TenantAndTraceFilter` executes *before* `ApiKeyAuthFilter` and accepts arbitrary `X-Sutra-Tenant-Id` headers even when API key auth is active.
- **Why it is dangerous / Impact:** Authenticated Tenant A can read, retry, cancel, or trigger Saga compensations on Tenant B's workflow runs by guessing or observing UUIDs, violating multi-tenant confidentiality and integrity (OWASP API1:2023).
- **Remediation:** Enforce tenant ownership checks inside `WorkflowRunService` / `JdbcWorkflowRunDao` whenever multi-tenant scoping is active, ignore caller-supplied `X-Sutra-Tenant-Id` overrides when an authenticated principal binds `tenant_id`, and scope `/api/runs` queries to the authenticated tenant unless the caller holds platform `ADMIN`.
- **Verification:** Integration test asserting Tenant A receives `404`/`403` when accessing or cancelling Tenant B's `runId`.

---

### Finding 3 — [HIGH] Outbound Webhook SSRF DNS-Rebinding (TOCTOU), IPv6 ULA Bypass & Heap Exhaustion
- **Location:** [HttpWebhookTaskHandler.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-worker/src/main/java/com/sutra/worker/handlers/HttpWebhookTaskHandler.java#L97-L165), [WebhookOutboxPublisher.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-api/src/main/java/com/sutra/api/outbox/WebhookOutboxPublisher.java#L106-L137)
- **What is wrong:**
  1. `parseAndValidateUri` calls `InetAddress.getAllByName(host)` *before* handing the `URI` back to `java.net.http.HttpClient`, which performs an independent DNS lookup (TOCTOU DNS-rebinding window).
  2. IPv6 Unique Local Addresses (`fc00::/7`, e.g., `fd00::/8`) and IPv4 Carrier-Grade NAT (`100.64.0.0/10`) / CGNAT / documentation blocks are not explicitly rejected.
  3. `HttpWebhookTaskHandler` uses `HttpResponse.BodyHandlers.ofString()`, buffering arbitrarily large external responses in JVM memory before calling `truncate(response.body())`.
- **Why it is dangerous / Impact:** Malicious workflow inputs could exploit DNS rebinding or IPv6 ULA internal routing to probe cluster services, or return a 500 MB payload to crash `sutra-worker` with `OutOfMemoryError`.
- **Remediation:** Validate every resolved `InetAddress` including explicit IPv6 ULA (`fc00::/7`) & CGNAT (`100.64.0.0/10`) CIDR checks, connect via a pinned resolved IP or custom socket/DNS resolver (while preserving TLS SNI / `Host` checks cleanly), and bound response reading using `InputStream` capped at e.g. `64 KiB`.
- **Verification:** Unit tests rejecting `fd00::1`, `100.64.0.1`, `169.254.169.254`, `127.0.0.1`, and oversized streaming responses.

---

### Finding 4 — [MEDIUM] Missing Rate Limiting & Unauthenticated Actuator / OpenAPI Exposure
- **Location:** [ApiKeyAuthFilter.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-api/src/main/java/com/sutra/api/web/ApiKeyAuthFilter.java#L75-L83), [nginx.conf](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-ui/nginx.conf#L24-L38)
- **What is wrong:** `ApiKeyAuthFilter.shouldNotFilter` skips any URI not starting with `/api/`, leaving `/actuator/prometheus`, `/v3/api-docs`, and `/swagger-ui.html` unauthenticated even when `sutra.security.enabled=true`, and `nginx.conf` proxies `/actuator/` publicly on port 80. Additionally, no per-client/per-tenant rate limiter exists on write/trigger routes (`POST /api/workflows/*/runs`, `POST /api/outbox/relay`).
- **Why it is dangerous / Impact:** Allows API enumeration via OpenAPI/metrics scraping and unbounded database/worker saturation via run creation bursts (OWASP API4:2023).
- **Remediation:** Protect `/actuator/prometheus` and `/v3/api-docs` under authenticated `ADMIN` (keeping `/actuator/health` probes open for Kubernetes), implement a bounded token-bucket `RateLimitFilter` returning `429 Too Many Requests` + `Retry-After`, and set `server.tomcat.max-http-form-post-size` / explicit Jackson payload limits.
- **Verification:** WebMvc tests confirming `401` on `/actuator/prometheus` when secured and `429` after exceeding burst rate quota.

---

### Finding 5 — [MEDIUM] Root `sutra-ui` Container, Missing HTTP Security Headers & Unpinned CI Actions
- **Location:** [sutra-ui/Dockerfile](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-ui/Dockerfile#L12-L16), [nginx.conf](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-ui/nginx.conf#L1-L43), [ci.yml](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/.github/workflows/ci.yml#L1-L74), [SutraApiExceptionHandler.java](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/sutra-api/src/main/java/com/sutra/api/web/SutraApiExceptionHandler.java#L1-L155)
- **What is wrong:** `sutra-ui/Dockerfile` runs `nginx` as `root` on port 80 without `X-Content-Type-Options`, `X-Frame-Options`, `Content-Security-Policy`, or `server_tokens off`. GitHub Actions `ci.yml` omits `permissions: contents: read`, uses mutable `@v6`/`@v7` tags, and runs no secret/dependency/container scanner (`gitleaks`, `trivy`). `SutraApiExceptionHandler` lacks an explicit generic `Exception` fallback sanitizing unexpected internal errors.
- **Remediation:** Run `nginxinc/nginx-unprivileged:1.27-alpine` (non-root UID 101, port 8080) or `USER nginx` on unprivileged port, add security headers to `nginx.conf`, add read-only FS / `cap_drop: ALL` in `compose.yaml`/`deploy/k8s`, lock CI workflow `permissions`, integrate `gitleaks` + `trivy` CI steps, and add a sanitized `@ExceptionHandler(Exception.class)` in `SutraApiExceptionHandler`.

---

### Finding 6 — [LOW] Shared High-Privilege DB Role & Unauthenticated Internal Services in Default Compose
- **Location:** [compose.yaml](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/compose.yaml#L25-L47), [configmap-secret.yaml](file:///c:/Users/krsat/OneDrive/Desktop/Sutra/deploy/k8s/configmap-secret.yaml#L8-L23)
- **What is wrong:** Both Flyway (`sutra-api`) and runtime query/worker (`sutra-worker`) authenticate to PostgreSQL as the schema-owner `sutra` user rather than separating DDL migrator vs least-privilege DML application roles; local dev `compose.yaml` services (Redis/Redpanda) start without ACL passwords when optional profiles are activated.
- **Remediation:** Add `V*` SQL/docs bootstrap creating least-privilege `sutra_app` / `sutra_worker` DML roles, document TLS + SASL (`SCRAM-SHA-512`) Kafka & Redis AUTH/TLS production configuration, and inject runtime secrets via external secret stores instead of committed YAML literals.

---

## 6. Security Remediation Status & Roadmap

### Completed Hardening (Sprint 1 & Sprint 2)
- **Finding 1 (`[HIGH]`) — REMEDIATED:** Removed client-supplied `X-Sutra-Role` spoofing on API-key auth (`ApiKeyAuthFilter` binds roles strictly from `sutra.security.api-key-role` or server-verified HS256 JWT `role` claims); integrated Spring Security stateless `SecurityFilterChain`, `BCryptPasswordEncoder(12)`, Flyway `V6__users_tokens_and_dlq.sql` (`users`, `refresh_tokens`), `/api/v1/auth/{register,login,refresh,logout}`, 5-attempt temporary lockout (`423`), refresh-token rotation + reuse revocation across all user sessions, dual-key JWT rotation (`sutra.security.oidc.previous-hmac-secret`), and removed role override selector from `sutra-ui`.
- **Finding 2 (`[HIGH]`) — REMEDIATED:** Enforced cross-tenant ownership isolation (`*ForTenant` in `WorkflowRunService` and `ScheduleService`, scoping list/get/tasks/events/stream/retry/cancel/compensate/schedule operations to the verified caller `tenantId`).
- **Finding 3 (`[HIGH]`) — REMEDIATED:** Implemented `OutboundUrlValidator` blocking loopback, private RFC1918, link-local (`169.254.0.0/16`), IPv6 ULA (`fc00::/7`), and CGNAT (`100.64.0.0/10`) targets, DNS-pinned IP validation, and `64 KiB` bounded response streaming in `HttpWebhookTaskHandler`.
- **Finding 4 (`[MEDIUM]`) — REMEDIATED:** Protected `/actuator/prometheus`, `/v3/api-docs/**`, and `/swagger-ui/**` behind `ADMIN` authentication when `sutra.security.enabled=true` (keeping `/actuator/health/**` open for probes); added bounded LRU per-`(tenantId, remoteAddr)` token-bucket `RateLimitFilter` (`429 Too Many Requests`, `Retry-After`, `X-RateLimit-Remaining`), Tomcat request size limits (`1MB`), and sanitized `500` catch-all `ProblemDetail` (`urn:sutra:problem:internal-error`) in `SutraApiExceptionHandler`.

### Completed Hardening (Sprint 3 — Infrastructure, Containers & CI/CD)
- **Finding 5 (`[MEDIUM]`) — REMEDIATED:** Switched `sutra-ui` to unprivileged non-root `nginxinc/nginx-unprivileged:1.27-alpine` (UID/GID `101`, port `8080`), added `server_tokens off`, `client_max_body_size 1m`, strict security headers (`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy`, `Permissions-Policy`, `Content-Security-Policy`), and restricted `/actuator/` edge proxying to `/actuator/health`. Hardened `Dockerfile`, `compose.yaml` (`cap_drop: [ALL]`, `no-new-privileges:true`, `read_only: true`, localhost port binding for stateful/monitoring backends), `deploy/k8s/*.yaml` (`runAsNonRoot: true`, `allowPrivilegeEscalation: false`, `readOnlyRootFilesystem: true`, `capabilities.drop: ["ALL"]`, out-of-band `sutra-secrets` provisioning), and added fail-closed `SecurityStartupValidator` rejecting weak/placeholder/missing credentials when `sutra.security.enabled=true`.
- **Finding 6 (`[LOW]`) — REMEDIATED:** Locked `.github/workflows/ci.yml` to `permissions: contents: read`, pinned GitHub Actions to verified commit SHAs, and added automated `Gitleaks` secret-history scanning + `Trivy` filesystem vulnerability scanning. Configured Redis `--requirepass` in `compose.yaml` and added Flyway `V7__least_privilege_roles_and_indexes.sql` plus `deploy/postgres/init-least-privilege-roles.sql` separating DDL migrator vs DML runtime database roles.
