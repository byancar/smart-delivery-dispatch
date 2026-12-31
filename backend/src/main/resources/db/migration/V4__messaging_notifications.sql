CREATE INDEX idx_outbox_unpublished_aggregate
    ON outbox (aggregate_id, aggregate_version, created_at, event_id)
    WHERE published_at IS NULL;

CREATE TABLE dispatch_notifications (
    position BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    delivery_id UUID NOT NULL,
    aggregate_version BIGINT NOT NULL,
    type TEXT NOT NULL
);
