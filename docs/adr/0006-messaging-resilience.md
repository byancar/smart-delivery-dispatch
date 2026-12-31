# ADR 0006 — Kafka delivery, location ingestion, and notifications

## Context

Delivery commands already record an outbox event in PostgreSQL. The demo needs durable publication and a dashboard connection that can recover after a disconnect.

## Decision

Use the optional Compose messaging overlay with a single KRaft broker and three partitions per topic. The outbox publishes to `delivery.events` keyed by delivery ID. Each worker claims only the oldest unpublished event per aggregate, using the aggregate version, creation time, and event ID as a stable order. An ACK timeout can result in a duplicate. PostgreSQL records each notification and its consumer deduplication key in the same transaction. Kafka commits the offset after that transaction succeeds.

Serialize notification position allocation inside the short insert transaction so every application instance can poll the same ordered feed. SSE is an invalidation signal. After receiving `ready`, clients fetch the operator snapshot and refresh affected deliveries as events arrive. Several offer events can share an aggregate version, so clients deduplicate by event ID and use the version to detect stale state. The snapshot covers all active deliveries and the 50 latest terminal deliveries.

Send GPS on `driver.location.updated` keyed by authenticated driver ID. In that envelope, the aggregate version is the sequence scoped to the location session. Redis applies the current session, sequence, and capture-time rules atomically. A Redis restart can retain data through AOF. The capture-time rule still applies, and fresh heartbeats rebuild a lost index.

## Tradeoffs

Publishing synchronously inside the delivery transaction would couple offer acceptance to Kafka availability. Publishing without ordering would require every consumer to resolve reordered delivery events. The selected worker holds only an outbox row lock during a bounded send. A single local broker and the notification position lock are suitable for the demo. Production retention, broker replication, and throughput validation belong to later work.
