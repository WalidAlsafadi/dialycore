-- Temporary credentials must be replaced by their owner before the account can use any permission.
ALTER TABLE staff_accounts
    ADD COLUMN password_change_required BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN password_changed_at TIMESTAMPTZ,
    ADD COLUMN job_title VARCHAR(80),
    ADD COLUMN department VARCHAR(80);
