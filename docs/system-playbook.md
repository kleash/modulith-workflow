# System Playbook – Modulith Workflow Platform

## 1. Executive Summary
Platform to orchestrate three file-driven workflows using Spring Boot Modulith with code-based stage orchestrators (no BPMN engine), SFTP (push/pull), S3-compatible storage (MinIO), Kafka, and MySQL. Provides monitoring UI (Angular), alerts, and observability. All external interactions are via adapters with retries, idempotency, and correlation IDs. Local dev with Docker Compose and helper scripts.

## 2. Feature List (with Acceptance Criteria)
- Workflow 1: SDW ➜ SFTP ➜ S3 ➜ Transform ➜ Fide SFTP  
  - Accept file via configured push/pull SFTP before configurable 08:00 SLA. Missing by SLA raises alert.  
  - File stored in S3 and checksum-validated; transformed file delivered to Fide SFTP; status visible in UI/API.  
  - Idempotent: duplicate file name+checksum ignored; retries with backoff logged; stage status stored on `file_receipt`.
- Workflow 2: MX ➜ SFTP ➜ Parse ➜ DB + S3  
  - Receive MX trade-type file (push/pull configurable); parse to trade types table; raw file archived in S3 with record counts.  
  - Parsing failures generate alert; partial failures recorded per record; UI shows parse status and processed/failed counts; `/api/workflows/status` surfaces processed/failed totals.  
  - Idempotent on fileId/checksum; duplicate types upserted safely; receipt updated once parsed and archived in S3.
- Workflow 3: Fide file ➜ validate vs MX ➜ SDW enrichment over Kafka ➜ send trades to Murex over Kafka ➜ async acks ➜ batch export to Fide via SFTP  
  - Dynamically scheduled polling for Fide SFTP; per-file receipts tracked and archived to S3.  
  - Trades requiring missing types trigger SDW request/enrichment (HTTP POST to SDW mock); failures alert; success enriches and forwards to MX Kafka with DLQ fallback.  
  - MX acks via Kafka response topic with correlationId; ack coordinator finalizes when all acks received (timeout + alert) then calls Fide HTTP API; statuses visible per trade/file.
- Monitoring & Alerts  
  - Dashboard lists workflow instances, inbox/outbox files, trade lifecycle (filters), alert list with severity; per-workflow summaries with processed/failed/ACK counters.  
  - Alert persisted in DB, optional webhook/email integration stub.  
  - Health endpoints and metrics exposed; correlation IDs propagated.
- Operational recovery & resiliency (design defined, implementation pending)  
  - Manual retry/replay/resume per stage with idempotent attempts, artifact download across stages, manual ACK/response injection, repair/patch workflows, pause/resume/force-complete controls with RBAC and audit.  
  - See `docs/ops/resiliency-and-manual-recovery.md` for the failure surface map, API contracts, data model additions, runbooks, and milestone plan.
- Security  
  - LDAP-backed auth, JWT for APIs; per-module method security; audit trail of actions.  
  - Configurable roles: ops, viewer, admin.

## 3. Architecture
### Modulith Modules (clean architecture per module: domain → application → adapters)
- `platform`: configuration, security (JWT+LDAP), observability (logging, metrics, correlation), error taxonomy, audit.
- `sftp`: SFTP client/server adapters, push/pull mode handlers, folder conventions, checksum calculator.
- `storage`: S3/MinIO adapter, bucket management, object metadata, presigned URLs (if needed).
- `kafka-messaging`: Kafka producer/consumer adapters, topic config, DLQ handling.
- `trade`: domain for trade types and trades, repositories, services, validation.
- `alerts`: alert domain, persistence, notifier ports (email/webhook stub), SLA evaluator.
- `workflows`: orchestrations for W1/W2/W3, mappers, transformers, SLA timers, idempotency keys. Each workflow is isolated in its own subpackage (`workflows.w1`, `workflows.w2`, `workflows.w3`) including its own ops controller and recovery logic to avoid cross-workflow coupling.
- `api`: REST controllers (monitoring, admin, acknowledgments), DTOs, exception handlers, OpenAPI config.
- `ui`: Angular app (separate `frontend/`).

### Dependency Rules
- `platform` is foundational; others may depend on it.  
- `workflows` depends on `sftp`, `storage`, `kafka-messaging`, `trade`, `alerts`.  
- `api` depends on `workflows`, `alerts`, `trade`.  
- `ui` consumes `api` only.  
- Cross-module calls only through interfaces (ports) defined in the callee’s application layer.

### Runtime Components
- Spring Boot Modulith app with code-based stage orchestrators (no external workflow engine).  
- MySQL via Flyway migrations.  
- Kafka (with response topic and DLQ).  
- MinIO for S3-compatible storage.  
- SFTP ingress (OpenSSH container) + SFTP client adapter. Push mode uses ingress container mapped to watched folder; pull mode uses scheduler + client.  
- Mock services: SDW mock API, Fide mock API, MX mock ack consumer, LDAP.  
- Angular frontend served separately (ng serve) in dev; static build served by Spring in prod.

## 4. Data Model
- `file_receipt` (id, source_system, workflow, file_name, checksum, s3_key, status, received_at, transformed_key, direction, correlation_id, error, records_processed, records_failed) indexes on (source_system, received_at), checksum unique.  
- `trade_type` (id, code unique, description, source, received_at).  
- `trade_record` (id, trade_id unique, type_code fk, payload json, status, status_message, file_id fk, sent_at, acked_at, mx_correlation_id).  
- `alert` (id, type, severity, message, context json, created_at, resolved_at, status).  
- `audit_event` (id, actor, action, target_type, target_id, metadata json, created_at).
- Flyway migrations in `src/main/resources/db/migration`; ERD kept in docs with Mermaid; versioned schema, zero-downtime friendly (add columns, backfill, remove).
- Planned additions (not yet implemented) for manual recovery: attempt-aware workflow instance state, artifact index, manual action audit with approvals, retry job queue, ack overrides, and repair patch history as defined in `docs/ops/resiliency-and-manual-recovery.md`.

ERD:
```mermaid
erDiagram
    FILE_RECEIPT ||--o{ TRADE_RECORD : contains
    FILE_RECEIPT {
        bigint id PK
        string source_system
        string workflow
        string file_name
        string checksum
        string s3_key
        string status
        datetime received_at
        string transformed_key
        string direction
        string correlation_id
        int records_processed
        int records_failed
    }
    TRADE_RECORD {
        bigint id PK
        string trade_id
        string type_code FK
        string status
        text payload
        bigint file_id FK
        datetime sent_at
        datetime acked_at
        string mx_correlation_id
        string status_message
    }
    TRADE_TYPE {
        bigint id PK
        string code
        string description
        string source
        datetime received_at
    }
    ALERT {
        bigint id PK
        string type
        string severity
        string status
        string correlation_id
        datetime created_at
    }
```

## 5. Workflow Definitions (Stage Orchestration)
- **Workflow 1**: Scheduled poll (or push folder scan) detects inbound SDW file → ingest + store raw to S3 → SLA check in poll stage raises alert if none by configured time → transform → send to Fide SFTP with retries. Idempotent via checksum/status guards on `file_receipt`.
- **Workflow 2**: Poll/push detection → ingest + archive raw → parse file into trade types with processed/failed counts → alert on parse failure or partials; idempotent on checksum + status.
- **Workflow 3**: Poll Fide SFTP → ingest + archive → parse trades, request missing types from SDW via Kafka (bulk or per-type) → create `TradeRecord`s idempotently → send ready trades to Murex Kafka with retry/DLQ → Kafka ack listener updates trades (bulk/single) and timeouts handled by coordinator → batch/export ACKed trades to Fide outbound SFTP with cutoff allowing partial export; idempotent per trade/file.
- Retries: exponential backoff (Spring Retry) with max attempts; DLQ on Kafka; send/store stages are retried; alerts emitted on exhaust/timeout.
- SLA guard: Workflow1 poller emits CRITICAL alert if no SDW file by SLA. Workflow3 ack coordinator raises WARNING on ack timeout and marks pending trades failed.

## 6. Interfaces
- **REST (OpenAPI exposed via springdoc)**  
  - `GET /api/workflows` list workflow file receipts with status, filters.  
  - `GET /api/workflows/status` aggregated counts per workflow (completed, pending, failed, records processed/failed).  
  - `GET /api/workflows/{id}` file receipt details including status, counts, correlationId.  
  - `GET /api/files/inbox` and `/api/files/outbox` with pagination.  
  - `GET /api/trades` (filters by status/fileId) and `/api/trades/{id}` trade lifecycle view.  
  - `POST /api/fide/ack` (internal callback to simulate Fide ack receipt in demo).  
  - `POST /api/alerts/{id}/resolve` resolve alert.  
  - `GET /api/alerts` list alerts.  
  - Standard error model: `{timestamp, traceId, errorCode, message, details}`.
  - Planned per-workflow ops controllers: `/ops/workflow1/**`, `/ops/workflow2/**`, `/ops/workflow3/**` with stage-specific retry/repair/ack/export endpoints (see `docs/ops/resiliency-and-manual-recovery.md`). These controllers live alongside each workflow in dedicated subpackages to allow workflow-specific logic and guardrails.
- **Kafka**  
  - `mx.trades.v1` (outgoing trades to MX) schema `{tradeId, typeCode, payload, fileId, correlationId, version}`.  
  - `mx.trades.ack.v1` (acks from MX) schema `{correlationId, status, message, version}`; correlationId ties to tradeId.  
  - DLQ: `mx.trades.dlq.v1` with original payload + error. Versioning rule: additive changes only; bump `version` on breaking changes; retain compatibility.
- **SFTP conventions**  
  - Push: external systems drop files into container-mounted `/sftp/inbound/{source}/`; app watches and triggers workflow with fileId=filename+checksum.  
  - Pull: scheduler polls remote SFTP per workflow config (host/user/key/path/cron).  
  - Outbound to Fide: write to `/sftp/outbound/fide/`. Filenames carry `workflow-{date}-{seq}.dat`.  
  - Checksum (SHA-256) stored for idempotency; partial files ignored until lock released (temp extension `.part`).
- **Fide API**  
  - `POST {fideBaseUrl}/api/ack` payload `{fileId, tradeAcks:[{tradeId,status,message}]}` with JWT auth.
- **SDW API mock**  
  - `POST /api/trade-types/bulk` request missing types; responds with success/failure. Base URL configurable via `sdw.base-url`; `noop://...` skips external call for tests/demo.

## 7. Sequence Diagrams (Mermaid)
### Workflow 1 Backend
```mermaid
sequenceDiagram
    participant SDW
    participant SFTPIngress
    participant App as Modulith
    participant MinIO
    participant FideSFTP
    SDW->>SFTPIngress: Push file (or App polls)
    SFTPIngress->>App: New file event
    App->>MinIO: PutObject(raw)
    App->>App: Transform
    App->>FideSFTP: Send transformed file
    App-->>App: Update status / metrics
```

### Workflow 2 Backend
```mermaid
sequenceDiagram
    participant MX
    participant SFTPIngress
    participant App
    participant MinIO
    participant DB
    MX->>SFTPIngress: Trade type file
    SFTPIngress->>App: Trigger workflow
    App->>MinIO: PutObject(raw)
    App->>App: Parse & validate
    App->>DB: Upsert trade types
    App-->>App: Status + alert on error
```

### Workflow 3 Backend (async)
```mermaid
sequenceDiagram
    participant Scheduler
    participant FideSFTP as Fide SFTP (in)
    participant App
    participant MinIO
    participant SDW as SDW/SDWT Kafka
    participant Murex as Murex Kafka
    participant FideOut as Fide SFTP (out)
    Scheduler->>App: Trigger poll
    App->>FideSFTP: Fetch file
    App->>MinIO: Store raw
    App->>App: Parse trades + create TradeRecords
    App->>SDW: Kafka type requests (missing types)
    SDW-->>App: Kafka type responses (bulk/single)
    App->>Murex: Kafka trades (ready types)
    Murex-->>App: Kafka acks (bulk/single)
    App->>FideOut: Export ACKed trades as file (cutoff allows partial)
    App-->>App: Update statuses/alerts
```

### Frontend ↔ Backend (Monitoring)
```mermaid
sequenceDiagram
    participant Browser
    participant API
    Browser->>API: GET /api/workflows
    API-->>Browser: Workflow list
    Browser->>API: GET /api/files/inbox?status=...
    API-->>Browser: File statuses
    Browser->>API: GET /api/trades/{id}
    API-->>Browser: Trade lifecycle
    Browser->>API: GET /api/alerts
    API-->>Browser: Alerts data
```

## 8. Observability
- Structured JSON logs with `traceId`/`correlationId` MDC; propagated via HTTP headers (`X-Correlation-Id`) and Kafka headers with stage context.  
- Metrics: per-workflow counts, latency, SLA breach count, SFTP errors, Kafka retries, SDW failures, queue depth gauges. Exposed via Micrometer/Prometheus.  
- Health checks: `/actuator/health`, `/actuator/metrics`, `/actuator/logfile` secured; readiness includes DB/Kafka/MinIO/SFTP connectivity tests.  
- Audit trail stored in `audit_event` via AOP around API and key service methods.
- Upcoming resiliency metrics and alerts for stuck states, DLQ backlog, ACK timeout rates, and manual recovery activity are specified in `docs/ops/resiliency-and-manual-recovery.md`.

## 9. Security & Config
- LDAP authentication with JWT issued on login; role-based access (admin/ops/viewer).  
- Spring Security method-level guards per module.  
- Config via `application.yml` + env overrides; secrets via env or vault placeholders (not committed).  
- Per-workflow SFTP config (push/pull mode, cron, paths), SLA time, retry policies, Kafka topics, MinIO buckets.  
- CSRF disabled for API; HTTPS termination assumed via reverse proxy in prod.

## 10. Testing Strategy
- Unit tests per module (services, mappers).  
- Integration tests with Testcontainers for Kafka/MinIO/SFTP (atmoz/sftp) verifying W2 parsing/archival and W3 send/ack loop (acks over Kafka).  
- Contract-style tests for Kafka schemas (JSON schema snapshots).  
- Selenium E2E hitting running app + Angular, covering dashboard visibility, workflow happy paths, alert display.  
- Test data seeded via `scripts/seed.sh`; deterministic demo fixtures.  
- Jacoco gate on `mvn verify` enforces ≥70% instruction coverage; controller/delegate/ingestion and SDW/SFTP client unit tests keep baseline green.
- Additional tests for manual retry/replay/repair/ack flows, RBAC on ops APIs, DLQ re-drive, and artifact download/audit are planned per `docs/ops/resiliency-and-manual-recovery.md`.
- CI pipeline: `./scripts/test.sh` (unit+integration) and `./scripts/test-e2e.sh` (Selenium).

## 11. Ops Scripts & Runbooks
- `scripts/start.sh`: start Docker Compose deps + backend + frontend (dev).  
- `scripts/stop.sh`: stop services.  
- `scripts/reset.sh`: stop, clean volumes, rerun migrations.  
- `scripts/seed.sh`: load sample trade types, users, configs.  
- `scripts/demo.sh`: simulate SDW file arrival, MX trade types, Fide trade file, observe workflow 3 acks and SLA alert scenario (auto Kafka ACKs).  
- Runbook: troubleshoot connectivity (DB/Kafka/MinIO/SFTP), log locations, config overrides, SLA/ack-timeout handling.
- Operational recovery runbooks (manual retries, ACK injection, repair/replay, artifact download) live in `docs/ops/resiliency-and-manual-recovery.md`; scripts `seed.sh`/`demo.sh` will be extended to exercise recovery scenarios.
- Resiliency implementation tracker mapping blueprint items to code/tests/acceptance lives at `docs/ops/implementation-tracker.md` and must be updated as milestones are delivered.

## 12. Contribution Rules
- Any feature/bugfix must update: Feature list, Architecture (if modules change), Data model (ERD + migration), Workflow definitions, Interfaces (API/Kafka), Testing strategy notes, Changelog section in this doc.  
- PR checklist: tests added/updated, docs updated, config samples updated, no secrets, modulith dependency checks passed, format/lint run, stage/routing paths validated.

## 13. Milestone Plan (Execution Steps)
- M1: Project skeleton  
  - [x] Initialize maven Spring Boot modulith project with modules above.  
  - [x] Add baseline tests and stage orchestration skeleton; Spring Security/JWT skeleton.  
  - Acceptance: `mvn clean test` passes with placeholder tests; modulith context loads.
- M2: Infra & local deps  
  - [x] Add Docker Compose for MySQL, Kafka, MinIO, SFTP ingress, LDAP, mocks.  
  - [x] Add scripts start/stop/reset/seed; health endpoints wired.  
  - Acceptance: `./scripts/start.sh` brings up deps; health shows UP.
- M3: Workflow 1 implementation  
  - [x] Stage orchestrator for W1; push/pull SFTP handling; SLA alert; transform + outbound SFTP.  
  - [x] Persistence of file receipt and statuses; alerts on SLA breach/late arrival.  
  - Acceptance: Integration test simulating late arrival triggers alert; on-time flow stores in S3 and sends outbound.
- M4: Workflow 2 implementation  
  - [x] Stage orchestrator for W2; parsing service; DB upsert trade types; S3 archive.  
  - [x] Idempotency on fileId; alerts on parse failure.  
  - Acceptance: Integration test creates trade types; duplicate file ignored.
- M5: Workflow 3 implementation  
  - [x] Stage orchestrator for W3 with dynamic scheduler; SDW enrichment; Kafka send/ack; Fide API ack.  
  - [x] DLQ handling; alert on SDW failure; correlation IDs.  
  - Acceptance: Integration test flows trades through to MX ack and Fide ack; missing types trigger SDW call.
- M6: APIs & UI  
  - [ ] REST controllers + OpenAPI; Angular screens (workflow list, file inbox/outbox, trade view, alerts).  
  - [ ] Auth wired to LDAP/JWT; audit logging.  
  - Acceptance: UI E2E shows statuses and alerts; API spec generated.
- M7: Testing & E2E  
  - [ ] Coverage for adapters/workflows; Selenium regression suite.  
  - [ ] Kafka schema snapshot tests; metrics asserted.  
  - Acceptance: `./scripts/test.sh` and `./scripts/test-e2e.sh` pass.
- M8: Demo & docs completeness  
  - [ ] Implement demo script showcasing all workflows and SLA alert.  
  - [ ] Final doc pass (ERD, sequence diagrams, changelog).  
  - Acceptance: `./scripts/demo.sh` runs end-to-end; docs updated.
- Operational Recovery Milestones (design only, not yet implemented): see `docs/ops/resiliency-and-manual-recovery.md` (M1–M7 covering stage model, archive/replay, artifact APIs, manual ACK, repair/replay, ops UI, and security/tests).

## 14. Change Log
- v0.1: Playbook created; milestones defined; architecture decided (push via ingress container, pull via scheduler; SLA via boundary timer; MX ack via Kafka response topic).
- v0.2: Maven toolchain chosen; backend/frontend/infra scaffolding initiated with scripts and defaults.
- v0.3 (current): Workflow1 services/delegates refactored, SLA watchdog and tests added, test profile/auth defaults, Selenium smoke aligned with permissive test security.
- v0.4: Workflow2 parsing/archival/idempotency shipped with counts and alerts; Workflow3 SDW enrichment + Kafka send/ack + DLQ/timeout with Fide ack; dashboard shows statuses/filters; integration tests for W2/W3 using Testcontainers.
- v0.5: SDW HTTP client with configurable base URL, workflow status summaries API/UI refresh, Jacoco 70% coverage gate with new controller/ingestion/scheduler unit tests, demo script auto-ACKs and MySQL script fixes.
- v0.6: Added operational recovery/resiliency blueprint, failure surface map, API and data model plan in `docs/ops/resiliency-and-manual-recovery.md` (implementation pending).
- v0.7: Added top-level `README.md` with quickstart, workflow summaries, and pointers to canonical docs.
