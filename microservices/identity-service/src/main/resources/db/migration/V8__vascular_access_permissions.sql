-- These permissions are deployment assignments. No staff role is seeded here.
INSERT INTO permissions (permission_code) VALUES
    ('treatment.access.read'), ('treatment.access.approve'), ('treatment.access.manage'), ('treatment.access.use');
