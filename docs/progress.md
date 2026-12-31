# Progress log

## Stage 4 — Messaging and resilience

- **Status:** Implemented and verified locally on 2026-12-31. See [ADR 0006](adr/0006-messaging-resilience.md) and the [walkthrough](demo.md#kafka-messaging-and-recovery).
- **Implementation:** The Compose overlay adds a single Kafka KRaft broker. The backend publishes the PostgreSQL outbox in aggregate order, consumes GPS through the existing Redis policy, persists deduplicated notifications, and exposes authenticated SSE, a dashboard snapshot, and messaging metrics.
- **Passed:** make verify-all in Ubuntu WSL. All 39 backend tests (11 unit and 28 integration), six frontend tests, and the production build passed.
- **Passed:** The isolated Compose stack became healthy. The transactional HTTP script completed with idempotent replay. The ranking script produced C → B → A and finished DELIVERED by A. Actuator exposed outbox count, outbox age, and Kafka consumer lag.
- **Corrected during verification:** Restarting the Redis test container changed its published port in the local Docker environment. The test now restarts the Redis process inside the container and verifies that its run ID changes while the endpoint stays stable.
- **Next:** Connect the React operator dashboard to the snapshot and SSE interfaces, then verify the browser workflow.

| Case | Observed result |
|---|---|
| T7 | Rolling back after broker ACK left the outbox record pending. Restart published the same event ID again, with one persisted notification. |
| T8 | Acceptance returned 200 and persisted ASSIGNED while Kafka was paused. GPS returned 503. The assignment event published and produced one notification after recovery. |
| T9 | After consuming 12, 10, 12 and a fix from the previous session, the indexed position retained sequence 12 and its original capture time. |
| T10 | The Redis process restarted after the fix expired. The dispatch recorded NO_CANDIDATES, then offered after a fresh fix. |
| SSE and dead letters | Missing and driver credentials received 401 and 403. An operator recovered a missed delivery from the snapshot. A malformed location event reached the dead-letter topic with its original key and payload. |


## Stage 3 — Location, ranking, and explainable selection

- **Date:** 2026-12-28.
- **Status:** Implemented and verified locally.
- **Decision:** [ADR 0005](adr/0005-location-ranking.md).
- **Files:** Redis GEO ingestion and validity live in `RedisGeoLocationIndex`, `LocationService` and `LocationPolicy`. The pure scoring function is `DispatchScoring`; `SimulatedRouteEstimator` supplies local Haversine ETAs with configurable speeds. `DispatchRounds` now performs radius search, database eligibility checks, ranking, the 120-second window and technical retry. `V3__location_ranking_and_decisions.sql` adds the search fields, `dispatch_attempts` and `dispatch_candidates`. The operator route is `GET /api/v1/dispatch/{id}/decisions`; drivers use `PUT /api/v1/drivers/me/location`. The seeded `simulator` package and its CLI are pure Java. `scripts/location_demo.py` runs the reference order through the HTTP API; `scripts/demo.py` now sends a first GPS fix. Compose adds Redis 7.4.12 with an append-only volume, and both READMEs and [the demo guide](demo.md) describe the new flow.
- **Passed backend:** `./mvnw --batch-mode --no-transfer-progress verify` in Ubuntu WSL with Docker, PostgreSQL 17.6 and Redis 7.4.12 Testcontainers. **33 backend tests passed** with zero failures, errors or skips: 11 unit tests (4 scoring, 2 location policy, 5 simulator) and 22 integration tests (4 platform, 11 concurrency, 2 transactional flow, 5 location/ranking).
- **Passed frontend:** `make verify-web` in the pinned Node 24 container. Six frontend tests passed and the production build succeeded; the mobile prototype remains its own in-memory simulation.
- **Passed Compose:** demo profile restarted with `DEMO_INITIAL_RADIUS_M=2000`; PostgreSQL, Redis, backend and frontend became healthy. `python3 scripts/demo.py --port 8088 --restart` completed the transactional flow and replayed completion after restart. `python3 scripts/location_demo.py --port 8088` produced C → B → A offers and finished `DELIVERED` by A. The first ranking was C 0.7166, B 0.7108, A 0.7035 with component contributions printed for each candidate; the API-era numbers vary slightly with elapsed preparation and idle time.
- **Passed simulator:** `java -cp target/classes com.smartdelivery.dispatch.simulator.controller.SimulationCli --seed 42` printed C 0.794167 > B 0.718333 > A 0.651042 after successive rejections and ended `ASSIGNED`. Unit tests also advance its controlled clock through expiry and the 120-second window.
- **Passed API contract:** `/v3/api-docs` listed nine business paths and the `demoBearer` scheme, including `PUT /drivers/me/location` and `GET /dispatch/{id}/decisions`. Driver-role checks remain enforced for location; decisions require the operator role.
- **Corrected during Stage 3:** the first full build failed because test cleanup truncated `deliveries` before the new FK tables; cleanup now includes `dispatch_candidates` and `dispatch_attempts`. The locked-driver concurrency test then exposed that a `dispatch_candidates.driver_id` FK tried to lock the driver row during audit insertion and defeated `SKIP LOCKED`; the audit table deliberately keeps the ID without that FK. `DispatchConcurrencyIT.lockedDriverDoesNotDelayOffersToAvailableDrivers` passes and remains the regression check.
- **Scope:** routing is the deterministic local estimator; no external router, H3 comparison, Kafka, SSE, operator dashboard or load test is included in Stage 3. Redis outage and recovery are covered at the index boundary; Stage 4 still owns broker-backed durability and the T7–T10 acceptance matrix.
- **Next:** Stage 4 adds the Kafka outbox publisher, location consumer, notifications, authenticated SSE and the chaos checks T7–T10. Load tests remain Stage 6.

| Case | Observed result |
|---|---|
| A/B/C ranking | With the 2 km start, the API and the pure simulator ranked C > B > A. C's synchrony and idle-time contributions overcame its larger empty distance. Rejecting C offered B; rejecting B offered A; A was delivered. |
| No valid GPS | An online driver without a fix received no offer. All radii produced `NO_CANDIDATES`; after the configured deadline the delivery became `FAILED` with `SEARCH_WINDOW_EXHAUSTED` and one `DeliverySearchFailed` event. |
| Old, duplicate, or out-of-order GPS | Stale (>30 s), future (>5 s), lower-sequence and duplicate fixes returned `applied:false`; the accepted sequence 12 location and its capture score stayed unchanged. |
| Session change | A fix carrying the previous session was ignored. A new session with a fresh sequence replaced the indexed position; eligibility also rechecks the session in PostgreSQL. |
| Radius expansion | A driver at 1.5 km was absent in the 1 km attempt (`NO_CANDIDATES`) and offered in the next 2 km attempt of the same dispatch. |
| Redis outage | A paused Redis produced `INDEX_UNAVAILABLE` attempts with the radius still at 1 km. After Redis resumed, the next retry offered without expanding the radius. |

## Stage 2 — Hardening follow-up

- **Date:** 2026-12-28.
- **Status:** Implemented in commit `bbd4a95` and verified together with Stage 3 on 2026-12-28.
- **Files:** `LocalDispatchService`, `LocalDispatchController`, `LocalDispatchErrors`, `DispatchRepository`, `DispatchRounds`, and `DispatchConcurrencyIT`. The state-machine cancellation path now records manual support after pickup, the selector locks candidate drivers and rechecks active assignments from a fresh snapshot, and malformed dates and numeric enums return structured HTTP 400 responses.
- **Passed:** The full Stage 3 run above includes the expanded concurrency suite: competing acceptances, key reuse, locked-driver skip, expiry during contention, cancellation races, manual support after pickup, and structured HTTP 400 responses.
- **Next:** The selector now uses Redis GEO and the score function; see Stage 3.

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
