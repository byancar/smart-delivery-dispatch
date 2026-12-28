# ADR 0004 — Dispatch deadlines and parallel offers

## Context

Local dispatch needs to recover deadlines after restarts and resolve competing decisions across backend processes. The PostgreSQL schema already contains assignment constraints, offer rounds, and a persisted next attempt.

## Decision

A worker claims up to 16 due deliveries per poll using `FOR UPDATE SKIP LOCKED`. Each claim and its changes run in a separate transaction. A round issues one offer by default and up to three when configured. The selector locks eligible drivers in UUID order with `FOR UPDATE OF d SKIP LOCKED`. It skips drivers locked by other transactions and checks active assignments again using a fresh snapshot while holding the selected driver locks. It then reads the database clock for the shared deadline. A rejection keeps the earliest pending sibling deadline, or schedules immediate processing when all siblings are terminal.

Acceptance locks the delivery, the driver, and then the offer. The conditional update checks `clock_timestamp()` after the locks. The first valid acceptance assigns the delivery and cancels pending siblings in one transaction. The driver lock serializes availability and capacity checks across deliveries. The existing partial unique indexes enforce the final constraints in PostgreSQL.

## Alternative

An in-memory deadline queue would require rebuilding timers after a restart and coordinating ownership across processes. A transaction that locks an entire batch would hold unrelated delivery locks until the slowest item completes.

## Consequences

The worker can recover directly from PostgreSQL after all backend processes stop. Each claimed delivery commits independently. The initial selector ordered eligible drivers by UUID. Several deliveries may offer work to the same driver, and capacity is enforced at acceptance. Stage 3 replaced the selector with Redis GEO and explainable ranking and added the bounded search window; see [ADR 0005](0005-location-ranking.md).
