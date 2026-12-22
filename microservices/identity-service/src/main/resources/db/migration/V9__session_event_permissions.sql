-- These permissions require explicit assignment. No role or staff grant is seeded.
INSERT INTO permissions (permission_code) VALUES
    ('treatment.session-events.read'), ('treatment.session-events.record');
