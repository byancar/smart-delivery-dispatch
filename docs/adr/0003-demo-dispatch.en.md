# ADR 0003 — Transactional dispatch in the demo profile

[Português](0003-demo-dispatch.md)

## Context

Stage 1 needs to issue an offer and resume the workflow after a restart. Geographic location and parallel offers arrive in later stages.

## Decision

Persist the next deadline in PostgreSQL and process one eligible delivery per worker transaction in the `demo` profile. The initial selector uses UUID order and picks the first online driver with an eligible vehicle and no active delivery. Acceptance locks the delivery, driver and offer in that order, then checks the database clock during the update.

The operator credential comes from the environment. The operator generates each driver's credential at registration and the server binds its hash to the assigned driver ID. The request hash and idempotent response commit alongside the business changes.

## Alternative

An in-memory timer would simplify scheduling and would need to reconstruct deadlines from the database at startup. Selecting the candidate during delivery creation would couple dispatch to the incoming order and leave deliveries created with all drivers offline without a first offer.

## Consequence

Deliveries, offers, deadlines, history, responses and the outbox survive a restart. The profile creates one offer per round. A delivery without candidates stays in search and is retried in five seconds. The global search limit and geographic ranking belong to later stages. Compose publishes the profile API on loopback.
