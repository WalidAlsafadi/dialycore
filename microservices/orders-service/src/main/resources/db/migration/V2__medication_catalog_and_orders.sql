CREATE TABLE medication (
    medication_id UUID PRIMARY KEY,
    generic_name VARCHAR(160) NOT NULL CHECK (length(trim(generic_name)) > 0),
    description VARCHAR(1000),
    is_active BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX medication_generic_name ON medication (lower(trim(generic_name)));

CREATE TABLE medication_variant (
    variant_id UUID PRIMARY KEY,
    medication_id UUID NOT NULL REFERENCES medication,
    brand_name VARCHAR(160),
    strength_value NUMERIC NOT NULL CHECK (strength_value > 0),
    strength_unit VARCHAR(40) NOT NULL CHECK (length(trim(strength_unit)) > 0),
    dosage_form VARCHAR(80) NOT NULL CHECK (length(trim(dosage_form)) > 0),
    is_active BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX medication_variant_identity ON medication_variant (
    medication_id, coalesce(lower(trim(brand_name)), ''), strength_value, lower(trim(strength_unit)), lower(trim(dosage_form))
);

CREATE TABLE medication_order (
    order_id UUID PRIMARY KEY,
    patient_id UUID NOT NULL,
    variant_id UUID NOT NULL REFERENCES medication_variant,
    drug_name_snapshot VARCHAR(160) NOT NULL,
    brand_name_snapshot VARCHAR(160),
    strength_value_snapshot NUMERIC NOT NULL CHECK (strength_value_snapshot > 0),
    strength_unit_snapshot VARCHAR(40) NOT NULL,
    dosage_form_snapshot VARCHAR(80) NOT NULL,
    prescribed_dose NUMERIC NOT NULL CHECK (prescribed_dose > 0),
    dose_unit VARCHAR(40) NOT NULL,
    units_per_dose NUMERIC CHECK (units_per_dose > 0),
    administration_route VARCHAR(80) NOT NULL,
    frequency VARCHAR(160) NOT NULL,
    number_of_doses INTEGER CHECK (number_of_doses > 0),
    quantity NUMERIC CHECK (quantity > 0),
    date_prescribed DATE NOT NULL,
    duration_days INTEGER CHECK (duration_days > 0),
    course_status VARCHAR(16) NOT NULL DEFAULT 'PRESCRIBED'
        CHECK (course_status IN ('PRESCRIBED', 'DISCONTINUED')),
    discontinuation_reason VARCHAR(500),
    discontinued_by_user_id UUID,
    discontinued_at TIMESTAMPTZ,
    notes VARCHAR(4000),
    prescribed_by_user_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((course_status = 'PRESCRIBED' AND discontinuation_reason IS NULL
           AND discontinued_by_user_id IS NULL AND discontinued_at IS NULL)
        OR (course_status = 'DISCONTINUED' AND discontinuation_reason IS NOT NULL
           AND length(trim(discontinuation_reason)) > 0 AND discontinued_by_user_id IS NOT NULL
           AND discontinued_at IS NOT NULL))
);
CREATE INDEX medication_orders_by_patient ON medication_order (patient_id, date_prescribed DESC, order_id);
