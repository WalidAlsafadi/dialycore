-- Synthetic identifiers in a professional form. "DC" is this application's own hospital prefix and "ZZ" is the
-- user-assigned country code, so neither value can be a real hospital or government number. Records keep their
-- UUIDs, and the change is a prefix swap, so the earlier values remain derivable.
ALTER TABLE patients DROP CONSTRAINT patients_hospital_patient_number_check;
ALTER TABLE patients DROP CONSTRAINT patients_government_id_check;
UPDATE patients SET
    hospital_patient_number = 'DC-' || right(hospital_patient_number, 6),
    government_id = 'ZZ-' || right(government_id, 8);
ALTER TABLE patients ADD CONSTRAINT patients_hospital_patient_number_check
    CHECK (hospital_patient_number ~ '^DC-[0-9]{6}$');
ALTER TABLE patients ADD CONSTRAINT patients_government_id_check
    CHECK (government_id ~ '^ZZ-[0-9]{8}$');
-- Earlier synthetic cohorts marked the family name with a leading word.
UPDATE patients SET last_name = substr(last_name, 6) WHERE last_name LIKE 'Demo %' AND length(last_name) > 5;
