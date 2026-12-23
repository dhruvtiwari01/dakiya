ALTER TABLE deliveries
    DROP CONSTRAINT deliveries_event_endpoint_unique;

ALTER TABLE deliveries
    ADD COLUMN replayed_from UUID REFERENCES deliveries(id);

CREATE INDEX deliveries_replay_parent_idx
    ON deliveries (replayed_from, created_at DESC)
    WHERE replayed_from IS NOT NULL;
