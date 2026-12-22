-- Scheduling grants are deployment-policy decisions. This migration grants none.
INSERT INTO permissions (permission_code) VALUES
    ('scheduling.read'), ('scheduling.book'), ('scheduling.outcomes'),
    ('scheduling.resources'), ('scheduling.lookup');
