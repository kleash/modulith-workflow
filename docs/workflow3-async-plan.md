# Workflow 3 – End-to-End Async Plan

This plan makes Workflow 3 fully asynchronous: all interactions with SDW/SDWT and Murex flow over Kafka; only the final delivery to Fide is an SFTP file upload. Trades progress independently and concurrently; bulk and per-item responses are supported; every boundary is idempotent and safe for multi-instance deployments.

## Goals & Non-Negotiables
- Fide inbound file (SFTP) parsed into trades; no HTTP callbacks to Fide. Final result is an outbound SFTP file.
- Missing trade types trigger Kafka request to SDW/SDWT; responses can be bulk or per-type; trades wait only on their missing types.
- Trades sent to Murex via Kafka; acks arrive via Kafka (bulk or single). Slow/failed trades do not block others.
- Idempotent for: duplicate inbound file, duplicate Kafka messages, late acks after a failure, restart recovery, multiple pods.
- Persisted state drives all decisions; processing resumes after restart.
- Clear correlation across file/trade/type-request and Kafka messages.
- Alerts on SDW failure/timeout, Murex failure/timeout, export failure.

## State Model (DB-Level)
- `FileReceipt` additions:
  - New statuses: `TRADES_READY`, `AWAITING_ACKS`, `EXPORT_PENDING`, `EXPORTED`, `PARTIAL_EXPORTED`.
  - Counters: `records_sent`, `records_acked`, `records_exported` (derived but persisted for restart/metrics).
  - Export bookkeeping: `exported_at`, `export_file_name`, `export_correlation_id`, `export_error`.
- `TradeRecord` additions:
  - Statuses: `TYPE_PENDING`, `TYPE_REQUESTED`, `TYPE_READY`, `SENT_MUREX`, `MUREX_ACKED`, `MUREX_FAILED`, `EXPORTED`.
  - Fields: `type_request_id` (correlation for SDW), `exported_at`, `export_batch_id` (file name), `last_error`.
  - Keep `mxCorrelationId` for Murex; allow ACK to transition from FAILED → MUREX_ACKED for late/duplicate messages.
- New table `trade_type_request` (unique per `type_code`):
  - `type_code`, `request_id`, `status` (`REQUESTED`,`READY`,`FAILED`), `last_response_at`, `message`.
  - Enables idempotent handling of duplicate SDW responses and concurrent pods.

## Kafka Topics & Schemas
- `sdw.trade-types.request.v1` (producer)
  - key: `typeCode`
  - value: `{ "requestId": "<uuid>", "typeCode": "EQ", "fileId": 123, "correlationId": "<fileCorrelation>", "version": 1 }`
  - Bulk send allowed (one message per type for simplicity; batching possible later).
- `sdw.trade-types.response.v1` (consumer)
  - value examples:
    - Single: `{ "requestId": "<uuid>", "typeCode": "EQ", "status": "OK", "description": "...", "version": 1 }`
    - Bulk: `{ "responses": [ { "requestId": "...", "typeCode": "EQ", "status": "OK" }, { "requestId": "...", "typeCode": "FUT", "status": "FAIL", "message": "..." } ], "version": 1 }`
- `murex.trades.v1` (producer; reuse existing `kafka.topics.trades` default `mx.trades.v1`)
  - `{ "tradeId": "T1", "typeCode": "EQ", "payload": "{}", "fileId": 123, "correlationId": "<mxCorrelationId>", "version": 1 }`
- `murex.trades.ack.v1` (consumer; reuse existing `kafka.topics.acks`)
  - Single or bulk: `{ "correlationId": "<mxCorrelationId>", "status": "ACK|NACK", "message": "..." }` or `{ "acks": [ { "correlationId": "...", "status": "ACK" }, ... ], "version": 1 }`
- DLQ: existing `kafka.topics.dlq` for any processing errors (include `origin` field).

## Correlation & Traceability
- File-level: `FileReceipt.correlationId`.
- Trade-level: `TradeRecord.tradeId` and `mxCorrelationId` (generated/stable per trade).
- Type-level: `TradeRecord.type_request_id` links to `trade_type_request.request_id`.
- Kafka headers: set `X-Correlation-Id` to file correlation; `X-Request-Id` to message UUID; payload carries the above ids.
- Logging: include `fileId`, `tradeId`, `requestId` per log line; propagate MDC correlation from inbound file to all emits.

## Processing Flow (Per Trade, Concurrent)
1) **Ingest & Archive**  
   - `Workflow3Orchestrator` pulls/polls Fide SFTP. `WorkflowIngestionService.ingestWorkflow3` keeps checksum idempotency. Raw file stored via `FileStorageStage`. Status moves to `STORED`.
2) **Parse & Stage Trades**  
   - `Workflow3Service.parseAndPrepareAsync`: parse lines to `TradeRecord`s. For each trade:
     - If type already in DB → status `TYPE_READY`.
     - Else create `trade_type_request` row (idempotent by type code), status `TYPE_PENDING` → enqueue SDW request.
   - File status → `TRADES_READY`; counters set; trades saved with `mxCorrelationId` (uuid or tradeId).
3) **Request Missing Types (Kafka)**  
   - Producer sends one message per missing type (`sdw.trade-types.request.v1`). Record `type_request_id` and set trade status `TYPE_REQUESTED`.
   - **Consumer (sdw responses)** handles single/bulk:
     - Deduplicate by `request_id` + `typeCode`. Upsert `TradeType`; set `trade_type_request.status` to READY/FAILED.
     - For trades awaiting this type: move to `TYPE_READY` if OK, else `MUREX_FAILED` with error + alert.
4) **Send Trades to Murex (Kafka)**  
   - `Workflow3SendStage` now sends only trades in `TYPE_READY` or retriable failures; mark status `SENT_MUREX` (idempotent on existing `mxCorrelationId`). File status → `AWAITING_ACKS`.
   - Retries via Spring Retry and DLQ on exhaust.
5) **Handle Murex Acks (Kafka)**  
   - Consumer supports bulk/single. For each ack:
     - Update trade status: `MUREX_ACKED` on ACK, `MUREX_FAILED` on NACK; set `ackedAt`, `statusMessage`.
     - If trade was already failed, allow ACK to flip to `MUREX_ACKED` (idempotent; last-writer-wins on ACK).
   - Scheduler `Workflow3AckCoordinator` scans `AWAITING_ACKS` for timeouts; marks late trades `MUREX_FAILED`, raises alert but leaves others intact.
6) **Export to Fide (SFTP)**  
   - `Workflow3ExportStage` batches trades with `MUREX_ACKED` and `exported_at IS NULL` per file:
     - Trigger export when all trades acked OR when oldest send/ack exceeds `export.cutoff-seconds`.
     - Build outbound file (e.g., CSV `tradeId,status,message`); upload via SFTP to Fide outbound remote/path; set `export_batch_id` = filename; set `exported_at`.
     - File status: `EXPORTED` when all trades exported; `PARTIAL_EXPORTED` when cutoff triggered with remaining pending; keep retrying pending ones until exported.
   - Idempotent upload: filename includes `fileId` + `exportCorrelation`; do not resend already exported trades (guard via `exported_at`).

## Idempotency & Concurrency Rules
- Inbound file: checksum uniqueness and status guard prevent duplicate ingestion; parse step checks if trades already exist for the file and skips recreation.
- Kafka duplicates: consumers are idempotent using primary keys (`trade_id`, `mx_correlation_id`, `type_code`/`request_id`) and status transitions that allow repeats. Bulk messages processed item-by-item with per-item dedup.
- Multi-instance safety: DB transactions wrap each update; optimistic lock via `@Version` on `TradeRecord`/`FileReceipt`/`TradeTypeRequest` to prevent lost updates; operations retry on `OptimisticLockingFailureException`.
- Restart recovery: scheduled scanners (`AckCoordinator`, `ExportStage`, `TypeRequestScanner`) operate off persisted state, no in-memory queues.
- Reprocessing after late ACK: ack handler updates trades even if previously failed; export stage will pick them up once `MUREX_ACKED`.

## Timeouts, Retries, Alerts
- SDW type response timeout: configurable `workflow.workflow3.type-request-timeout-seconds`; raises `WORKFLOW3_SDW_TIMEOUT`, marks `TradeTypeRequest` FAILED, sets waiting trades to `MUREX_FAILED` but allows late success to flip to `TYPE_READY`.
- SDW failure: `WORKFLOW3_SDW_FAIL` alert with type list; trades marked failed with message.
- Murex timeout: existing `ack-timeout-seconds` reused; alert `WORKFLOW3_ACK_TIMEOUT`; mark pending trades failed.
- Murex NACK: alert `WORKFLOW3_ACK_FAILED` per trade.
- Export failure: alert `WORKFLOW3_EXPORT_FAIL`; leave trades unexported for retry.
- Retries: Spring Retry on producers (SDW request send, Murex send, SFTP export) with DLQ on exhaust.

## Configuration Additions (application.yml)
- `workflow.workflow3.outbound-path` (local staging for export files).
- `workflow.workflow3.export-cutoff-seconds` (send partial after this window).
- `workflow.workflow3.type-request-timeout-seconds`.
- `workflow.workflow3.sdw.topics.request/response` (or `kafka.topics.sdw-requests`, `kafka.topics.sdw-responses`).
- `workflow.workflow3.fide-export-remote.*` (host/port/user/password/path) for outbound SFTP (separate from inbound).

## File / Message Examples
- SDW request:  
  ```json
  {"requestId":"req-123","typeCode":"EQ","fileId":101,"correlationId":"file-abc","version":1}
  ```
- SDW bulk response:  
  ```json
  {"responses":[
    {"requestId":"req-123","typeCode":"EQ","status":"OK","description":"Equity"},
    {"requestId":"req-124","typeCode":"FUT","status":"FAIL","message":"unknown"}
  ],"version":1}
  ```
- Murex ack bulk:  
  ```json
  {"acks":[
    {"correlationId":"mx-T1","status":"ACK","message":"ok"},
    {"correlationId":"mx-T2","status":"NACK","message":"validation"}
  ],"version":1}
  ```
- Fide outbound file (CSV):  
  ```
  fileId=101
  tradeId,status,message
  T1,ACK,ok
  T3,ACK,ok
  ```
  Filename: `workflow3-file101-exp-<timestamp>.csv`.

## Implementation Checklist
- [ ] Extend domain/entities with new statuses/fields and `@Version`; add `trade_type_request` table + Flyway migration.
- [ ] Add workflow3 config properties for SDW topics, export cutoff, outbound SFTP remote/path.
- [ ] Implement SDW Kafka producer/consumer with bulk support; update `TradeService` to manage type requests and readiness.
- [ ] Update orchestration to parse trades, create/update requests, and enqueue missing types asynchronously.
- [ ] Update Murex send/ack handling for new statuses and idempotent transitions; support bulk acks.
- [ ] Implement export stage: gather acked/unexported trades, build file, upload via SFTP, mark exported per trade/file.
- [ ] Add scheduled scanners for type-request timeouts and export cutoff; ensure resilient to restarts.
- [ ] Raise alerts per failure/timeout; ensure duplicates suppressed by persisted state.
- [ ] Update scripts/demo to simulate SDW and Murex Kafka flows and outbound Fide SFTP drop.
- [ ] Tests: unit + integration to prove acceptance criteria (independent trade progress, dedup, restart resume, single export, alerts on failures/timeouts).

## Test Coverage Map (to Acceptance Criteria)
1) Independent progress: integration test with slow SDW or Murex per trade; verify other trades exported.  
2) Duplicate Kafka messages: send duplicate SDW response and Murex ack; assert single state change/export.  
3) Restart resume: persist mid-flight trades, restart context (or recreate services), ensure scanners continue processing to export.  
4) Single export per trade: assert `exported_at` set once, outbound file contains each trade once even with duplicate triggers.  
5) Alerts: simulate SDW fail, Murex NACK, Murex timeout → alerts exist.  
6) E2E async flow: full path from inbound SFTP → SDW request/response → Murex send/ack → Fide SFTP export passes.
