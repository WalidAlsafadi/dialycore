import { useContext, useState } from "react";
import { Button } from "../../components/ui/button";
import { Field, panel, PatientFile, TaskStatus, useTask, value, type Patient, type StaffSectionProps } from "./shared";

export function PatientSearch({ api, disabled, onOpen }: {
  api: StaffSectionProps["api"]; disabled?: boolean; onOpen: (patientId: string) => void;
}) {
  const task = useTask();
  const [patients, setPatients] = useState<Patient[] | null>(null);

  return (
    <section className={panel} aria-labelledby="staff-patients">
      <h2 id="staff-patients" className="text-2xl font-semibold leading-none tracking-tight">Choose a patient</h2>
      <form className="mt-3 flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, async (data) => {
        setPatients(await api.request<Patient[]>(`/patients?search=${encodeURIComponent(value(data, "search"))}`));
      })}>
        <Field label="Search by name or patient number" name="search" />
        <Button disabled={task.busy || disabled}>Search</Button>
      </form>
      <TaskStatus task={task} />
      {patients?.length === 0 && <p role="status" className="mt-3 text-sm">No patients found.</p>}
      {!!patients?.length && (
        <ul className="mt-3 divide-y">
          {patients.map((entry) => (
            <li key={entry.patientId}>
              <Button variant="ghost" disabled={task.busy || disabled} onClick={() => onOpen(entry.patientId)}>
                {entry.firstName} {entry.lastName} &middot; {entry.hospitalPatientNumber}
              </Button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** Links to the selected patient's other workspaces. */
export function PatientLinks({ staff }: Pick<StaffSectionProps, "staff">) {
  const links = [
    { hash: "#/clinical", label: "Clinical record",
      permissions: ["patient.lifecycle.read", "patient.clinical.read", "treatment.access.read"] },
    { hash: "#/reporting", label: "Patient report", permissions: ["reporting.patient.read"] },
  ];
  return <>{links
    .filter(({ hash, permissions }) => window.location.hash !== hash &&
      permissions.some((code) => staff.permissions.includes(code)))
    .map(({ hash, label }) => <a key={hash} href={hash} className="text-sm font-medium text-primary underline">{label}</a>)}
  </>;
}

/** Patient context for the sections that read or write one patient's records. */
export function PatientContext({ api, staff, patient, onPatient }: StaffSectionProps) {
  const task = useTask();
  const inFile = useContext(PatientFile);

  if (inFile) return null;
  if (!staff.permissions.includes("patient.read")) {
    return <p className={panel}>Choosing a patient requires the patient read permission.</p>;
  }
  if (patient) {
    return (
      <section className={`${panel} flex flex-wrap items-center justify-between gap-3`} aria-label="Selected patient">
        <div>
          <p className="font-semibold">{patient.firstName} {patient.lastName}</p>
          <p className="text-sm text-muted-foreground">{patient.hospitalPatientNumber} &middot; Born {patient.dateOfBirth}</p>
        </div>
        <div className="flex flex-wrap items-center gap-3">
          <PatientLinks staff={staff} />
          <Button variant="outline" onClick={() => onPatient(null)}>Change patient</Button>
        </div>
      </section>
    );
  }
  return <>
    <TaskStatus task={task} />
    <PatientSearch api={api} disabled={task.busy} onOpen={(id) => void task.run(async () => {
      onPatient(await api.request<Patient>(`/patients/${id}`));
    })} />
  </>;
}
