# Milestone H (Step 9) Implementation Report

## Summary
- Added `demo-recovery.sh` to exercise ops recovery scenarios end-to-end with JWT auth and failure exit codes.
- Refreshed ops/demo scripts to set JWT defaults, align cron settings, and prepare SFTP export directories.
- Updated local compose to expose Fide export user for workflow3 outbound.

## Commands Run
- `./scripts/start.sh` — PASS
- `./scripts/demo-recovery.sh` — PASS
- `./scripts/stop.sh` — PASS

## Key Code Snippets
- Not required.

## Changed Files
- `docker-compose.yml`
- `scripts/demo.sh`
- `scripts/demo-recovery.sh`
- `scripts/start.sh`
- `scripts/stop.sh`
- `src/main/java/com/modulith/workflow/platform/config/PlatformConfig.java`
- `src/main/resources/application.yml`

## Follow-up TODOs
- None.
