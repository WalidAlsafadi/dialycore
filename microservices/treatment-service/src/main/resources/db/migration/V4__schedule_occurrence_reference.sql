ALTER TABLE dialysis_sessions ADD COLUMN schedule_occurrence_id uuid;

ALTER TABLE dialysis_sessions ADD CONSTRAINT occurrence_reference_requires_treatment_sheet
    CHECK (schedule_occurrence_id IS NULL OR (kind = 'PERFORMED' AND clinical_state IS NOT NULL));

CREATE UNIQUE INDEX dialysis_sessions_schedule_occurrence_unique
    ON dialysis_sessions (schedule_occurrence_id)
    WHERE schedule_occurrence_id IS NOT NULL;
