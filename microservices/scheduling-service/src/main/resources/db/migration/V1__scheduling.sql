CREATE TABLE room (
    room_id uuid PRIMARY KEY,
    room_name varchar(120) NOT NULL UNIQUE,
    machine_capacity integer NOT NULL CHECK (machine_capacity > 0),
    is_active boolean NOT NULL DEFAULT true,
    created_by_user_id uuid NOT NULL,
    updated_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE recurring_schedule (
    schedule_id uuid PRIMARY KEY,
    patient_id uuid NOT NULL,
    version integer NOT NULL CHECK (version > 0),
    effective_from date NOT NULL,
    effective_until date,
    status text NOT NULL CHECK (status IN ('OPEN', 'SUPERSEDED')),
    created_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (patient_id, version),
    CHECK (effective_until IS NULL OR effective_until > effective_from),
    CHECK ((status = 'OPEN') = (effective_until IS NULL))
);
CREATE UNIQUE INDEX one_open_schedule_per_patient ON recurring_schedule (patient_id) WHERE effective_until IS NULL;

CREATE TABLE schedule_slot (
    slot_id uuid PRIMARY KEY,
    schedule_id uuid NOT NULL REFERENCES recurring_schedule (schedule_id),
    room_id uuid NOT NULL REFERENCES room (room_id),
    day_of_week integer NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    period varchar(40) NOT NULL,
    planned_duration_hours numeric NOT NULL CHECK (planned_duration_hours > 0),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (schedule_id, day_of_week, period)
);

CREATE TABLE schedule_occurrence (
    occurrence_id uuid PRIMARY KEY,
    slot_id uuid REFERENCES schedule_slot (slot_id),
    patient_id uuid NOT NULL,
    room_id uuid NOT NULL REFERENCES room (room_id),
    appointment_date date NOT NULL,
    period varchar(40) NOT NULL,
    status text NOT NULL DEFAULT 'SCHEDULED'
        CHECK (status IN ('SCHEDULED', 'ATTENDED', 'MISSED', 'CANCELLED', 'RESCHEDULED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX one_occurrence_per_slot_and_date ON schedule_occurrence (slot_id, appointment_date);
CREATE INDEX occurrence_capacity ON schedule_occurrence (room_id, appointment_date, period)
    WHERE status IN ('SCHEDULED', 'ATTENDED');
CREATE INDEX occurrence_patient_history ON schedule_occurrence (patient_id, appointment_date, occurrence_id);

CREATE TABLE schedule_exception (
    exception_id uuid PRIMARY KEY,
    occurrence_id uuid NOT NULL REFERENCES schedule_occurrence (occurrence_id),
    replacement_occurrence_id uuid REFERENCES schedule_occurrence (occurrence_id),
    exception_type text NOT NULL CHECK (exception_type IN ('EXPLICIT_RESCHEDULE', 'CANCELLATION', 'RECURRENCE_REVISION')),
    reason varchar(500) NOT NULL,
    recorded_by_user_id uuid NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (occurrence_id),
    UNIQUE (replacement_occurrence_id),
    CHECK (replacement_occurrence_id <> occurrence_id),
    CHECK (exception_type <> 'EXPLICIT_RESCHEDULE' OR replacement_occurrence_id IS NOT NULL)
);

CREATE TABLE room_capacity_override (
    override_id uuid PRIMARY KEY,
    sequence_number bigint GENERATED ALWAYS AS IDENTITY,
    room_id uuid NOT NULL REFERENCES room (room_id),
    effective_date date NOT NULL,
    period varchar(40) NOT NULL,
    available_machines integer NOT NULL CHECK (available_machines >= 0),
    reason varchar(500) NOT NULL,
    created_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX override_history ON room_capacity_override (room_id, effective_date, period, sequence_number DESC);

CREATE TABLE scheduling_request (
    actor_id uuid NOT NULL,
    operation text NOT NULL,
    request_key uuid NOT NULL,
    request_body jsonb NOT NULL,
    result_id uuid NOT NULL,
    PRIMARY KEY (actor_id, operation, request_key)
);

CREATE TABLE outbox_event (
    event_id uuid PRIMARY KEY,
    event_type text NOT NULL,
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at timestamptz,
    attempt_count integer NOT NULL DEFAULT 0
);
