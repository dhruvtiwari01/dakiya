CREATE INDEX deliveries_processing_status_idx
    ON deliveries (event_id)
    WHERE status = 'PROCESSING';
