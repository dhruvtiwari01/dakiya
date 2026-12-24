ALTER TABLE endpoints
    ADD COLUMN rate_limit_capacity INTEGER NOT NULL DEFAULT 100 CHECK (rate_limit_capacity > 0),
    ADD COLUMN rate_limit_per_second DOUBLE PRECISION NOT NULL DEFAULT 10 CHECK (rate_limit_per_second > 0);

CREATE TABLE endpoint_circuit_breakers (
    endpoint_id UUID PRIMARY KEY REFERENCES endpoints(id) ON DELETE CASCADE,
    state TEXT NOT NULL DEFAULT 'CLOSED' CHECK (state IN ('CLOSED', 'OPEN', 'HALF_OPEN')),
    consecutive_failures INTEGER NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0),
    opened_until TIMESTAMPTZ,
    probe_until TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX deliveries_endpoint_order_idx ON deliveries (endpoint_id, status, created_at, id);
CREATE INDEX events_order_key_created_idx ON events (ordering_key, created_at, id) WHERE ordering_key IS NOT NULL;
