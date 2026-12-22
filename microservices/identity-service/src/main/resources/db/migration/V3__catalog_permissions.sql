-- Local catalog authorities are assigned by an approved deployment policy.
-- The demo roles receive no catalog submission or approval grant by default.
INSERT INTO permissions (permission_code) VALUES ('orders.catalog.submit'), ('orders.catalog.approve');
