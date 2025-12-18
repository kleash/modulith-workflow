# Recovery Initiative Guide

## 1. Purpose and Scope
This guide consolidates the operational recovery initiative for the modulith workflows. It describes the recovery strategy, the ops API surface, and a practical SOP for incident handling. It is intended to replace routine use of the historical `docs/ops/*` materials.

Canonical system architecture, data model, and interfaces remain in `docs/system-playbook.md`.

## 2. Initiative Summary (What Was Delivered)
- Workflow-level recovery APIs for archive/parse/transform/send/export/type-requests retry and replay.
- Manual intervention tools for ACK injection, trade and trade-type repair, state controls (pause/resume/reset/ignore/force-complete), and waiting-acks backfill.
- Artifact indexing and download for RAW/ARCHIVE/PARSED/TRANSFORMED/EXPORT/KAFKA_PAYLOAD/ACK/TYPE_REQUESTS with audit trails.
- End-to-end idempotency and dedupe: checksum, tradeId, ack override uniqueness, and attempt tracking.
- RBAC for ops actions (`OPS_READ`, `OPS_WRITE`, `OPS_ADMIN`) with per-action enforcement.
- Mandatory audit for every manual action, including rejected requests.
- Multi-instance safety via row locks in export/backfill and unique constraints for overrides.
- Ops console UI (static `/`) plus deterministic integration and Selenium E2E coverage.
- Recovery demo script (`scripts/demo-recovery.sh`) to validate the three primary scenarios.

## 3. Recovery Strategy (Core Principles)
- Idempotency keys:
  - `file_receipt.checksum` dedupes inbound files.
  - `trade_record.trade_id` dedupes trades.
  - `ack_override (correlation_id, target)` dedupes manual ACK injection.
- Attempt model:
  - Manual retries increment `file_receipt.attempt` to isolate artifacts and avoid duplicate side effects.
  - Artifact indices are stored per attempt in `artifact_store_index`.
- Dry-run behavior:
  - `dryRun=true` performs validation only and must not persist data or perform external IO.
- Audit and accountability:
  - All manual ops actions emit `manual_action_audit` records, including failures and rejections.
  - Optional `approval` metadata is captured for high-impact actions.
- RBAC enforcement:
  - Most ops endpoints require `OPS_WRITE` or `OPS_ADMIN`.
  - Force operations and audit searches require `OPS_ADMIN`.
- Multi-instance safety:
  - Backfill and export operations lock `file_receipt` rows to avoid concurrent updates.
  - Unique constraints and dedupe guard repeated manual actions.

## 4. Ops API Catalog (Cheat Sheet)
All ops endpoints accept a `reason` and most support `dryRun`. Force paths require `OPS_ADMIN`.

Workflow 1
- Retry archive: `POST /ops/workflow1/files/{fileId}/retry/archive`
  - Body: `{source, force, dryRun, reason}`
- Retry transform: `POST /ops/workflow1/files/{fileId}/retry/transform`
  - Body: `{patchArtifactId, dryRun, reason}`
- Retry send: `POST /ops/workflow1/files/{fileId}/retry/send`
  - Body: `{overrideRemote?, force, dryRun, reason}`
- Artifacts: `GET /ops/workflow1/files/{fileId}/artifacts` and `/download?stage=...&attempt=...`

Workflow 2
- Retry archive: `POST /ops/workflow2/files/{fileId}/retry/archive`
- Retry parse: `POST /ops/workflow2/files/{fileId}/retry/parse`
  - Body: `{replaceArtifactId?, dryRun, reason}`
- Repair trade types: `POST /ops/workflow2/trade-types/repair`
  - Body: `{patchType, patch, targetCode?, approval?, dryRun, reason}`
- Artifacts: `GET /ops/workflow2/files/{fileId}/artifacts` and `/download?stage=...&attempt=...`

Workflow 3
- Retry archive/parse/type-requests/send-trades/export:
  - `POST /ops/workflow3/files/{fileId}/retry/archive|parse|type-requests|send-trades|export`
  - Bodies vary; all include `{dryRun, reason}` and optional `force`.
- Manual ACK injection:
  - `POST /ops/workflow3/acks/manual`
  - Body: `{correlationId, target, status, message?, payload?, force, dryRun, reason}`
- Repair trades:
  - `POST /ops/workflow3/trades/repair`
  - Body: `{tradeIds, patchType, patch, approval?, dryRun, reason}`
- State controls:
  - `POST /ops/workflow3/files/{fileId}/state/pause|resume|reset|ignore|force-complete`
  - Body: `{dryRun, reason, approval?}`
- Backfill waiting ACKs:
  - `POST /ops/workflow3/backfill/waiting-acks`
  - Body: `{olderThanMinutes, limit?, dryRun, reason}`
- Artifacts: `GET /ops/workflow3/files/{fileId}/artifacts` and `/download?stage=...&attempt=...`

Cross-cutting
- Audit search (OPS_ADMIN): `GET /ops/audit?fileId&action&correlationId&limit`
- DLQ inspect/redrive: `GET /ops/dlq/{topic}` and `POST /ops/dlq/{topic}/redrive`

## 5. SOP (Standard Operating Procedure)
1. Triage and capture context
   - Identify `workflow`, `fileId`, `correlationId`, `status`, and error fields (`error`, `last_error`, `export_error`).
   - Check alerts and recent `manual_action_audit` entries.
2. Inspect artifacts
   - Download RAW/PARSED/TRANSFORMED/EXPORT/ACK artifacts as needed.
3. Map the failure to an action
   - Archive/transform/send/export failures → retry endpoint.
   - Missing types → retry type-requests or repair trade types.
   - Missing ACKs → manual ACK injection or resend trades.
   - Stuck files → pause/resume/reset or backfill waiting ACKs.
4. Run dry-run
   - Use `dryRun=true` to validate the action and read the planned steps.
5. Execute the action
   - Use a clear `reason`; include `approval` metadata when required by process.
6. Verify outcome
   - Confirm status transitions and counts (`records_*`, `exported_at`).
   - Check audit records and downstream effects (SFTP export, Kafka redrive).
7. Document the resolution
   - Update the incident/ticket with action IDs and audit results.

## 6. Scenario Runbooks
Workflow 1
- Archive/transform failure: retry archive/transform; verify transformed artifact and outbound SFTP.
- Send failure: retry send with `overrideRemote` if needed; verify file on Fide SFTP.

Workflow 2
- Parse failure: retry parse with optional `replaceArtifactId` if corrected input is provided.
- Trade type correction: use trade-type repair with JSON patch; verify `trade_type` rows.

Workflow 3
- Missing types: retry type-requests (Kafka); confirm `trade_type_request` transitions.
- Missing ACKs: inject manual ACKs or resend trades; export should trigger automatically after cutoff or all-acks.
- Export failure: retry export; confirm export artifact and `records_exported` counts.
- State controls: pause before manual intervention, resume when ready; ignore/force-complete require OPS_ADMIN.
- Backfill waiting ACKs: use when multiple files are stuck; action is idempotent and multi-instance safe.

DLQ
- Inspect message payload, validate schema, and redrive with an explicit reason.
- Ensure idempotency keys (tradeId, correlationId) will prevent duplicates before redrive.

## 7. Scripts and Demo Recovery
- `scripts/demo-recovery.sh` runs three recovery scenarios end-to-end and exits non-zero on failure.
- Requires `JWT_SECRET` (>= 32 chars) and the workflow3 export SFTP path (`/export` for user `fide`).

## 8. How to Add a Recoverable Stage (Checklist)
1. Model the state explicitly
   - Add/extend `FileStatus` or `TradeStatus` and update state transitions.
2. Persist artifacts
   - Add a new `ArtifactStage` and index artifacts in `artifact_store_index` per attempt.
3. Provide an ops endpoint
   - Add a workflow-specific ops controller and service method with `dryRun` and `reason` support.
4. Enforce idempotency and audit
   - Update dedupe keys and record `manual_action_audit` on success and failure.
5. Ensure multi-instance safety
   - Use row locks where concurrent updates are possible.
6. Test thoroughly
   - Add unit, integration, and Selenium E2E coverage.
7. Update docs
   - Update `docs/system-playbook.md` and this guide with the new stage behavior.

## 9. Testing Expectations
- Unit tests for service logic and validation.
- Integration tests for workflow flows and ops endpoints (Kafka/MinIO/SFTP via Testcontainers).
- Selenium E2E for recovery UI flows and audit visibility.

## 10. References
- `docs/system-playbook.md` is the canonical source of truth for architecture, interfaces, and schema.
