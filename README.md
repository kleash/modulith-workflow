# Modulith Workflow Platform

Spring Boot Modulith application orchestrating three file-driven workflows with SFTP ingress/egress, Kafka messaging, MinIO object storage, MySQL, and an Angular monitoring UI. The platform emphasises idempotent, recoverable, and observable processing without a BPMN engine.

## Documentation Source of Truth
- `docs/system-playbook.md` is authoritative for architecture, workflows, data model, interfaces, failure handling, and tests. Keep it in sync with any change.
- Operational recovery blueprint and runbooks live in `docs/ops/`.

## Workflows (overview)
- **Workflow 1:** SDW file ➜ SFTP ➜ S3 ➜ transform ➜ outbound to Fide SFTP with SLA alert if missing by cutoff.
- **Workflow 2:** MX trade-type file ➜ archive to S3 ➜ parse and upsert trade types ➜ alerts on failure/partials.
- **Workflow 3:** Fide trade file ➜ archive ➜ enrich missing types via SDW over Kafka ➜ send trades to Murex Kafka ➜ async ACKs ➜ export ACKed trades back to Fide SFTP.

## Prerequisites
- JDK 17+, Maven (wrapper provided), Docker Compose, and `npm` (for the Angular dev server).
- Local ports: MySQL 3306, Kafka 9092, MinIO 9000, SFTP 2222, API 8080, UI 4200 (defaults from `docker-compose.yml`/scripts).

## Getting Started (local dev)
1) Bring up infrastructure and the app: `./scripts/start.sh`  
   - Uses `dev` profile with local-friendly defaults, builds the backend, and starts the Angular dev server when `npm` is available.
2) Seed sample files: `./scripts/seed.sh`
3) Run the demo flow (drops sample files and auto-sends Kafka ACKs when Kafka is up): `./scripts/demo.sh`
4) Stop everything: `./scripts/stop.sh` (use `./scripts/reset.sh` to remove volumes and logs)

Logs live under `logs/` (backend/frontend). SFTP inboxes are under `data/sftp/inbound/{sdw|mx|fide}`; outbound Fide files land in `data/sftp/outbound/fide`.

## Testing
- Unit + integration: `./scripts/test.sh` (runs `mvn verify` with Jacoco gate)
- Selenium smoke: `./scripts/test-e2e.sh`

## Project Layout
- `src/` Spring Modulith modules (`platform`, `sftp`, `storage`, `kafka-messaging`, `trade`, `alerts`, `workflows`, `api`, `ui` backend config)
- `frontend/` Angular monitoring UI
- `docs/` System playbook and ops guides (canonical docs)
- `scripts/` Helper scripts for local dev, demo, tests
- `data/` Local SFTP and storage folders, `logs/` runtime logs

## Contributing
- Follow Modulith boundaries and idempotent, configuration-driven patterns.
- Update `docs/system-playbook.md` with any behavioral, architectural, or schema change; keep tests and scripts green.
