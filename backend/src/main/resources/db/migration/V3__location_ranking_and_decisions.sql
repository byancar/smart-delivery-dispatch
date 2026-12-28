-- Stage 3: bounded geographic search and an auditable explanation of each decision.

ALTER TABLE deliveries
    ADD COLUMN search_deadline_at TIMESTAMPTZ,
    ADD COLUMN search_radius_m INTEGER,
    ADD COLUMN search_failure_reason TEXT;

UPDATE deliveries
SET search_deadline_at = created_at + INTERVAL '120 seconds',
    search_radius_m = 1000
WHERE search_deadline_at IS NULL OR search_radius_m IS NULL;

ALTER TABLE deliveries
    ALTER COLUMN search_deadline_at SET NOT NULL,
    ALTER COLUMN search_radius_m SET NOT NULL,
    ADD CONSTRAINT ck_deliveries_search_radius_positive CHECK (search_radius_m > 0);

CREATE INDEX idx_deliveries_searching_deadline
    ON deliveries (search_deadline_at)
    WHERE status = 'SEARCHING';

CREATE TABLE dispatch_attempts (
    id UUID PRIMARY KEY,
    delivery_id UUID NOT NULL REFERENCES deliveries (id),
    round INTEGER NOT NULL DEFAULT 0,
    radius_m INTEGER NOT NULL,
    outcome TEXT NOT NULL,
    detail TEXT,
    searched_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT ck_dispatch_attempts_round_non_negative CHECK (round >= 0),
    CONSTRAINT ck_dispatch_attempts_radius_positive CHECK (radius_m > 0),
    CONSTRAINT ck_dispatch_attempts_outcome CHECK (
        outcome IN ('OFFERED', 'NO_CANDIDATES', 'INDEX_UNAVAILABLE', 'WINDOW_EXHAUSTED')
    )
);

CREATE INDEX idx_dispatch_attempts_delivery
    ON dispatch_attempts (delivery_id, searched_at, id);

CREATE TABLE dispatch_candidates (
    id UUID PRIMARY KEY,
    attempt_id UUID NOT NULL REFERENCES dispatch_attempts (id) ON DELETE CASCADE,
    -- Deliberately no FK to drivers: an audit insert must not wait on a locked
    -- driver row or acquire a lock that could block dispatch's SKIP LOCKED path.
    driver_id UUID NOT NULL,
    eligible BOOLEAN NOT NULL,
    selected BOOLEAN NOT NULL DEFAULT FALSE,
    reason TEXT NOT NULL,
    ranking INTEGER,
    distance_m DOUBLE PRECISION,
    eta_pickup_s DOUBLE PRECISION,
    eta_dropoff_s DOUBLE PRECISION,
    prep_remaining_s DOUBLE PRECISION,
    idle_s DOUBLE PRECISION,
    score DOUBLE PRECISION,
    score_details JSONB,
    CONSTRAINT ck_dispatch_candidates_selected CHECK (NOT selected OR eligible),
    CONSTRAINT ck_dispatch_candidates_ranking_positive CHECK (ranking IS NULL OR ranking >= 1),
    CONSTRAINT ck_dispatch_candidates_score CHECK (
        score IS NULL OR (score >= 0 AND score <= 1)
    ),
    CONSTRAINT ck_dispatch_candidates_eligible_score CHECK (
        (eligible AND score IS NOT NULL AND ranking IS NOT NULL)
        OR (NOT eligible AND score IS NULL AND ranking IS NULL)
    ),
    CONSTRAINT uq_dispatch_candidates_attempt_driver UNIQUE (attempt_id, driver_id)
);

CREATE INDEX idx_dispatch_candidates_attempt
    ON dispatch_candidates (attempt_id, ranking, driver_id);
