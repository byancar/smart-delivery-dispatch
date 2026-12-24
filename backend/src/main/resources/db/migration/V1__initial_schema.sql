-- Fundação do MVP. As regras de negócio serão implementadas nas etapas seguintes.
-- Todos os instantes usam timestamptz; a aplicação configura a sessão em UTC.

CREATE TABLE drivers (
    id UUID PRIMARY KEY,
    vehicle TEXT NOT NULL,
    online BOOLEAN NOT NULL DEFAULT FALSE,
    session_id UUID,
    idle_since TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_drivers_vehicle CHECK (vehicle IN ('BICYCLE', 'MOTORCYCLE', 'CAR')),
    CONSTRAINT ck_drivers_version_non_negative CHECK (version >= 0)
);

CREATE TABLE deliveries (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    driver_id UUID REFERENCES drivers (id),
    status TEXT NOT NULL,
    pickup_lat DOUBLE PRECISION NOT NULL,
    pickup_lon DOUBLE PRECISION NOT NULL,
    dropoff_lat DOUBLE PRECISION NOT NULL,
    dropoff_lon DOUBLE PRECISION NOT NULL,
    required_vehicle TEXT NOT NULL DEFAULT 'ANY',
    ready_at TIMESTAMPTZ NOT NULL,
    round INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_deliveries_order_id UNIQUE (order_id),
    CONSTRAINT ck_deliveries_status CHECK (
        status IN ('SEARCHING', 'ASSIGNED', 'PICKED_UP', 'DELIVERED', 'FAILED', 'CANCELLED')
    ),
    CONSTRAINT ck_deliveries_required_vehicle CHECK (
        required_vehicle IN ('ANY', 'BICYCLE', 'MOTORCYCLE', 'CAR')
    ),
    CONSTRAINT ck_deliveries_pickup_lat CHECK (pickup_lat BETWEEN -90 AND 90),
    CONSTRAINT ck_deliveries_pickup_lon CHECK (pickup_lon BETWEEN -180 AND 180),
    CONSTRAINT ck_deliveries_dropoff_lat CHECK (dropoff_lat BETWEEN -90 AND 90),
    CONSTRAINT ck_deliveries_dropoff_lon CHECK (dropoff_lon BETWEEN -180 AND 180),
    CONSTRAINT ck_deliveries_round_non_negative CHECK (round >= 0),
    CONSTRAINT ck_deliveries_version_non_negative CHECK (version >= 0),
    CONSTRAINT ck_deliveries_active_driver CHECK (
        status NOT IN ('ASSIGNED', 'PICKED_UP') OR driver_id IS NOT NULL
    )
);

-- A regra "um entregador, no máximo uma entrega ativa" não depende do Java.
CREATE UNIQUE INDEX uq_driver_active_delivery
    ON deliveries (driver_id)
    WHERE status IN ('ASSIGNED', 'PICKED_UP');

CREATE INDEX idx_deliveries_dispatch_due
    ON deliveries (next_attempt_at)
    WHERE status = 'SEARCHING';

CREATE TABLE offers (
    id UUID PRIMARY KEY,
    delivery_id UUID NOT NULL REFERENCES deliveries (id),
    driver_id UUID NOT NULL REFERENCES drivers (id),
    round INTEGER NOT NULL,
    status TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    score DOUBLE PRECISION NOT NULL,
    score_details JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_offers_round_positive CHECK (round >= 1),
    CONSTRAINT ck_offers_status CHECK (
        status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'CANCELLED')
    ),
    CONSTRAINT ck_offers_score CHECK (score >= 0 AND score <= 1),
    CONSTRAINT uq_offers_delivery_round_driver UNIQUE (delivery_id, round, driver_id)
);

-- Uma entrega tem no máximo um responsável por rodada, mesmo sob concorrência.
CREATE UNIQUE INDEX uq_accepted_offer_per_round
    ON offers (delivery_id, round)
    WHERE status = 'ACCEPTED';

CREATE INDEX idx_offers_pending_expires_at
    ON offers (expires_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_offers_pending_driver
    ON offers (driver_id)
    WHERE status = 'PENDING';

CREATE TABLE delivery_history (
    id UUID PRIMARY KEY,
    delivery_id UUID NOT NULL REFERENCES deliveries (id),
    actor_id UUID,
    from_status TEXT,
    to_status TEXT NOT NULL,
    reason TEXT,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_delivery_history_from_status CHECK (
        from_status IS NULL
        OR from_status IN ('SEARCHING', 'ASSIGNED', 'PICKED_UP', 'DELIVERED', 'FAILED', 'CANCELLED')
    ),
    CONSTRAINT ck_delivery_history_to_status CHECK (
        to_status IN ('SEARCHING', 'ASSIGNED', 'PICKED_UP', 'DELIVERED', 'FAILED', 'CANCELLED')
    )
);

CREATE INDEX idx_delivery_history_delivery
    ON delivery_history (delivery_id, occurred_at);

CREATE TABLE idempotency_keys (
    actor_id UUID NOT NULL,
    operation TEXT NOT NULL,
    key TEXT NOT NULL,
    request_hash TEXT NOT NULL,
    http_status SMALLINT,
    response_body JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (actor_id, operation, key),
    CONSTRAINT ck_idempotency_http_status CHECK (
        http_status IS NULL OR http_status BETWEEN 100 AND 599
    ),
    CONSTRAINT ck_idempotency_response_complete CHECK (
        (http_status IS NULL) = (response_body IS NULL)
    )
);

CREATE TABLE outbox (
    event_id UUID PRIMARY KEY,
    aggregate_id UUID NOT NULL,
    aggregate_version BIGINT NOT NULL,
    type TEXT NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMPTZ,
    CONSTRAINT ck_outbox_aggregate_version_positive CHECK (aggregate_version >= 1),
    CONSTRAINT ck_outbox_attempts_non_negative CHECK (attempts >= 0)
);

CREATE INDEX idx_outbox_unpublished_due
    ON outbox ((COALESCE(next_retry_at, created_at)))
    WHERE published_at IS NULL;

CREATE TABLE processed_events (
    consumer_name TEXT NOT NULL,
    event_id UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (consumer_name, event_id)
);
