INSERT INTO permissions (permission_code) VALUES ('orders.read'), ('orders.acknowledge');
INSERT INTO role_permissions (role_code, permission_code) VALUES
    ('PHYSICIAN', 'orders.read'), ('NURSE', 'orders.read'), ('NURSE', 'orders.acknowledge');
