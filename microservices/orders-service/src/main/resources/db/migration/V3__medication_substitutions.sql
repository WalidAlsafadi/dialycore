CREATE TABLE medication_substitution (
    substitution_id UUID PRIMARY KEY,
    original_order_id UUID NOT NULL REFERENCES medication_order,
    replacement_order_id UUID NOT NULL REFERENCES medication_order,
    reason VARCHAR(500) NOT NULL CHECK (length(trim(reason)) > 0),
    authorized_by_user_id UUID NOT NULL,
    authorized_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (original_order_id, replacement_order_id),
    CHECK (original_order_id <> replacement_order_id)
);
