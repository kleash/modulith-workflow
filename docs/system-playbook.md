# System Playbook – Modulith Workflow Platform

## 1. Executive Summary
Platform to orchestrate three file-driven workflows using Spring Boot Modulith, Activiti BPMN, SFTP (push/pull), S3-compatible storage (MinIO), Kafka, and MySQL. Provides monitoring UI (Angular), alerts, and observability. All external interactions are via adapters with retries, idempotency, and correlation IDs. Local dev with Docker Compose and helper scripts.

## 2. Feature List (with Acceptance Criteria)
- Workflow 1: SDW ➜ SFTP ➜ S3 ➜ Transform ➜ Fide SFTP  
  - Accept file via configured push/pull SFTP before configurable 08:00 SLA. Missing by SLA raises alert.  
  - File stored in S3 and checksum-validated; transformed file delivered to Fide SFTP; status visible in UI/API.  
  - Idempotent: duplicate file name+checksum ignored; retries with backoff logged; Activiti task completion stored.
- Workflow 2: MX ➜ SFTP ➜ Parse ➜ DB + S3  
  - Receive MX trade-type file (push/pull configurable); parse to trade types table; raw file archived in S3 with record counts.  
  - Parsing failures generate alert; partial failures recorded per record; UI shows parse status and processed/failed counts; `/api/workflows/status` surfaces processed/failed totals.  
  - Idempotent on fileId/checksum; duplicate types upserted safely; workflow instance marked complete once parsed and archived in S3.
- Workflow 3: Fide file ➜ validate vs MX ➜ SDW enrichment ➜ send to MX via Kafka ➜ wait ack ➜ ack to Fide API  
  - Dynamically scheduled polling for Fide SFTP; per-file workflow instances tracked and archived to S3.  
  - Trades requiring missing types trigger SDW request/enrichment (HTTP POST to SDW mock); failures alert; success enriches and forwards to MX Kafka with DLQ fallback.  
  - MX acks via Kafka response topic with correlationId; app waits for all acks (timeout + alert) then calls Fide HTTP API; statuses visible per trade/file.
- Monitoring & Alerts  
  - Dashboard lists workflow instances, inbox/outbox files, trade lifecycle (filters), alert list with severity; per-workflow summaries with processed/failed/ACK counters.  
  - Alert persisted in DB, optional webhook/email integration stub.  
  - Health endpoints and metrics exposed; correlation IDs propagated.
- Security  
  - LDAP-backed auth, JWT for APIs; per-module method security; audit trail of actions.  
  - Configurable roles: ops, viewer, admin.

## 3. Architecture
### Modulith Modules (clean architecture per module: domain → application → adapters)
- `platform`: configuration, security (JWT+LDAP), observability (logging, metrics, correlation), error taxonomy, audit.
- `activiti-engine`: Activiti configuration, BPMN deployments, workflow launcher utilities.
- `sftp`: SFTP client/server adapters, push/pull mode handlers, folder conventions, checksum calculator.
- `storage`: S3/MinIO adapter, bucket management, object metadata, presigned URLs (if needed).
- `kafka-messaging`: Kafka producer/consumer adapters, topic config, DLQ handling.
- `trade`: domain for trade types and trades, repositories, services, validation.
- `alerts`: alert domain, persistence, notifier ports (email/webhook stub), SLA evaluator.
- `workflows`: orchestrations for W1/W2/W3, mappers, transformers, SLA timers, idempotency keys.
- `api`: REST controllers (monitoring, admin, acknowledgments), DTOs, exception handlers, OpenAPI config.
- `ui`: Angular app (separate `frontend/`).

### Dependency Rules
- `platform` is foundational; others may depend on it.  
- `activiti-engine` depends on `platform`; `workflows` depends on `activiti-engine`, `sftp`, `storage`, `kafka-messaging`, `trade`, `alerts`.  
- `api` depends on `workflows`, `alerts`, `trade`.  
- `ui` consumes `api` only.  
- Cross-module calls only through interfaces (ports) defined in the callee’s application layer.

### Runtime Components
- Spring Boot Modulith app with Activiti engine.  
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
- `workflow_instance` (id, workflow_name, activiti_instance_id, business_key, status, started_at, completed_at, sla_due_at).  
- `audit_event` (id, actor, action, target_type, target_id, metadata json, created_at).
- Flyway migrations in `src/main/resources/db/migration`; ERD kept in docs with Mermaid; versioned schema, zero-downtime friendly (add columns, backfill, remove).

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
    WORKFLOW_INSTANCE {
        bigint id PK
        string workflow_name
        string activiti_instance_id
        string business_key
        string status
        datetime started_at
        datetime completed_at
    }
```

## 5. Workflow Definitions (Activiti BPMN)
- **Workflow 1**: Start (push/pull trigger) → store to S3 → SLA boundary timer at configurable 08:00; on timer expiry raise alert and mark SLA_BREACHED. Transform task → send to Fide SFTP task with retry + DLQ; end. Correlate by `fileId` + `workflowId`.  
- **Workflow 2**: Start (push/pull) → ensure raw archived to S3 → parse file → upsert trade types with processed/failed counts → mark workflow complete; alerts on parse failure/partial results. Idempotent on `fileId`/checksum. Correlate by `fileId`.  
- **Workflow 3**: Scheduled pull (dynamic cron from config) → fetch file from Fide SFTP → store to S3 → parse trades → request missing types from SDW and upsert placeholders → send all trades to MX Kafka topic `mx.trades.v1` with retry/DLQ and `correlationId=tradeId`. Wait for acks on topic `mx.trades.ack.v1` up to `ack-timeout-seconds`; if all ACK, call Fide API `/api/ack` with aggregated status → end; failed/timeout raises alert and marks workflow failed. Correlate by `tradeId` and `fileId`.
- Retries: exponential backoff (Spring Retry) with max attempts; DLQ on Kafka; Activiti error boundary events trigger alert task. Timers: SLA timer boundary (W1), poll scheduler (W3 pull), SDW wait timer.
- SLA guard: daily watchdog job checks if Workflow1 file has not arrived by SLA time and creates CRITICAL alert; complements boundary timer for in-process files.

## 6. Interfaces
- **REST (OpenAPI exposed via springdoc)**  
  - `GET /api/workflows` list instances with status, filters.  
  - `GET /api/workflows/status` aggregated counts per workflow (completed, pending, failed, records processed/failed).  
  - `GET /api/workflows/{id}` details including tasks, SLA status.  
  - `GET /api/files/inbox` and `/api/files/outbox` with pagination.  
  - `GET /api/trades` (filters by status/fileId) and `/api/trades/{id}` trade lifecycle view.  
  - `POST /api/fide/ack` (internal callback to simulate Fide ack receipt in demo).  
  - `POST /api/alerts/{id}/resolve` resolve alert.  
  - `GET /api/alerts` list alerts.  
  - Standard error model: `{timestamp, traceId, errorCode, message, details}`.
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

### Workflow 3 Backend
```mermaid
sequenceDiagram
    participant Scheduler
    participant FideSFTP
    participant App
    participant MinIO
    participant SDW
    participant Kafka
    Scheduler->>App: Trigger poll
    App->>FideSFTP: Fetch file
    App->>MinIO: Store raw
    App->>App: Parse trades
    App->>SDW: POST /api/trade-types/bulk for missing types
    SDW-->>App: Types (or failure alert/timeout)
    App->>Kafka: Produce trades (mx.trades.v1)
    Kafka-->>App: Ack messages (mx.trades.ack.v1)
    App->>FideSFTP: Ack via API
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
- Structured JSON logs with `traceId`/`correlationId` MDC; propagated via HTTP headers (`X-Correlation-Id`), Kafka headers, and Activiti process variables.  
- Metrics: per-workflow counts, latency, SLA breach count, SFTP errors, Kafka retries, SDW failures, queue depth gauges. Exposed via Micrometer/Prometheus.  
- Health checks: `/actuator/health`, `/actuator/metrics`, `/actuator/logfile` secured; readiness includes DB/Kafka/MinIO/SFTP connectivity tests.  
- Audit trail stored in `audit_event` via AOP around API and key service methods.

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
- CI pipeline: `./scripts/test.sh` (unit+integration) and `./scripts/test-e2e.sh` (Selenium).

## 11. Ops Scripts & Runbooks
- `scripts/start.sh`: start Docker Compose deps + backend + frontend (dev).  
- `scripts/stop.sh`: stop services.  
- `scripts/reset.sh`: stop, clean volumes, rerun migrations.  
- `scripts/seed.sh`: load sample trade types, users, configs.  
- `scripts/demo.sh`: simulate SDW file arrival, MX trade types, Fide trade file, observe workflow 3 acks and SLA alert scenario (auto Kafka ACKs).  
- Runbook: troubleshoot connectivity (DB/Kafka/MinIO/SFTP), common Activiti issues, log locations, config overrides, SLA alert handling.

## 12. Contribution Rules
- Any feature/bugfix must update: Feature list, Architecture (if modules change), Data model (ERD + migration), Workflow definitions, Interfaces (API/Kafka), Testing strategy notes, Changelog section in this doc.  
- PR checklist: tests added/updated, docs updated, config samples updated, no secrets, modulith dependency checks passed, format/lint run, BPMN validated.

## 13. Milestone Plan (Execution Steps)
- M1: Project skeleton  
  - [x] Initialize maven Spring Boot modulith project with modules above.  
  - [x] Add baseline tests and Activiti setup; Spring Security/JWT skeleton.  
  - Acceptance: `mvn clean test` passes with placeholder tests; modulith context loads.
- M2: Infra & local deps  
  - [x] Add Docker Compose for MySQL, Kafka, MinIO, SFTP ingress, LDAP, mocks.  
  - [x] Add scripts start/stop/reset/seed; health endpoints wired.  
  - Acceptance: `./scripts/start.sh` brings up deps; health shows UP.
- M3: Workflow 1 implementation  
  - [x] BPMN for W1; push/pull SFTP handling; SLA timer; transform + outbound SFTP.  
  - [x] Persistence of file receipt and statuses; alerts on SLA breach.  
  - Acceptance: Integration test simulating late arrival triggers alert; on-time flow stores in S3 and sends outbound.
- M4: Workflow 2 implementation  
  - [x] BPMN for W2; parsing service; DB upsert trade types; S3 archive.  
  - [x] Idempotency on fileId; alerts on parse failure.  
  - Acceptance: Integration test creates trade types; duplicate file ignored.
- M5: Workflow 3 implementation  
  - [x] BPMN for W3 with dynamic scheduler; SDW enrichment; Kafka send/ack; Fide API ack.  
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

## 14. Change Log
- v0.1: Playbook created; milestones defined; architecture decided (push via ingress container, pull via scheduler; SLA via boundary timer; MX ack via Kafka response topic).
- v0.2: Maven toolchain chosen; backend/frontend/infra scaffolding initiated with scripts and defaults.
- v0.3 (current): Workflow1 services/delegates refactored, SLA watchdog and tests added, test profile/auth defaults, Selenium smoke aligned with permissive test security.
- v0.4: Workflow2 parsing/archival/idempotency shipped with counts and alerts; Workflow3 SDW enrichment + Kafka send/ack + DLQ/timeout with Fide ack; dashboard shows statuses/filters; integration tests for W2/W3 using Testcontainers.
- v0.5: SDW HTTP client with configurable base URL, workflow status summaries API/UI refresh, Jacoco 70% coverage gate with new controller/ingestion/scheduler unit tests, demo script auto-ACKs and MySQL script fixes.
