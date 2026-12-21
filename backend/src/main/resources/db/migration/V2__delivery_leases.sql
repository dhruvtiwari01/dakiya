ALTER TABLE deliveries
    ADD COLUMN lease_until TIMESTAMPTZ,
    ADD COLUMN lease_token UUID;

CREATE INDEX deliveries_expired_lease_idx
    ON deliveries (lease_until)
    WHERE status = 'PROCESSING';
