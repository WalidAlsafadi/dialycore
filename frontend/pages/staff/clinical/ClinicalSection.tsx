import { useContext, useState } from "react";
import { PatientContext } from "../PatientSearch";
import { panel, PatientFile, SectionHeader, type PatientViewProps, type StaffSectionProps } from "../shared";
import { Allergies } from "./Allergies";
import { EmergencyContact } from "./EmergencyContact";
import { Conditions, Surgeries } from "./History";
import { Lifecycle, type PatientStatus } from "./Lifecycle";
import { VascularAccess } from "./VascularAccess";

function PatientRecord(props: PatientViewProps) {
  const [status, setStatus] = useState<PatientStatus | null | undefined>(undefined);
  const can = (permission: string) => props.staff.permissions.includes(permission);
  const inFile = useContext(PatientFile);

  return <>
    {can("patient.lifecycle.read")
      ? <Lifecycle {...props} status={status} onStatus={setStatus} />
      : <p className={panel}>Patient status and its history require the patient lifecycle permission.</p>}
    {can("patient.clinical.read") ? <>
      <Allergies {...props} />
      <Conditions {...props} />
      <Surgeries {...props} />
      <EmergencyContact {...props} />
    </> : <p className={panel}>Allergies, conditions, surgeries and contact require the clinical record permission.</p>}
    {!inFile && (can("treatment.access.read")
      ? <VascularAccess {...props} status={status} />
      : <p className={panel}>Vascular access history requires the access read permission.</p>)}
  </>;
}

export default function ClinicalSection(props: StaffSectionProps) {
  return <>
    <SectionHeader title="Clinical record" subtitle="Status, history, allergies and vascular access." />
    <PatientContext {...props} />
    {props.patient && <PatientRecord key={props.patient.patientId} {...props} patient={props.patient} />}
  </>;
}
