# Milestone B (Step 3 / M2–M3) Implementation Report

## Summary
- Implemented archive-on-receive with RAW/ARCHIVE indexing and storage lookups across all workflows.
- Added artifact indexing for parsed snapshots, Kafka payloads, ACK snapshots, and exports with attempt-aware recording.
- Introduced artifact list/download ops endpoints with RBAC and manual action audit, plus attempt tracking utilities.

## Commands Run
- `./scripts/test.sh` — PASS

## Key Code Snippets
- Not required.

## Changed Files
- `docs/ops/implementation-tracker.md`
- `pom.xml`
- `src/main/java/com/modulith/workflow/platform/security/SecurityConfig.java`
- `src/main/java/com/modulith/workflow/platform/security/UserContext.java`
- `src/main/java/com/modulith/workflow/platform/util/ChecksumService.java`
- `src/main/java/com/modulith/workflow/storage/StorageService.java`
- `src/main/java/com/modulith/workflow/trade/service/TradeService.java`
- `src/main/java/com/modulith/workflow/workflows/domain/ArtifactStage.java`
- `src/main/java/com/modulith/workflow/workflows/ops/ArtifactSummary.java`
- `src/main/java/com/modulith/workflow/workflows/orchestration/FileStorageStage.java`
- `src/main/java/com/modulith/workflow/workflows/orchestration/Workflow1Orchestrator.java`
- `src/main/java/com/modulith/workflow/workflows/orchestration/Workflow2Orchestrator.java`
- `src/main/java/com/modulith/workflow/workflows/orchestration/Workflow3AckCoordinator.java`
- `src/main/java/com/modulith/workflow/workflows/orchestration/Workflow3Orchestrator.java`
- `src/main/java/com/modulith/workflow/workflows/orchestration/Workflow3SendStage.java`
- `src/main/java/com/modulith/workflow/workflows/repository/ArtifactStoreIndexRepository.java`
- `src/main/java/com/modulith/workflow/workflows/service/ArtifactService.java`
- `src/main/java/com/modulith/workflow/workflows/service/WorkflowAttemptService.java`
- `src/main/java/com/modulith/workflow/workflows/service/WorkflowIngestionService.java`
- `src/main/java/com/modulith/workflow/workflows/service/Workflow1Service.java`
- `src/main/java/com/modulith/workflow/workflows/service/Workflow2Service.java`
- `src/main/java/com/modulith/workflow/workflows/service/Workflow3ExportStage.java`
- `src/main/java/com/modulith/workflow/workflows/service/Workflow3Service.java`
- `src/main/java/com/modulith/workflow/workflows/service/Workflow3TypeRequestService.java`
- `src/main/java/com/modulith/workflow/workflows/w1/ops/Workflow1ArtifactController.java`
- `src/main/java/com/modulith/workflow/workflows/w2/ops/Workflow2ArtifactController.java`
- `src/main/java/com/modulith/workflow/workflows/w3/ops/Workflow3ArtifactController.java`
- `src/test/java/com/modulith/workflow/integration/Workflow2IntegrationTest.java`
- `src/test/java/com/modulith/workflow/integration/Workflow3ArtifactDownloadIntegrationTest.java`
- `src/test/java/com/modulith/workflow/workflows/orchestration/FileStorageStageTest.java`
- `src/test/java/com/modulith/workflow/workflows/orchestration/Workflow1OrchestratorTest.java`
- `src/test/java/com/modulith/workflow/workflows/orchestration/Workflow2OrchestratorTest.java`
- `src/test/java/com/modulith/workflow/workflows/orchestration/Workflow3AckCoordinatorTest.java`
- `src/test/java/com/modulith/workflow/workflows/orchestration/Workflow3OrchestratorTest.java`
- `src/test/java/com/modulith/workflow/workflows/orchestration/Workflow3SendStageTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/ArtifactServiceTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/WorkflowAttemptServiceTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/WorkflowIngestionServiceTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/Workflow1ServiceTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/Workflow2ServiceTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/Workflow3ExportStageTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/Workflow3ServiceTest.java`
- `src/test/java/com/modulith/workflow/workflows/service/Workflow3TypeRequestServiceTest.java`
- `src/test/java/com/modulith/workflow/workflows/w3/ops/Workflow3ArtifactControllerTest.java`

## Follow-up TODOs
- None.
