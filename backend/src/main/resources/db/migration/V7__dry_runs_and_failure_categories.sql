ALTER TABLE delivery_attempts ADD COLUMN failure_category TEXT;
UPDATE delivery_attempts SET failure_category = CASE
    WHEN status_code = 429 THEN 'HTTP_429'
    WHEN status_code BETWEEN 300 AND 399 THEN 'REDIRECT'
    WHEN status_code BETWEEN 400 AND 499 THEN 'HTTP_4XX'
    WHEN status_code >= 500 THEN 'HTTP_5XX'
    WHEN error_type = 'DNS' THEN 'DNS'
    WHEN error_type = 'TLS' THEN 'TLS'
    WHEN error_type = 'TIMEOUT' THEN 'TIMEOUT'
    WHEN error_type = 'WORKER_CRASH' THEN 'TIMEOUT'
    WHEN error_type = 'UNSAFE_ENDPOINT' THEN 'BLOCKED_URL'
    WHEN error_type IS NOT NULL THEN 'CONNECTION_REFUSED'
    ELSE NULL
END;
CREATE INDEX delivery_attempts_failure_category_idx
    ON delivery_attempts (failure_category, finished_at DESC)
    WHERE failure_category IS NOT NULL;

CREATE TABLE dry_runs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    event_count INTEGER NOT NULL CHECK (event_count BETWEEN 0 AND 50)
);
CREATE INDEX dry_runs_tenant_created_idx ON dry_runs (tenant_id, created_at DESC);

CREATE TABLE dry_run_results (
    id UUID PRIMARY KEY,
    dry_run_id UUID NOT NULL REFERENCES dry_runs(id) ON DELETE CASCADE,
    event_id UUID NOT NULL,
    status_code INTEGER,
    latency_ms BIGINT NOT NULL CHECK (latency_ms >= 0),
    failure_category TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX dry_run_results_run_idx ON dry_run_results (dry_run_id, created_at, id);
