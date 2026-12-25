import { useState } from "react";
import { PatientDetails } from "./PatientDetails";
import { PatientList } from "./PatientList";
import type { Patient, StaffSectionProps } from "./shared";

export default function PatientsSection(props: StaffSectionProps) {
  const [justAdded, setJustAdded] = useState("");
  const { api, staff, patient, onPatient } = props;

  if (patient) {
    return <PatientDetails key={patient.patientId} {...props} patient={patient}
      added={justAdded === patient.patientId} onBack={() => { setJustAdded(""); onPatient(null); }} />;
  }
  return <PatientList api={api} staff={staff}
    onOpen={async (id) => onPatient(await api.request<Patient>(`/patients/${id}`))}
    onCreated={(created) => { setJustAdded(created.patientId); onPatient(created); }} />;
}
