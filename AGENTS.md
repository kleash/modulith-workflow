# AGENTS.md

This file provides **agent-specific instructions** for AI coding agents working on this repository.
It is intended to be read and followed **before making any change** to the codebase.

This project treats documentation and tests as **first-class artifacts**, not afterthoughts.

---

## 📌 Project Overview

- **Type:** Spring Boot Modulith application
- **Primary concerns:**
  - File-driven and event-driven workflows
  - Asynchronous processing with external systems
  - High resiliency, recoverability, and observability
  - Long-running workflow orchestration without Activiti
- **Core technologies:**
  - Java 17+, Spring Boot, Spring Modulith
  - Kafka
  - SFTP
  - S3-compatible object storage
  - Relational DB
  - Selenium for E2E regression testing

This repository is designed to be **understandable without reading the entire codebase**, primarily through documentation.

---

## 📘 Source of Truth (CRITICAL)

### `docs/system-playbook.md` is the canonical source of truth

All AI agents **MUST treat `docs/system-playbook.md` as authoritative**.

### Every change MUST:
1. **Update `system-playbook.md`**
2. Keep it **accurate, complete, and consistent** with the code
3. Reflect:
   - Architecture changes
   - Workflow behavior changes
   - Data model changes
   - API changes
   - Sequence changes
   - Error handling and resiliency behavior
   - Test coverage assumptions

If the documentation is not updated, the change is considered **incomplete**, even if the code compiles.

### IGNORE docs/resiliency-implementation folder completely. DO NOT READ docs/resiliency-implementation folder and files inside it.

---

## 🔁 Mandatory Documentation Discipline

Whenever you:
- add a feature
- modify a workflow
- change async behavior
- add/remove a stage
- change retry or failure handling
- introduce new config
- modify data schema
- change integration behavior

You **MUST update** the relevant sections in `system-playbook.md`, including (but not limited to):

- Feature list / behavior description
- Architecture diagrams (Mermaid where applicable)
- Workflow step descriptions
- State transitions
- Data model references
- API contracts
- Failure and recovery paths
- Testing expectations

The goal is:
> **A new AI agent should understand the system by reading the playbook alone.**

---

## 🧪 Tests Are Non-Optional

Every change must ensure:

- ✅ All unit tests pass
- ✅ All integration tests pass
- ✅ All E2E (Selenium) tests pass
- ✅ All scripts continue to work as expected

If a change **breaks or requires updating tests**, those updates are part of the task.

If a test is failing:
- Fix the implementation **or**
- Fix the test **and**
- Update the documentation to explain the new behavior

Tests must reflect **actual business behavior**, not just implementation details.

---

## ⚙️ Scripts Must Remain Functional

Even though scripts are not documented here in detail:

- Any change that impacts application startup, workflow execution, or demo flows
  **must not break existing scripts**
- If a script must change:
  - Update the script
  - Validate it runs successfully
  - Update `system-playbook.md` to reflect the change

Broken scripts indicate an incomplete change.

---

## 🧱 Code Structure Expectations

AI agents should respect:

- Modulith boundaries
- Clear separation of:
  - domain logic
  - orchestration logic
  - infrastructure adapters
- Configuration-driven behavior
- Idempotent and resumable processing
- Explicit state modeling

Avoid:
- Hidden side effects
- Hard-coded behavior
- Implicit workflow coupling
- “Magic” retries without documented behavior

---

## 🧠 Agent Working Rules (MANDATORY)

Before coding:
1. Read `AGENTS.md`
2. Read `docs/system-playbook.md`
3. Identify which sections of the playbook will need updates

While coding:
- Keep documentation changes in sync
- Keep tests green continuously

After coding:
- Re-read the playbook and ensure it reflects reality
- Ensure no test or script regressions
- Ensure behavior is explainable from documentation alone

---

## ❌ What AI Agents Should NOT Do

- Do not implement features without documenting them
- Do not change behavior silently
- Do not bypass tests
- Do not introduce undocumented workflow states
- Do not assume “someone else will update docs”

---

## ✅ Definition of Done (for AI Agents)

A change is considered **done** only when:

- Code is implemented
- Tests are passing
- Scripts are working
- `system-playbook.md` is updated and accurate
- A new agent could understand the change without reading the code
