# Operational Resiliency Implementation Tracker

Source of truth: `docs/ops/resiliency-and-manual-recovery.md` (spec) and `docs/system-playbook.md`. Track implementation in milestone order; every item must land with code, tests, and doc updates.

## Baseline observations / gaps
- [ ] RBAC not aligned: current `platform/security/SecurityConfig` uses roles `ADMIN/OPS/VIEWER`; spec requires `OPS_READ/OPS_WRITE/OPS_ADMIN` with controller + service enforcement and approvals.
- [ ] No resiliency data tables exist (`artifact_store_index`, `manual_action_audit`, `retry_job`, `ack_override`, `repair_patch`, `workflow_instance`/extended `file_receipt`).
- [ ] No ops controllers (`/ops/workflow{1,2,3}`, DLQ ops, audit query) or dry-run flows; OpenAPI does not expose these.
- [ ] No artifact attemptId concept or archive-on-receive guarantee; downloads lack RBAC/audit coverage.
- [ ] No manual ACK injection or DLQ inspect/redrive endpoints; no idempotency keying for manual actions.
- [ ] No repair APIs (trade type/trade patch) or state controls/backfill; no retry job queue.
- [ ] Scripts/demo do not cover recovery scenarios; Selenium UI lacks ops actions/audit visibility.

## Step 2 / M1 — Data model + migrations
- [x] `workflow_instance` (or `file_receipt` extension) to hold stage, attempt, paused/ignored/force-complete flags, status, correlation_id, version, last_error, updated_at.  
  - Code: Flyway migration `src/main/resources/db/migration/V5__workflow_instance_and_resiliency.sql`, entity updates in `workflows/domain` with repository.  
  - Tests: JPA mapping + optimistic lock/unit tests; migration application in integration test container bootstrap.  
  - Acceptance: schema matches spec indexes `(workflow, stage)`, `(correlation_id)`; rollback documented in playbook.
- [x] `artifact_store_index` table with unique `(file_id, stage, attempt)`, checksum, content_type, size, retention.  
  - Code: Flyway migration, entity in `workflows/domain`, repository.  
  - Tests: repository uniqueness test + lookup by stage/attempt.  
  - Acceptance: migration applies cleanly; index present; referenced in docs.
- [x] `manual_action_audit` table with approval fields; index `(file_id, action)`.  
  - Code: migration + entity in `platform/audit`, repository, logging helper scaffold.  
  - Tests: persist/retrieve and ordering; approval optionality.  
  - Acceptance: every manual action can be recorded with correlationId linkage.
- [x] `retry_job` table capturing from_stage/to_stage/options/status/scheduled_for/created_by.  
  - Code: migration + entity/repository under `workflows`.  
  - Tests: ordering behavior; status defaults.  
  - Acceptance: ready for queue-backed retries; purging rules noted.
- [x] `ack_override` table unique on `(correlation_id, target)` with payload/trade_ids/file_id/applied metadata.  
  - Code: migration + entity/repo under `workflows`.  
  - Tests: unique constraint enforcement; retrieval by correlationId.  
  - Acceptance: duplicate manual ACKs rejected per spec.
- [x] `repair_patch` table capturing scope/target_id/patch_type/patch_body/before/after/dry_run/approvals.  
  - Code: migration + entity/repo.  
  - Tests: store/retrieve patch; required fields validation.  
  - Acceptance: supports JSON Patch/replace audit trail.
- [x] Update `system-playbook.md` ERD + rollback strategy for each migration.  
  - Code: docs update.  
  - Tests: none (doc review).  
  - Acceptance: playbook remains canonical.

## Step 3 / M2–M3 — Archive-on-receive, attemptId, artifact indexing
- [x] Archive-on-receive: ensure inbound SFTP copy stored immediately to archive prefix before processing, per workflow.  
  - Code: `workflows/service/WorkflowIngestionService`, `storage/StorageService`, SFTP adapters.  
  - Tests: unit test for ingestion storing archive + dedupe; integration verifying archive object exists.  
  - Acceptance: archive write succeeds or workflow fails fast; idempotent on checksum/fileName.
- [x] Attempt tracking + attemptId propagation for retries/replays.  
  - Code: stage orchestrators (`workflows/orchestration/**`), new attempt generator in service layer.  
  - Tests: attemptId increments without duplicating side effects; unit test for idempotent replay.  
  - Acceptance: reprocessing uses new attemptId but preserves dedupe semantics.
- [x] Artifact indexing: record artifacts for RAW/ARCHIVE/TRANSFORMED/PARSED/EXPORT/KAFKA_PAYLOAD/ACK with stage, attempt, checksum, location.  
  - Code: hooks in stage services to write `artifact_store_index` rows; mapping for S3/local paths.  
  - Tests: repository assertions per stage; integration verifying index rows on ingest/transform/export.  
  - Acceptance: consistent rows per stage/attempt; unique constraint holds.
- [x] Artifact listing/download APIs with RBAC (`OPS_WRITE+`) and audit (`manual_action_audit`).  
  - Code: workflow-specific ops controllers (`workflows/w1|w2|w3/ops/ArtifactController`), download service, security annotations.  
  - Tests: controller tests for RBAC/audit; integration verifying download path and audit row.  
  - Acceptance: downloads return correct blob, audited with correlationId/fileId.

## Step 4 / M3–M5 — Operational recovery APIs (retry/replay/state)
- [x] Workflow1 ops endpoints: retry archive/transform/send with force/override + dry-run; artifacts listing.  
  - Code: `workflows/w1/ops` controllers/services, validators for legal transitions, use attemptId.  
  - Tests: controller validation tests; service dry-run no side effects; integration replay from archive.  
  - Acceptance: operations reject illegal states; audit rows for success/reject.
- [x] Workflow2 ops endpoints: retry archive/parse; trade-type repair hook stub; artifacts list.  
  - Code: `workflows/w2/ops` package.  
  - Tests: parse retry validation; dry-run counts; audit persisted.  
  - Acceptance: reparse updates counts without duping upserts.
- [x] Workflow3 ops endpoints: retry archive/parse/type-requests/send-trades/export.  
  - Code: `workflows/w3/ops` controllers/services + state validator.  
  - Tests: unit tests for state machine rules; dry-run reports; integration for resend/export flows.  
  - Acceptance: legal transitions enforced; admin-only overrides require reason; audit + logs with correlationId.
- [x] Cross-cutting audit query + DLQ inspect/redrive endpoints.  
  - Code: `ops` controller exposing audit search (`manual_action_audit`), DLQ service using Kafka consumer/producer with schema validation + idempotency key.  
  - Tests: controller RBAC; DLQ dry-run validation; duplicate redrive prevention.  
  - Acceptance: aligns with error model `{timestamp, traceId, errorCode, message, details}`; audited outcomes.
- [x] Dry-run support for retry/replay/ack/repair routes (validation only, no persistence or external IO).  
  - Code: shared validator component; branching in ops services.  
  - Tests: dry-run leaves DB unchanged; response contains proposed actions.  
  - Acceptance: dry-run path returns detailed validation and audit (rejected) when applicable.

## Step 5 / M4 — Manual ACK injection + DLQ redrive
- [x] `/ops/workflow3/acks/manual` implementing spec: accepts correlationId/target/status/message/payload, state check `WAITING_ACK` or `SENT_MUREX`, dedupe via `ack_override` unique key, updates trade/file counters, triggers export.  
  - Code: controller/service in `workflows/w3/ops`, repository usage for `ack_override`, trade service update path.  
  - Tests: unit validation for bad state/duplicate; integration applying ACK and verifying export + audit.  
  - Acceptance: repeated injection rejected; audit rows logged.
- [x] DLQ inspect/redrive endpoints with schema validation, dry-run, idempotency key, no duplicate side effects.  
  - Code: `ops/dlq` controller/service using Kafka templates; dedupe store (reuse `retry_job` or new idempotency token).  
  - Tests: controller tests for dry-run vs execute; integration with Testcontainers Kafka verifying redrive once.  
  - Acceptance: deterministic redrive; audits recorded with correlationId.

## Step 6 / M5 — Repair APIs
- [x] Workflow2 trade type repair (`/ops/workflow2/trade-types/repair`) supporting JSON Patch or replace; schema validation; optional approval.  
  - Code: controller/service applying patches to `trade_type` with optimistic locking; store `repair_patch`.  
  - Tests: unit patch validation; integration repair -> retry parse path.  
  - Acceptance: dry-run returns preview; committed patch stored with before/after refs.
- [x] Workflow3 trade repair (`/ops/workflow3/trades/repair`) with patch formats and validation.  
  - Code: service applying patch to `trade_record`/payload; uses `repair_patch`; state guard to resume.  
  - Tests: unit patch application; integration parse failure -> repair -> resume.  
  - Acceptance: audit + patch stored; workflow can continue from corrected state.

## Step 7 / M5 — Automation, backfill, pause/resume controls
- [x] Instance state controls (`pause/resume/reset/ignore/force-complete`) scoped to workflow3 with guardrails and admin enforcement.  
  - Code: state machine validator + controller endpoints; `workflow_instance` flags.  
  - Tests: unit tests for legal transitions and role enforcement; integration verifying paused stops retries.  
  - Acceptance: force/ignore require `OPS_ADMIN` + reason; audits captured.
- [x] Backfill waiting-acks job (`/ops/workflow3/backfill/waiting-acks`) scanning olderThanMinutes with limit + dry-run; multi-instance safe (DB lock/leader/idempotent).  
  - Code: service using DB-based mutex; optionally reuse `retry_job`.  
  - Tests: unit for cutoff/limit; integration multi-invocation without duplication.  
  - Acceptance: safely schedules resend/export without double-processing.

## Step 8 / M7 — Tests
- [x] Unit: stage transition validator, attemptId/idempotency (ack_override uniqueness), request validation for ops APIs and make sure all the tests are 100% passed.  
  - Code: new test classes under `src/test/java/com/modulith/workflow/.../ops`.  
  - Acceptance: fail on illegal transitions/dry-run state violations.
- [x] Integration: file replay from archive; parse failure -> repair -> resume; waiting ack -> manual injection -> export; SFTP upload fail -> resend stage; DLQ message -> redrive -> state update.  
  - Code: new IT classes alongside existing `Workflow3IntegrationTest`.  
  - Acceptance: deterministic without flaky sleeps (polling with timeouts).
- [x] Selenium E2E: ops UI to locate failed/stuck items, download artifact, trigger retry, inject ack, apply repair, view audit trail + state updates.  
  - Code: extend `src/test/java/com/modulith/workflow/e2e` + all the UI wiring in `frontend/`.  
  - Acceptance: runs in CI; uses polling not sleeps.

## Step 9 — Ops scripts + demo
- [x] Update `scripts/start.sh/stop.sh/reset.sh/seed.sh/demo.sh` to keep functionality with new roles/config; ensure docker env prep.  
  - Tests: smoke run in CI/local; verify exit codes.  
  - Acceptance: scripts remain functional after schema changes.
- [x] Add `scripts/demo-recovery.sh` to run deterministic scenario (transform fail -> manual retry after patch; waiting ack -> manual injection -> export; export fail -> retry export-only) with checks and non-zero exit on failure.  
  - Tests: manual/CI smoke.  
  - Acceptance: prints “what to check” guidance; uses ops APIs; idempotent between runs.

## Step 10 — Documentation discipline
- [x] Update `docs/system-playbook.md` and resiliency doc to reflect implemented APIs/data model/state transitions/metrics/alert behaviors.  
  - Code: docs updates, diagrams (Mermaid) and sequence diagram to showcase what API it uses and how for recovery.  
  - Acceptance: new agent can operate recovery flows from docs alone.
- [x] Create a SOP guide for ops on how to recover.  
  - Acceptance: SOP guide for ops with exhaustive steps on how to identify issue and how to recover from any stage.
- [x] Add “how to add a new recoverable stage” guide referencing attemptId, artifacts, audit, RBAC.  
  - Code: new doc section in playbook/ops.  
  - Acceptance: guidance is actionable and consistent.
