ALTER TABLE workload_credential ADD COLUMN purpose text NOT NULL DEFAULT 'SCHEDULING'
    CHECK (purpose IN ('SCHEDULING', 'AUDIT'));
