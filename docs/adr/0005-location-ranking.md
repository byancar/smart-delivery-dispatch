# ADR 0005 — Redis GEO locations and explainable ranking

## Context

Stage 2 selected online drivers in UUID order. Stage 3 needs a geographic index, a reproducible ranking, an explainable decision trail, and a simulator that reproduces the A/B/C reference scenario. Locations are ephemeral and must never outlive their validity window; driver availability, assignment capacity, and offer deadlines remain durable PostgreSQL rules.

## Decision

### Location index

Use Redis GEO for one configured city keyspace per deployment (`sao-paulo` by default), with an auxiliary sorted set scored by `capturedAt` and a metadata hash. All four keys share a hash tag so the Lua scripts can change them together. `GEOADD`, sequence checks, freshness checks, sorted-set expiry and metadata updates run in one script, both during ingestion and when reading a radius. Positions older than 30 seconds or more than 5 seconds in the future are rejected. A sequence that is not strictly newer than the accepted sequence in the same session is returned as `OUT_OF_ORDER` and does not rewrite the sorted-set score, so a duplicate cannot renew validity. Reading a radius also removes stale, future-invalid, or session-mismatched entries and rechecks the capture time.

PostgreSQL remains authoritative for `online`, `session_id`, driver `version`, vehicle, capacity and offer history. Availability changes bump `drivers.version` and synchronize the Redis session generation while holding the driver row lock. A location write carries the generation read from PostgreSQL. A newer generation can replace an older session; an older generation cannot overwrite it, even if the HTTP requests arrive out of order. State-changing driver updates also bump `version`, and the next GPS write refreshes the generation without clearing the same session. If the Redis keyspace is lost, the next fresh GPS can seed the session again from the authoritative row; an old location is never offered without a new GPS.

Availability and location requests that cannot reach Redis fail with HTTP 503 or a structured error instead of pretending a location was accepted. During dispatch, an index error records `INDEX_UNAVAILABLE`, keeps the current radius, and schedules a technical retry. It is not recorded as an empty area.

### Candidate selection

The worker locks the due delivery, expires terminal offers and returns if any sibling is still pending. It then starts at the persisted `search_radius_m` and walks the configured radii (1, 2, 3, 5 and 8 km by default) in the same transaction. For each radius Redis returns fresh candidates ordered by distance. The worker locks those drivers in UUID order with `FOR UPDATE SKIP LOCKED`, then rechecks online state, current session, vehicle, active delivery, prior offers and freshness. This keeps lock order consistent with acceptance and prevents locked drivers from delaying available ones.

The first 30 database-eligible candidates are scored. The pure `DispatchScoring` function implements the five weighted terms in section 7 with weights version `score-v1`: total time 0.40, synchrony 0.25, empty distance 0.15, idle 0.15 and route 0.05. It uses seconds and metres, clamps each normalized term, computes with `double` precision and does not round before sorting. Ties are resolved by higher idle time and then UUID. The best candidate, or the best configured parallel count, receives an offer. The local route estimator uses Haversine distance and configurable average speed per vehicle; Stage 3 does not call an external router. An external adapter must fall back to this estimate and record degradation when one is introduced.

Every radius attempt is persisted in `dispatch_attempts`, and every candidate considered is persisted in `dispatch_candidates` with reason, distance, inputs, rank, score and the full component breakdown. Exclusions (`OFFLINE`, `SESSION_MISMATCH`, `STALE_LOCATION`, `VEHICLE_MISMATCH`, `DRIVER_BUSY`, `ALREADY_TRIED`, `LOCKED_BY_OTHER_DISPATCH`, `ELIGIBLE_LIMIT`) and unselected eligible candidates (`NOT_SELECTED`) are visible to the operator in `GET /api/v1/dispatch/{id}/decisions`. Audit rows deliberately keep a plain `driver_id` without a foreign key: an audit insert must not acquire a lock on a driver that the current dispatch skipped. Offers store the chosen candidate's score and component JSON as well.

If no eligible candidate exists at a radius, the worker records the attempt and advances immediately. At the last radius it retries at a configurable interval while the 120-second search window remains. When the deadline arrives, the delivery moves to `FAILED`, history records `SEARCH_WINDOW_EXHAUSTED`, and the outbox receives `DeliverySearchFailed`. Offers are short-lived; an expired offer produces `OfferExpired` and only opens a new round when no sibling is pending.

### Simulator

`com.smartdelivery.dispatch.simulator` is a pure-Java, standalone simulation module. It uses a seed only for stable identifiers, the same `DispatchScoring` function as the worker, and a `SimulationClock` controlled by callers. Its reference driver inputs are the section 7 values (A: 300 m, 480 s pickup, 120 s idle; B: 800 m, 180 s, 600 s; C: 1200 m, 300 s, 1200 s), with 300 seconds of preparation, 900 seconds to dropoff and zero detour. Starting at 2 km yields C (0.7942), B (0.7183), A (0.6510). Successive rejections produce C, then B, then A; expiry is driven by advancing the clock, not by sleeping. The CLI prints the ranking and each term. The HTTP script `scripts/location_demo.py` separately exercises the real API with three motorcycles, local speeds and the 2 km initial radius; its scores depend on real elapsed time, but its order and explanation match the reference.

## Alternatives

- **PostgreSQL-only location queries:** simpler infrastructure, but it discards the Redis GEO/H3 seam required by the roadmap and makes the scale comparison less useful.
- **Redis key TTL or one command per value:** key TTL cannot expire members independently, and separate commands allow GEO/metadata mismatches under concurrent requests. The Lua scripts make the update and validity check atomic.
- **Sort candidates by distance only:** it misses the explicit synchrony, idle-time and empty-distance tradeoff. A closer driver can lose to one who is more aligned with preparation time.
- **Expose ranking only in logs:** logs are hard to query and do not preserve exclusion reasons or the exact weights version. The audit tables tie the explanation to the persisted round.
- **Compute external routes under database locks:** slow network calls would widen the critical section. Stage 3 keeps routing local and synchronous; later external calls need a reservation/version protocol.

## Consequences

Stage 3 adds Redis 7.4.12 to Compose and Testcontainers, with an append-only named volume and a health dependency. Redis loss can temporarily make location ingestion unavailable; durable delivery state and deadlines remain in PostgreSQL, and fresh GPS re-seeds the index. Cross-store writes cannot be atomic between PostgreSQL and Redis: PostgreSQL checks on locked drivers remain the correctness authority, while Redis is the candidate index, so a crash between the two writes can delay a candidate until the next fresh GPS but cannot create an ineligible assignment. The audit tables grow with every attempt and need retention work before production-scale load tests. Geographic H3 comparison, Kafka, SSE and the operator dashboard remain later stages.
