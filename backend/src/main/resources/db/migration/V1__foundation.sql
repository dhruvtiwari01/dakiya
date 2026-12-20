CREATE TABLE tenants (
    id UUID PRIMARY KEY,
    name TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE api_keys (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    key_hash BYTEA NOT NULL UNIQUE,
    name TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at TIMESTAMPTZ
);
CREATE INDEX api_keys_tenant_active_idx ON api_keys (tenant_id, revoked_at);

CREATE TABLE endpoints (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    url TEXT NOT NULL,
    description TEXT,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX endpoints_tenant_enabled_idx ON endpoints (tenant_id, enabled);

CREATE TABLE endpoint_secrets (
    id UUID PRIMARY KEY,
    endpoint_id UUID NOT NULL REFERENCES endpoints(id),
    encrypted_secret BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX endpoint_secrets_endpoint_created_idx ON endpoint_secrets (endpoint_id, created_at DESC);

CREATE TABLE events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    idempotency_key TEXT NOT NULL,
    event_type TEXT NOT NULL,
    ordering_key TEXT,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT events_tenant_idempotency_unique UNIQUE (tenant_id, idempotency_key)
);
CREATE INDEX events_tenant_created_idx ON events (tenant_id, created_at DESC);

CREATE TABLE deliveries (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL REFERENCES events(id),
    endpoint_id UUID NOT NULL REFERENCES endpoints(id),
    status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'RETRY_WAIT', 'DEAD')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    next_attempt_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT deliveries_event_endpoint_unique UNIQUE (event_id, endpoint_id)
);
CREATE INDEX deliveries_claim_idx ON deliveries (status, next_attempt_at, created_at);
CREATE INDEX deliveries_endpoint_status_idx ON deliveries (endpoint_id, status);

CREATE TABLE delivery_attempts (
    id UUID PRIMARY KEY,
    delivery_id UUID NOT NULL REFERENCES deliveries(id),
    attempt_number INTEGER NOT NULL CHECK (attempt_number > 0),
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ,
    status_code INTEGER,
    latency_ms BIGINT CHECK (latency_ms IS NULL OR latency_ms >= 0),
    error_type TEXT,
    error_message TEXT,
    CONSTRAINT delivery_attempt_number_unique UNIQUE (delivery_id, attempt_number)
);
CREATE INDEX delivery_attempts_delivery_started_idx ON delivery_attempts (delivery_id, started_at DESC);
