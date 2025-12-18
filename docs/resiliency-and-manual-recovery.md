# Operational Recovery & Resiliency

This document defines the resiliency baseline and the manual recovery framework that operations uses to make any stage recoverable (files, Kafka waits, external ACKs, transforms, DB writes, SFTP uploads). All behaviors here are authoritative for design and implementation.

## 1. Current Failure Surface Map (as of today)

### Workflow 1 (SDW ➜ SFTP ➜ S3 ➜ Transform ➜ Fide SFTP)
- Detect/pull inbound: `workflows/orchestration/FilePoller` and `workflows/orchestration/Workflow1StagePoll` (SLA alerting). Remote pull through `sftp/SftpService` ➜ `sftp/SftpClient` (no retry).
- Ingest/dedupe/store: `workflows/service/WorkflowIngestionService.ingestWorkflow1` (checksum dedupe, status `STORED`), storage via `workflows/orchestration/FileStorageStage` (Spring Retry 3 attempts) and `storage/StorageService` (MinIO with local fallback).
- Transform: `workflows/service/Workflow1Service.transform` (writes transformed file, persists `TRANSFORMED`; on exception sets `FAILED`).
- Outbound send: `workflows/orchestration/Workflow1SendStage` (Spring Retry 3 attempts) ➜ `Workflow1Service.sendToFide` (sets `SENT` or `FAILED`); outbound path from `workflow.workflow1.remote`.
- Alerts: SLA breach only (`Workflow1StagePoll` ➜ `alerts/service/AlertService.createAlert`).

### Workflow 2 (MX ➜ SFTP ➜ Parse ➜ DB + S3)
- Detect/pull inbound: `FilePoller` under `workflow.workflow2` config.
- Ingest/dedupe/store: `WorkflowIngestionService.ingestWorkflow2` ➜ `FileStorageStage` (retry) ➜ `StorageService`.
- Parse + upsert types: `workflows/service/Workflow2Service.parseAndUpsert` (counts processed/failed, sets `PARSED` or `FAILED`; no retry); partial parsing raises `WORKFLOW2_PARSE_PARTIAL` alert; fatal parsing raises `WORKFLOW2_PARSE_FAIL`.
- Persistence: `workflows/domain/FileReceipt` stores file stage; `trade/domain/TradeType` table stores parsed rows.

### Workflow 3 (Fide ➜ SFTP ➜ Parse ➜ SDW type requests ➜ Kafka to Murex ➜ wait for ACKs ➜ export via SFTP)
- Detect/pull inbound: `FilePoller` under `workflow.workflow3`.
- Ingest/dedupe/store: `WorkflowIngestionService.ingestWorkflow3` ➜ `FileStorageStage` (retry) ➜ `StorageService`.
- Parse & prepare trades: `workflows/service/Workflow3Service.parseAndPrepare` (sets `TRADES_READY`, records failed count; alerts `WORKFLOW3_PARSE_PARTIAL` or `WORKFLOW3_PROCESS_FAIL` on fatal).
- Missing types: `workflows/service/Workflow3TypeRequestService.requestMissingTypes` (persists `trade_type_request`, uses `kafka/SdwKafkaProducer` with Spring Retry; timeouts handled in `timeoutPendingRequests` with `WORKFLOW3_SDW_TIMEOUT` alert; SDW failure alert `WORKFLOW3_SDW_FAIL`).
- Send to Murex Kafka: `workflows/orchestration/Workflow3SendStage` finds `TradeRecord` with `TYPE_READY`; publishes via `kafka/KafkaAdapter.sendTrade` (Spring Retry, DLQ fallback), marks file `AWAITING_ACKS`. `TradeRecord.status` transitions `TYPE_READY` ➜ `SENT_MUREX`.
- ACK handling: `KafkaAdapter.onAck` ➜ `Workflow3AckCoordinator.handleAck` updates `TradeRecord` to `MUREX_ACKED`/`MUREX_FAILED`, updates file counters. Timeout scanner `Workflow3AckCoordinator.scanPendingAcks` marks `MUREX_FAILED` and file `PARTIAL_EXPORTED` on SLA breach; alerts `WORKFLOW3_ACK_TIMEOUT` or `WORKFLOW3_ACK_FAILED`.
- Export: `workflows/service/Workflow3ExportStage.tryExport` exports ACKed trades once all acked or cutoff reached; locks `file_receipt` row during export to avoid concurrent updates; uploads via `sftp/SftpService.pushFile` (no retry); stores to S3 via `StorageService`; sets file `EXPORTED` or `PARTIAL_EXPORTED`; alerts `WORKFLOW3_EXPORT_FAIL` on failure.

### Persistence model (current)
- Stage state: `workflows/domain/FileReceipt` table (`status`, counts, error, correlationId, version), `trade/domain/TradeRecord` (`status`, `mxCorrelationId`, `exportBatchId`, version), `trade/domain/TradeTypeRequest`.
- Audit: `platform/audit/AuditEvent` table via `platform/audit/AuditAspect` + `@Audited` (limited current coverage).
- Alerts: `alerts/domain/Alert` table via `alerts/service/AlertService`.

### File storage locations (current)
- Inbound folders: `workflow.workflow{1,2,3}.inbound-path` (defaults `data/sftp/inbound/{sdw,mx,fide}`).
- Outbound folders: workflow1 outbound `data/sftp/outbound/fide`; workflow3 export outbound `workflow.workflow3.outbound-path`.
- Archive/S3: `storage/StorageService` writes to MinIO bucket `${MINIO_BUCKET:workflow-files}` under prefixes `workflow{1,2,3}/raw` and `workflow1/transformed`, `workflow3/export`. Local fallback path `data/local-storage/**`.
- Docker Compose SFTP users: `sdw`, `mx`, `fide` with `/upload`; `fide` also has `/export` for workflow3 outbound SFTP.

### APIs and manual surfaces (current)
- Ops recovery APIs: `/ops/workflow1/**`, `/ops/workflow2/**`, `/ops/workflow3/**` (retry/replay/repair/ack/state/backfill) plus artifact list/download per workflow.  
- Cross-cutting ops: `/ops/audit` (OPS_ADMIN) and `/ops/dlq/{topic}` inspect + `/ops/dlq/{topic}/redrive`.  
- Monitoring: `api/WorkflowController`, `api/FileController`, `api/TradeController`, `api/AlertController` (resolve).  
- Fide callback stub: `api/FideAckController`.  
- Ops console UI served at `/` (static HTML) for recovery workflows.

### Alerting & observability (current)
- Alerts persisted via `AlertService`; emit logs. No external paging or metrics-based alert routing.
- Metrics/logging: structured logs with correlationId (see `platform/observability/CorrelationIdFilter`); Micrometer exposed, but no ops-specific stuck-stage metrics yet.
- Manual recovery actions recorded in `manual_action_audit`; searchable via `/ops/audit` and linked to `fileId`/`correlationId`.

## 2.1 Resiliency Catalog (implemented)

For each stage, list failure modes, detection, automated mitigation, manual recovery, idempotency, and operator steps. Applies to push/pull SFTP, Kafka, and async waits.

### Workflow 1 (SDW ➜ Fide)
- Stage: Receive + Archive  
  - Failure modes: SFTP unreachable/timeouts, partial file, duplicate file name/checksum, checksum mismatch, local disk full.  
  - Detection: poller errors in logs, metric `workflow1.receive.errors`, checksum mismatch flag, SLA alert if missing by configured time.  
  - Automated mitigation: retryable archive write (3x backoff), skip duplicate checksum.  
  - Manual actions: replay from INPUT or ARCHIVE via `POST /ops/workflow1/files/{fileId}/retry/archive`, upload replacement file to inbound folder before replay, download archived copy for inspection.  
  - Idempotency: `checksum` + `fileName` per `file_receipt`; replay increments `attempt`. Force replays require `OPS_ADMIN`.  
  - Operator steps: verify inbound or archive artifact exists, run `POST /ops/workflow1/files/{fileId}/retry/archive` with `{source: INPUT|ARCHIVE, force?, dryRun?, reason}`.
- Stage: Transform  
  - Failure modes: parse/format error, corrupt temp file, missing lookup, memory/disk issues.  
  - Detection: `file_receipt.error`, log stacktrace, metric `workflow1.transform.failures`.  
  - Automated mitigation: none today (future: bounded retries, circuit breaker).  
  - Manual actions: download archived artifact, upload corrected file and reference it via `patchArtifactId` if needed, run dry-run transform, retry transform-only.  
  - Idempotency: transformation result keyed by `fileId` + `attempt`; re-run overwrites transformed artifact pointer per attempt.  
  - Operator steps: resolve data issue, run `POST /ops/workflow1/files/{fileId}/retry/transform`, then retry send if needed.
- Stage: Send to Fide SFTP  
  - Failure modes: SFTP down, auth failure, network flaps, partial upload.  
  - Detection: logs from `SftpClient`, metric `workflow1.send.failures`, alert on repeated failures or max attempts.  
  - Automated mitigation: 3x retry with backoff.  
  - Manual actions: retry send-only, switch remote target (override), dry-run connectivity check, download outbound artifact for validation.  
  - Idempotency: resend requires `force=true` (OPS_ADMIN) if already `SENT`; each send uses a new `attempt` with transformed artifact tracked in `artifact_store_index`.  
  - Operator steps: validate connectivity, run `POST /ops/workflow1/files/{fileId}/retry/send`, and use `overrideRemote` only when necessary.

### Workflow 2 (MX trade types)
- Stage: Receive + Archive  
  - Failure modes: SFTP issues, duplicate file, missing archive object.  
  - Detection: log errors, metric `workflow2.receive.errors`.  
  - Automated mitigation: archive retry (3x), dedupe on checksum.  
  - Manual actions: replay from INPUT or ARCHIVE via `POST /ops/workflow2/files/{fileId}/retry/archive`, re-ingest missing archive after copying file into inbound path.  
  - Idempotency: `checksum` guard; replay increments `attempt`; upsert of trade types prevents duplicates.  
  - Operator steps: confirm inbound/archived artifact, run `POST /ops/workflow2/files/{fileId}/retry/archive` with `{source, force?, dryRun?, reason}`.
- Stage: Parse + Upsert  
  - Failure modes: malformed lines, schema change, DB write errors, partial parse, constraint violations.  
  - Detection: `records_failed`, alert `WORKFLOW2_PARSE_PARTIAL` / `WORKFLOW2_PARSE_FAIL`, metric `workflow2.parse.failures`.  
  - Automated mitigation: skip bad rows, continue; alerts on errors.  
  - Manual actions: download raw/archive artifact, patch data (re-upload and retry parse) or repair trade types with `POST /ops/workflow2/trade-types/repair` (`JSON_PATCH` or `REPLACE`), then rerun parse via `POST /ops/workflow2/files/{fileId}/retry/parse`.  
  - Idempotency: upsert by `code`; replay increments `attempt` and refreshes parsed snapshot.  
  - Operator steps: run dry-run repair or parse, apply repair if needed, then rerun parse and validate counts/audit.

### Workflow 3 (Fide ➜ SDW ➜ Murex ➜ Fide)
- Stage: Receive + Archive  
  - Failure modes: SFTP pull issues, duplicate file, missing archive.  
  - Detection: log errors, metric `workflow3.receive.errors`.  
  - Automated mitigation: archive retry (3x), dedupe on checksum.  
  - Manual actions: replay from INPUT/ARCHIVE via `POST /ops/workflow3/files/{fileId}/retry/archive`, reattach missing artifact (upload + retry), pause/resume/ignore if needed.  
  - Idempotency: `checksum` + `fileName`; replay increments `attempt`; tradeIds dedup by `trade_record.trade_id`.  
  - Operator steps: verify inbound/archive artifact, run `retry/archive` (force requires OPS_ADMIN), then proceed to parse if needed.
- Stage: Parse trades  
  - Failure modes: malformed lines, empty file, payload too large.  
  - Detection: `records_failed`, alert `WORKFLOW3_PARSE_PARTIAL` or `WORKFLOW3_PROCESS_FAIL`, metric `workflow3.parse.failures`.  
  - Automated mitigation: skip invalid lines, alert.  
  - Manual actions: download raw/archive artifact, upload corrected file and reference it via `replaceArtifactId`, dry-run parse, rerun parse-only via `POST /ops/workflow3/files/{fileId}/retry/parse`.  
  - Idempotency: trade_id uniqueness; re-parse updates statuses without dupes; `attempt` increments.  
  - Operator steps: fix bad rows, run dry-run parse, then execute parse retry and verify counts/audit.
- Stage: SDW type request  
  - Failure modes: Kafka publish failure, SDW timeout/no response, SDW error, dead-lettered request.  
  - Detection: DLQ `mx.trades.dlq.v1`, alerts `WORKFLOW3_SDW_TIMEOUT` / `WORKFLOW3_SDW_FAIL`, metric `workflow3.sdw.requests.inflight`.  
  - Automated mitigation: publish retry (3x), timeout scanner moves requests to FAILED and marks trades.  
  - Manual actions: resubmit requests via `POST /ops/workflow3/files/{fileId}/retry/type-requests` (optional `typeCodes`), or inject type definitions via trade-type repair then re-drive send stage.  
  - Idempotency: typeCode unique; resubmits create new `attempt` and reuse existing type records; `force` requires OPS_ADMIN.  
  - Operator steps: identify missing types, dry-run resubmit if needed, then resend trades once types are ready.
- Stage: Send to Murex Kafka  
  - Failure modes: publish failure, serialization error, DLQ, partial send.  
  - Detection: DLQ `mx.trades.dlq.v1`, metric `workflow3.send.failures`, log error.  
  - Automated mitigation: 3x retry then DLQ; records remain `TYPE_READY`.  
  - Manual actions: replay send via `POST /ops/workflow3/files/{fileId}/retry/send-trades` (optional `tradeIds`), inspect DLQ payloads, reset failed trades with `force=true` (OPS_ADMIN).  
  - Idempotency: `trade_id` unique; resend increments `attempt` and reuses correlationId; `force` required to resend already finalized trades.  
  - Operator steps: select trades to resend, run dry-run, then execute send and verify counters.
- Stage: Waiting for ACK  
  - Failure modes: missing/late ACK, negative ACK, out-of-order ACK, unexpected correlationId.  
  - Detection: timeout scanner, alerts `WORKFLOW3_ACK_TIMEOUT`/`WORKFLOW3_ACK_FAILED`, metric `workflow3.acks.pending`, logs.  
  - Automated mitigation: timeout marks trades failed + file `PARTIAL_EXPORTED`; alert raised.  
  - Manual actions: inject ACK via `POST /ops/workflow3/acks/manual` (target `MUREX`), retry resend, or apply state controls (pause/ignore/force-complete).  
  - Idempotency: manual injection deduped by `ack_override` `(correlationId,target)`; allowed only when file status in `AWAITING_ACKS|EXPORT_PENDING|PARTIAL_EXPORTED` and trade status in `SENT_MUREX|MUREX_FAILED` unless `force=true`.  
  - Operator steps: validate correlationId, run dry-run ACK, apply manual ACK, verify audit entry and counters.
- Stage: Export to Fide  
  - Failure modes: SFTP export failed, partial export, Fide down, checksum mismatch.  
  - Detection: `export_error`, alert `WORKFLOW3_EXPORT_FAIL`, metric `workflow3.export.failures`.  
  - Automated mitigation: cutoff-based partial export, next run retries remaining.  
  - Manual actions: retry export-only via `POST /ops/workflow3/files/{fileId}/retry/export`, download export artifact for validation, or force-complete with approval if downstream already reconciled.  
  - Idempotency: export batch keyed by `exportBatchId`; `force=true` (OPS_ADMIN) required if already `EXPORTED`; artifacts tracked per attempt.  
  - Operator steps: inspect export status/error, run dry-run export, execute retry, verify counts/audit.

### Cross-cutting (applies to all workflows)
- External dependency down: SFTP, Kafka, MinIO, DB. Detect via health checks/metrics; automated retry where configured; manual actions include pause/resume, queue retries when dependency recovers, and dry-run validation before execution.  
- Duplicate ingestion protection: checksum + tradeId unique; overrides require `force` (OPS_ADMIN) and are audited.  
- DLQ re-drive: inspect DLQ topic, validate payload schema, re-drive through recovery API with idempotency keys to avoid duplicate side effects.  
- State-machine invariants: legal transitions enforced (`FAILED` only moves to retry via new attempt; cannot jump ahead without audit).  
- Observability: audit trail for every manual action (success + rejected) with reason and correlationId.

## 2.2 Standard Concepts (global)
- **Stage model**: file states derive from `FileStatus` (`RECEIVED`, `STORED`, `PARSED`, `TRANSFORMED`, `SENT`, `ACK_PENDING`, `ACKED`, `FAILED`, `SLA_BREACHED`, plus workflow3-specific `TRADES_READY`, `AWAITING_ACKS`, `EXPORT_PENDING`, `PARTIAL_EXPORTED`, `EXPORTED`). `file_receipt.stage` mirrors `status.name()`.  
- **Artifact model**: `ArtifactStage` entries for `RAW`, `ARCHIVE`, `PARSED`, `TRANSFORMED`, `EXPORT`, `KAFKA_PAYLOAD`, `ACK`, `TYPE_REQUESTS` with `attempt` and location metadata.  
- **Recovery actions**: retry stage (same input), replay from stored artifact, repair (apply operator patch with validation), inject ACK/response, state controls (pause/resume/reset/ignore/force-complete), dry-run validation-only.  
- **Idempotency/dedupe**: keys on `file_receipt.checksum`, `trade_record.trade_id`, `trade_type.code`, `mxCorrelationId`, and `ack_override (correlationId,target)`; recovery APIs increment `attempt` to avoid duplicating side effects unless `force=true`.  
- **Audit logging**: every manual action emits `manual_action_audit` with actor, reason, before/after refs, correlationId, timestamp (success + rejected).  
- **RBAC**: roles `OPS_READ`, `OPS_WRITE`, `OPS_ADMIN`; artifact download and retries require `OPS_WRITE+`; `force`/ignore/force-complete require `OPS_ADMIN`.  
- **Approvals**: optional approval payload for repairs/state changes; recorded in audit.  
- **Dry-run**: available on retry/replay/ack/repair/state endpoints; validates state and schemas without persistence or external IO.

## 2.3 Operational Recovery API (REST, secured)

All endpoints require JWT with roles; error model `{timestamp, traceId, errorCode, message, details[]}`; audit event emitted on success and on rejected attempts. APIs are scoped per workflow so operators see only relevant stages and payloads. Controllers and services live in workflow-specific subpackages to keep logic isolated (e.g., `com.modulith.workflow.workflows.w1.ops`, `.w2.ops`, `.w3.ops`) and must not share a generic recovery controller.

### Workflow 1 Ops Controller (`/ops/workflow1`)
- `POST /files/{fileId}/retry/archive` — replay receive+archive from inbound or existing archive; body `{source: INPUT|ARCHIVE, force?, dryRun?, reason}`.  
  - Validates source availability and state; `force` requires `OPS_ADMIN`. Audit: `W1_RETRY_ARCHIVE`.
- `POST /files/{fileId}/retry/transform` — rerun transform only; body `{patchArtifactId?, dryRun?, reason}` to allow patched input. Audit: `W1_RETRY_TRANSFORM`.
- `POST /files/{fileId}/retry/send` — resend to Fide SFTP; body `{overrideRemote?, force?, dryRun?, reason}` (`force` requires `OPS_ADMIN` if already `SENT`). Audit: `W1_RETRY_SEND`.
- `GET /files/{fileId}/artifacts` — list artifacts; `GET /files/{fileId}/artifacts/download?stage=...&attempt=...` downloads. RBAC `OPS_WRITE+`; audit `ARTIFACT_DOWNLOADED`.

### Workflow 2 Ops Controller (`/ops/workflow2`)
- `POST /files/{fileId}/retry/archive` — re-ingest/re-archive MX file from inbound or archive. Audit: `W2_RETRY_ARCHIVE`.
- `POST /files/{fileId}/retry/parse` — rerun parse/upsert; body `{dryRun?, replaceArtifactId?, reason}`; returns counts and skipped rows. Audit: `W2_RETRY_PARSE`.
- `POST /trade-types/repair` — patch/replace trade types; body `{patchType, patch, targetCode?, dryRun?, approval?, reason}`; stores `repair_patch`. Audit: `W2_REPAIR_TYPE`.
- `GET /files/{fileId}/artifacts` — list artifacts; `GET /files/{fileId}/artifacts/download?stage=...&attempt=...` downloads. Audit: `ARTIFACT_DOWNLOADED`.

### Workflow 3 Ops Controller (`/ops/workflow3`)
- `POST /files/{fileId}/retry/archive` — replay receive+archive; optionally override checksum; audit `W3_RETRY_ARCHIVE`.
- `POST /files/{fileId}/retry/parse` — rerun trade parse; body `{dryRun?, patchArtifactId?, reason}`; audit `W3_RETRY_PARSE`.
- `POST /files/{fileId}/retry/type-requests` — resubmit SDW requests for missing types; body `{typeCodes?, force?, dryRun?, reason}`; audit `W3_RESUBMIT_TYPE`.
- `POST /files/{fileId}/retry/send-trades` — resend ready trades to Murex; filters `{tradeIds?, force?, dryRun?}`; audit `W3_RETRY_SEND`.
- `POST /acks/manual` — inject Murex ACK; body `{correlationId, target, status, message?, payload, force?, dryRun?, reason}`; validates file/trade state and dedupes via `ack_override`; audit `W3_ACK_INJECTED`.
- `POST /files/{fileId}/retry/export` — retry export of ACKed trades; body `{force?, dryRun?, reason}`; audit `W3_RETRY_EXPORT`.
- `POST /trades/repair` — patch trade payloads/status; body `{tradeIds[], patchType, patch, approval?, dryRun?, reason}`; audit `W3_REPAIR_TRADE`.
- `POST /files/{fileId}/state/pause|resume|reset|ignore|force-complete` — workflow instance state controls scoped to workflow3; audit `W3_STATE_CHANGED`.
- `POST /backfill/waiting-acks` — re-drive all `AWAITING_ACKS`/`PARTIAL_EXPORTED` older than X minutes; body `{olderThanMinutes, limit?, dryRun?, reason}`; uses DB row locks to be multi-instance safe; audit `W3_BACKFILL_ACKS`.
- `GET /files/{fileId}/artifacts` — list artifacts; `GET /files/{fileId}/artifacts/download?stage=...&attempt=...` downloads. Audit: `ARTIFACT_DOWNLOADED`.

### Cross-cutting controller
- `GET /ops/audit` — filtered audit trail for manual actions (`fileId`, `action`, `correlationId`, `limit`); RBAC `OPS_ADMIN`.
- `GET /ops/dlq/{topic}` / `POST /ops/dlq/{topic}/redrive` — inspect and re-drive DLQ messages with schema validation and dry-run; redrive body `{partition, offset, idempotencyKey?, dryRun?, reason}`. Audit: `DLQ_REDRIVE`.

## 2.4 Data Model Additions (implemented in V5)

- `workflow_instance` (implemented via `file_receipt` extension): `id`, `workflow`, `stage`, `attempt`, `status`, `correlation_id`, `version`, `paused`, `ignored`, `force_complete`, `last_error`, `updated_at`; indexes on `(workflow, stage)`, `(correlation_id)`.  
- `artifact_store_index`: `id`, `file_id`, `stage`, `attempt`, `location` (S3/key/local path), `checksum`, `content_type`, `size`, `created_at`, `retention_at`; unique `(file_id, stage, attempt)`.  
- `manual_action_audit`: `id`, `actor`, `action`, `file_id`, `trade_id`, `reason`, `before_ref`, `after_ref`, `created_at`, `approval_actor`, `approval_note`, `correlation_id`, `success`; index on `(file_id, action)`.  
- `retry_job`: `id`, `file_id`, `from_stage`, `to_stage`, `status`, `scheduled_for`, `options_json`, `created_at`, `created_by`, `last_error`.  
- `ack_override`: `id`, `correlation_id`, `target`, `payload_json`, `applied_at`, `applied_by`, `file_id`, `trade_ids`, unique `(correlation_id,target)`.  
- `repair_patch`: `id`, `scope`, `target_id`, `patch_type`, `patch_body`, `applied_by`, `applied_at`, `approved_by`, `dry_run`, `before_ref`, `after_ref`.  
- Retention: artifacts follow data retention policy; audits retained >= 400 days; retry jobs purge after completion+30d.

## 2.5 Sequence Diagrams

### Normal flow (workflow3 happy path)
```mermaid
sequenceDiagram
    participant SFTP as Fide SFTP (in)
    participant App as Workflow3
    participant Minio as S3/Archive
    participant SDW as SDW Kafka
    participant Murex as Murex Kafka
    participant Fide as Fide SFTP (out)
    SFTP->>App: File detected
    App->>Minio: Store raw artifact
    App->>App: Parse trades + request missing types
    App->>SDW: Kafka type requests
    SDW-->>App: Type responses
    App->>Murex: Publish trades
    Murex-->>App: ACKs
    App->>Fide: Export ACKed trades
```

### Failure + manual retry (transform example)
```mermaid
sequenceDiagram
    participant Op as Operator
    participant App as Workflow1
    participant Store as Archive
    participant SFTP as Fide SFTP
    App->>Store: Archive raw
    App--xApp: Transform fails (status=FAILED)
    Op->>App: GET /ops/workflow1/files/{id}/artifacts (review)
    Op->>App: POST /ops/workflow1/files/{id}/retry/transform
    App->>App: Re-run transform (new attempt)
    App->>SFTP: Upload transformed file
```

### Waiting for ACK + manual injection
```mermaid
sequenceDiagram
    participant Mx as Murex
    participant App as AckCoordinator
    participant Op as Operator
    App-->>Mx: Trades sent (status=AWAITING_ACKS)
    App--xMx: ACK missing (timeout)
    App->>Op: Alert WORKFLOW3_ACK_TIMEOUT
    Op->>App: POST /ops/workflow3/acks/manual {correlationId,status:ACK,payload}
    App->>App: Validate + apply override, update trade/file
    App->>Fide: Export pending trades
```

### Repair + resume (bad data)
```mermaid
sequenceDiagram
    participant Op as Operator
    participant App as Workflow2
    participant DB as DB
    App--xApp: Parse fails (invalid rows)
    Op->>App: GET /ops/workflow2/files/{id}/artifacts?stage=ARCHIVE
    Op->>App: POST /ops/workflow2/trade-types/repair {patchType,patch,...,dryRun}
    App-->>Op: Validation result
    Op->>App: POST /ops/workflow2/files/{id}/retry/parse
    App->>DB: Upsert repaired trade types
```

## 2.6 Runbooks (operator steps)
- File received but transform failed (W1): download archive/transformed artifacts via `/ops/workflow1/files/{id}/artifacts` ➜ dry-run `POST /ops/workflow1/files/{id}/retry/transform` ➜ upload corrected file if needed + retry transform ➜ `POST /ops/workflow1/files/{id}/retry/send` ➜ verify `SENT` and audit.  
- SFTP upload failed (W1/W3 export): confirm connectivity ➜ retry via `POST /ops/workflow1/files/{id}/retry/send` or `POST /ops/workflow3/files/{id}/retry/export` ➜ if repeated failures, pause workflow3 instance and open incident; use `force-complete` only after downstream confirmation.  
- Missing SDW response (W3 types): check `trade_type_request` status ➜ resubmit with `POST /ops/workflow3/files/{id}/retry/type-requests` or inject types via repair API ➜ re-drive send stage.  
- Murex ACK missing (W3): check `AWAITING_ACKS` trades ➜ inject ACK via `POST /ops/workflow3/acks/manual` or resend trades ➜ verify audit + counters ➜ trigger export if ready.  
- Bad data in trade: fetch parsed artifact ➜ apply JSON Patch/replace via `POST /ops/workflow3/trades/repair` ➜ retry parse or send as needed ➜ confirm counts.  
- Duplicate file ingestion: verify checksum match ➜ for workflow3, mark ignored or force-complete if downstream already reconciled; overrides require `force=true` (OPS_ADMIN) and create a new attempt with audited history.

## 2.7 SOP — Operational Recovery Checklist
- **Identify**: Locate the alert/failed stage in UI or `/api/workflows`/`/api/trades`; capture `fileId`, `workflow`, `status`, `correlationId`, and any `last_error`/`export_error`.  
- **Inspect artifacts**: `GET /ops/{workflow}/files/{fileId}/artifacts` ➜ download relevant stage via `/download` for validation.  
- **Select action**: map the failed stage to the appropriate ops endpoint (retry archive/parse/transform/send/export, repair, manual ACK, or state control).  
- **Dry-run first**: execute the same endpoint with `dryRun=true` and a reason; confirm validation output and that audit logs a rejected attempt when applicable.  
- **Execute**: rerun with `dryRun=false`; include a clear reason and any required approval payload; `force` requires `OPS_ADMIN`.  
- **Verify**: check `/api/workflows/{fileId}` and `/api/trades` counts, confirm `manual_action_audit` entry via `/ops/audit`, and validate external side effects (SFTP/Kafka).  
- **Document**: record the action, reason, and outcome in incident notes; avoid `force-complete` unless downstream confirms receipt.

Stage → Action mapping (default):
- **RECEIVED/STORED**: `POST /ops/{workflow}/files/{fileId}/retry/archive` (source `INPUT|ARCHIVE`).  
- **PARSED/TRANSFORMED**: `POST /ops/{workflow}/files/{fileId}/retry/parse|transform` (optionally `replaceArtifactId`/`patchArtifactId`).  
- **SENT/EXPORT_PENDING**: `POST /ops/workflow1/files/{fileId}/retry/send` or `POST /ops/workflow3/files/{fileId}/retry/export`.  
- **AWAITING_ACKS/PARTIAL_EXPORTED**: `POST /ops/workflow3/acks/manual` or `POST /ops/workflow3/files/{fileId}/retry/send-trades`.  
- **Data repair**: `POST /ops/workflow2/trade-types/repair` or `POST /ops/workflow3/trades/repair`, then replay parse/send.

## 2.8 How to Add a New Recoverable Stage
1. **Model the stage**: add a new `FileStatus` (and `ArtifactStage` if new artifacts) and update orchestrator transitions to set `file_receipt.status`/`stage`.  
2. **Capture artifacts**: call `ArtifactService.storeArtifact`/`indexStoredArtifact` with `stage` + `attempt` whenever new inputs/outputs are created.  
3. **Idempotency**: ensure retries use `WorkflowAttemptService.nextAttempt` and reuse dedupe keys (`checksum`, `tradeId`, `ack_override`) to avoid duplicate side effects.  
4. **Ops endpoint**: add request DTO + service method with validation + `dryRun`, then controller with `@PreAuthorize` (`OPS_WRITE`/`OPS_ADMIN`) and `ManualActionAuditService` record for success/reject.  
5. **Tests**: unit-test validation/idempotency, integration-test artifact indexing + ops action, update Selenium flow if UI touches the stage.  
6. **Docs**: update `docs/system-playbook.md` (workflow + API list) and this doc (catalog + SOP mapping) so the new stage is operable without code reading.

## 3. Implementation Plan (milestones & acceptance)
- [x] M1: Standardize stage model + persistence + audit table  
      - Acceptance: schema for attempts/artifacts/audit in place; state transitions validated by unit tests.  
- [x] M2: Archive-on-receive + file replay controls  
      - Acceptance: API can reprocess from `archive/` or `input/`; idempotent attempts recorded.  
- [x] M3: Artifact indexing + download APIs  
      - Acceptance: operators can fetch raw/transformed/exported/Kafka/ACK artifacts with RBAC and audit.  
- [x] M4: Manual ACK injection APIs + validation  
      - Acceptance: missing ACK can be applied once, updates state, audited; rejects invalid correlations.  
- [x] M5: Repair APIs (patch & validate) + resume/replay  
      - Acceptance: JSON Patch/replace supported with dry-run; repaired data reprocessed without duplication.  
- [x] M6: UI ops screens  
      - Acceptance: UI lists failed/stuck items, triggers retry/repair/ack injection, shows audit trail.  
- [x] M7: Tests + security hardening  
      - Acceptance: unit/integration/E2E cover retry/replay/ack/repair flows; RBAC enforced; scripts demo recovery.
