ALTER TABLE tenants
    ADD COLUMN is_demo BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN expires_at TIMESTAMPTZ,
    ADD COLUMN inbox_token TEXT;

UPDATE tenants SET inbox_token = replace(gen_random_uuid()::text, '-', '') WHERE inbox_token IS NULL;

ALTER TABLE tenants ALTER COLUMN inbox_token SET NOT NULL;
CREATE UNIQUE INDEX tenants_inbox_token_unique ON tenants (inbox_token);
CREATE INDEX tenants_demo_expiry_idx ON tenants (expires_at) WHERE is_demo;

CREATE TABLE inbox_requests (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    headers JSONB NOT NULL,
    body TEXT NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX inbox_requests_tenant_received_idx ON inbox_requests (tenant_id, received_at DESC, id DESC);
