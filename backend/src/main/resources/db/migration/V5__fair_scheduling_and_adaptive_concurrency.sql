ALTER TABLE tenants
    ADD COLUMN scheduler_weight INTEGER NOT NULL DEFAULT 1 CHECK (scheduler_weight > 0),
    ADD COLUMN max_in_flight INTEGER NOT NULL DEFAULT 20 CHECK (max_in_flight > 0);

ALTER TABLE endpoints
    ADD COLUMN concurrency_limit INTEGER NOT NULL DEFAULT 4 CHECK (concurrency_limit > 0),
    ADD COLUMN concurrency_success_streak INTEGER NOT NULL DEFAULT 0 CHECK (concurrency_success_streak >= 0);

ALTER TABLE deliveries ADD COLUMN retry_count INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0);
UPDATE deliveries SET retry_count = attempt_count;

CREATE TABLE delivery_scheduler_state (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    last_tenant_id UUID REFERENCES tenants(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO delivery_scheduler_state (id) VALUES (1);

CREATE INDEX deliveries_tenant_in_flight_idx
    ON deliveries (endpoint_id, status);
