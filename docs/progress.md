# Progress log

## Stage 2 — Contention, expiry, and recovery

- **Date:** 2026-12-25.
- **Status:** Implemented and verified locally.
- **Files:** The backend local dispatch module now separates models, services, controllers, persistence, and the deadline worker. `application-demo.yml` and `compose.yaml` expose the offer count and timing settings. `DispatchConcurrencyIT.java` exercises the packaged backend in two Java processes. See [ADR 0004](adr/0004-concurrent-dispatch.md) and the [verification commands](demo.md#dispatch-rounds-and-concurrency).
- **Passed:** `make verify-all` in Ubuntu on WSL. Twelve backend integration tests and six frontend tests passed. The frontend production build succeeded.
- **Passed:** Isolated Compose startup and `python3 scripts/demo.py --port 18088 --restart` with `DEMO_PARALLEL_OFFERS=3`. The single-driver walkthrough completed and replayed after restart. The concurrency suite separately used two parallel offers with competing drivers.
- **Earlier attempt:** The first test build failed to infer the response type for two race calls. The test helper was given a concrete response type, and the full rerun passed.
- **Next:** Stage 3 adds location ingestion, geographic selection, ranking, and a bounded search window. Load tests remain a later stage.

| Case | Observed result |
|---|---|
| T1 | Two accept requests for one round returned 200 and 409. PostgreSQL contained one accepted offer and one assignment event. |
| T2 | One driver accepting two orders received one 200 and one 409. The other order stayed in search and a second driver accepted it. |
| T3 | Twenty requests sent across both processes returned the same successful response. One assignment, one history entry, and one idempotency row were recorded. |
| T4 | Reusing the same key for a different offer returned 409. The second offer and delivery were unchanged. |
| T5 | PostgreSQL showed the request blocked by a held delivery lock. After the deadline passed, releasing the lock produced 410 and no assignment. |
| T6 | Both processes stopped and restarted with an overdue round. Two old offers expired once, only one replacement round was created, and both old offers returned 410. Rejecting one new offer preserved the other offer's deadline. |

## Stage 1 — Transactional delivery flow

- **Date:** 2026-12-25
- **Status:** Implemented and verified locally.
- **Decision:** [ADR 0003](adr/0003-demo-dispatch.md).
- **Files:** `backend/src/main/java/com/smartdelivery/dispatch/local/` implements the local API, identities, commands and worker. `V2__local_driver_credentials.sql` adds driver credential hashes. Spring configuration and Compose enable the optional demo profile. `LocalDeliveryFlowIT.java` verifies the HTTP and persistence behavior. `scripts/demo.py` runs the [walkthrough](demo.md).
- **Passed:** `./mvnw --batch-mode --no-transfer-progress verify` on Ubuntu WSL with Docker and PostgreSQL Testcontainers. Six tests passed, with zero failures, errors or skips.
- **Passed:** isolated `docker compose up -d --build --wait`. All three services became healthy, `/healthz` returned `ok` and the generated OpenAPI listed seven paths and the bearer scheme.
- **Passed:** `python3 scripts/demo.py --port 18088 --restart` produced SEARCHING → ASSIGNED → PICKED_UP → DELIVERED and replayed completion after restart. The integration test found one completion history row and one corresponding outbox event.
- **Blocked attempt:** Windows Maven Wrapper could not download Maven under the sandbox. The same Maven verification completed in WSL.
- **Scope at the time:** The later Stage 2 work covers two-instance concurrency, configurable parallel offers, and cases T1–T6. No load tests or native Windows Compose run was performed for this stage.

## Stage 0 — Local foundation and mobile prototype

On 2026-12-24, Stage 0 delivered a Java 21 Spring Boot backend with Flyway, PostgreSQL, health checks, Docker Compose, Maven Wrapper and GitHub Actions. The React mobile prototype added simulated availability, offers, countdown, pickup, completion and navigation. CI run [51674439223](https://github.com/byancar/smart-delivery-dispatch/actions/runs/51674439223) passed on commit `250bd1c`. A clean checkout started the three services and passed four backend tests and six frontend tests. See [ADR 0001](adr/0001-executable-foundation.md) and [ADR 0002](adr/0002-mobile-prototype.md) for the decision history.

## English standardization

The documentation, driver prototype, CI labels, and command output use English. Both README editions link to a single English walkthrough, progress log, and set of ADRs. The applied Flyway migration retains its original content and checksum.

`make verify-all` passed in Ubuntu on WSL, including six backend integration tests, six frontend tests, and the production build. The mobile preview was captured from the production build in Chrome at a 390 × 844 viewport.
