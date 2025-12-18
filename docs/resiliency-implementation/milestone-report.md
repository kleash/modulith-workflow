# Implementation Milestone Report

## Milestone A — Step 2/M1
- Summary: Added resiliency schema via Flyway (workflow instance columns, `artifact_store_index`, `manual_action_audit`, `retry_job`, `ack_override`, `repair_patch`), wired JPA entities/repositories and manual action audit service, and refreshed canonical docs/ERD + tracker to reflect new state. Added migration validation against MariaDB container and persistence unit tests for optimistic locking/uniqueness.
- Commands (pass):
  - `mvn test`
- Changed files: `src/main/resources/db/migration/V5__workflow_instance_and_resiliency.sql`, `src/main/java/com/modulith/workflow/workflows/domain/*`, `src/main/java/com/modulith/workflow/workflows/repository/*`, `src/main/java/com/modulith/workflow/platform/audit/*`, `src/main/java/com/modulith/workflow/workflows/service/Workflow3ExportStage.java`, `src/test/java/com/modulith/workflow/workflows/ResiliencyPersistenceTest.java`, `src/test/java/com/modulith/workflow/workflows/FlywayMigrationIntegrationTest.java`, `src/test/java/com/modulith/workflow/integration/Workflow3IntegrationTest.java`, `docs/system-playbook.md`, `docs/ops/resiliency-and-manual-recovery.md`, `docs/ops/implementation-tracker.md`, `pom.xml`.
- TODOs: none.
