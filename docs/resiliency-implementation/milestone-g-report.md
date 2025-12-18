# Milestone G (Step 8 / M7) Implementation Report

## Summary
- Hardened ops-focused unit and integration tests, removing flaky sleeps and asserting validation/error paths for retries, repairs, backfills, and manual ACKs.
- Added deterministic integration coverage for W1 archive replay and SFTP resend scenarios.
- Expanded ops UI wiring (Angular + static test console) and Selenium E2E coverage for retry, repair, manual ACK, artifact download, and audit search.
- Fixed test profile security to inject OPS roles during Selenium runs.

## Commands Run
- `./mvnw -Dtest=Workflow1OpsControllerTest,Workflow2OpsControllerTest,Workflow3OpsControllerTest,Workflow3AckOpsControllerTest,DlqOpsControllerTest,Workflow3OpsServiceTest test` — PASS
- `./mvnw -Dtest=Workflow1IntegrationTest,Workflow2IntegrationTest,Workflow3IntegrationTest,DlqRedriveIntegrationTest test` — PASS
- `./mvnw -Dtest=SeleniumSmokeTest test -q` — FAIL (test security filter compilation error)
- `./mvnw -Dtest=SeleniumSmokeTest test -q` — PASS

## Key Code Snippets
- Not required.

## Changed Files
- `docs/ops/implementation-tracker.md`
- `docs/ops/milestone-g-report.md`
- `frontend/src/app/app.component.ts`
- `frontend/src/index.html`
- `src/main/java/com/modulith/workflow/platform/security/SecurityConfig.java`
- `src/main/resources/static/index.html`
- `src/test/java/com/modulith/workflow/e2e/SeleniumSmokeTest.java`
- `src/test/java/com/modulith/workflow/integration/Workflow1IntegrationTest.java`
- `src/test/java/com/modulith/workflow/integration/Workflow2IntegrationTest.java`
- `src/test/java/com/modulith/workflow/integration/Workflow3IntegrationTest.java`
- `src/test/java/com/modulith/workflow/ops/DlqOpsControllerTest.java`
- `src/test/java/com/modulith/workflow/workflows/w1/ops/Workflow1OpsControllerTest.java`
- `src/test/java/com/modulith/workflow/workflows/w2/ops/Workflow2OpsControllerTest.java`
- `src/test/java/com/modulith/workflow/workflows/w3/ops/Workflow3AckOpsControllerTest.java`
- `src/test/java/com/modulith/workflow/workflows/w3/ops/Workflow3OpsControllerTest.java`
- `src/test/java/com/modulith/workflow/workflows/w3/ops/Workflow3OpsServiceTest.java`

## Follow-up TODOs
- None.
