-- Explicit staff assignments are required. No role receives Laboratory access by default.
INSERT INTO permissions (permission_code) VALUES
    ('laboratory.read'), ('laboratory.create'), ('laboratory.correct');
