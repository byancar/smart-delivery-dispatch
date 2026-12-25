# Progress log

[Português](progress.md)

## Stage 1 — Transactional delivery flow

- **Date:** 2026-12-25
- **Status:** Implemented and verified locally.
- **Decision:** [ADR 0003](adr/0003-demo-dispatch.en.md).
- **Files:** `backend/src/main/java/com/smartdelivery/dispatch/local/` implements the local API, identities, commands and worker. `V2__local_driver_credentials.sql` adds driver credential hashes. Spring configuration and Compose enable the optional demo profile. `LocalDeliveryFlowIT.java` verifies the HTTP and persistence behavior. `scripts/demo.py` runs the [walkthrough](demo.en.md).
- **Passed:** `./mvnw --batch-mode --no-transfer-progress verify` on Ubuntu WSL with Docker and PostgreSQL Testcontainers. Six tests passed, with zero failures, errors or skips.
- **Passed:** isolated `docker compose up -d --build --wait`. All three services became healthy, `/healthz` returned `ok` and the generated OpenAPI listed seven paths and the bearer scheme.
- **Passed:** `python3 scripts/demo.py --port 18088 --restart` produced SEARCHING → ASSIGNED → PICKED_UP → DELIVERED and replayed completion after restart. The integration test found one completion history row and one corresponding outbox event.
- **Blocked attempt:** Windows Maven Wrapper could not download Maven under the sandbox. The same Maven verification completed in WSL.
- **Pending:** two-instance concurrency, configurable parallel offers and failure cases T1–T6 are Stage 2. No load tests, native Windows Compose run or remote CI run was performed for this increment.
- **Next:** Stage 2 — contention, expiry and recovery. Extend the single-offer worker and validate concurrent decisions with two backends sharing one PostgreSQL database.
- **Interview question:** Why should offer acceptance check `clock_timestamp()` after acquiring the locks, and what would happen if it used PostgreSQL’s transaction timestamp?

## Stage 0 — Local foundation and mobile prototype

On 2026-12-24, Stage 0 delivered a Java 21 Spring Boot backend with Flyway, PostgreSQL, health checks, Docker Compose, Maven Wrapper and GitHub Actions. The React mobile prototype added simulated availability, offers, countdown, pickup, completion and navigation. CI run [51674439223](https://github.com/byancar/smart-delivery-dispatch/actions/runs/51674439223) passed on commit `250bd1c`. A clean checkout started the three services and passed four backend tests and six frontend tests. See [ADR 0001](adr/0001-fundacao-executavel.en.md), [ADR 0002](adr/0002-bootstrap-frontend-mobile.en.md) and the [original log](progress.md) for the verification history.
