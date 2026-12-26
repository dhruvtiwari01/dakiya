ALTER TABLE endpoint_secrets
    ADD COLUMN expires_at TIMESTAMPTZ,
    ADD COLUMN retired_at TIMESTAMPTZ;

ALTER TABLE events
    ADD COLUMN quarantined_at TIMESTAMPTZ,
    ADD COLUMN quarantine_reason TEXT;

ALTER TABLE deliveries DROP CONSTRAINT deliveries_status_check;
ALTER TABLE deliveries ADD CONSTRAINT deliveries_status_check
    CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'RETRY_WAIT', 'DEAD', 'PAUSED', 'CANCELLED'));

CREATE INDEX events_quarantined_tenant_idx ON events (tenant_id, quarantined_at DESC) WHERE quarantined_at IS NOT NULL;
CREATE INDEX endpoint_secrets_active_idx ON endpoint_secrets (endpoint_id, created_at DESC)
    WHERE retired_at IS NULL;
