-- Assignments require an approved deployment policy.
INSERT INTO permissions (permission_code) VALUES
    ('patient.lifecycle.read'), ('patient.lifecycle.write'),
    ('patient.clinical.read'), ('patient.clinical.write');
