import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { StaffApiError } from "../../services/staffApi";
import { PatientLinks, PatientSearch } from "./PatientSearch";
import type { Prescription } from "./PrescriptionsSection";
import { AccessSelection } from "./AccessSelection";
import { AppointmentLink } from "./AppointmentLink";
import { control, Field, grid, panel, TaskStatus, useTask, value, type Patient, type StaffSectionProps } from "./shared";
import { TreatmentEvents } from "./TreatmentEvents";
import { editorContent, localDateTime, readMeasurements, stateLabels, TreatmentSheetEditor, type Sheet } from "./TreatmentSheetEditor";

/** The inputs hold minutes only, so an untouched time is sent back as recorded, seconds included. */
function instant(data: FormData, name: string, recorded: string | null) {
  const entered = value(data, name);
  if (!entered) return null;
  return entered === localDateTime(recorded) ? recorded : new Date(entered).toISOString();
}

export default function PatientsSection({ api, staff, patient, onPatient }: StaffSectionProps) {
  const [sheets, setSheets] = useState<Sheet[]>([]);
  const [sheet, setSheet] = useState<Sheet | null>(null);
  const [issued, setIssued] = useState<Prescription[]>([]);
  const task = useTask();
  const { busy, run, submit } = task;
  const can = (permission: string) => staff.permissions.includes(permission);

  async function loadSheets(id: string) {
    if (can("treatment.read")) setSheets(await api.request<Sheet[]>(`/treatment-sheets?patientId=${id}`));
  }

  // Restores the list when returning to this section with a patient already selected.
  useEffect(() => {
    if (patient) void run(() => loadSheets(patient.patientId));
  }, []);

  async function openPatient(id: string) {
    onPatient(null);
    setSheet(null);
    setSheets([]);
    onPatient(await api.request<Patient>(`/patients/${id}`));
    await loadSheets(id);
  }

  async function openSheet(id: string) {
    const found = await api.request<Sheet>(`/treatment-sheets/${id}`);
    setIssued([]);
    setSheet(found);
    if (found.state === "DRAFT" && can("orders.read")) {
      try {
        const versions = await api.request<Prescription[]>(`/prescriptions?patientId=${found.patientId}&limit=100`);
        setIssued(versions.filter(({ status }) => status === "ISSUED"));
      } catch (problem) {
        // Deployments without the Orders service still edit sheets; the server enforces the prerequisite.
        if (!(problem instanceof StaffApiError)) throw problem;
        if (problem.status !== 404) throw new Error(`Prescription versions could not be loaded. ${problem.message}`);
      }
    }
  }

  function updateSheet(updated: Sheet) {
    setSheet(updated);
    setSheets((current) => [updated, ...current.filter(({ sessionId }) => sessionId !== updated.sessionId)]);
  }

  /** Picks up a revision or lock changed by another request, keeping the sheet open. */
  async function refreshSheet(id: string) {
    updateSheet(await api.request<Sheet>(`/treatment-sheets/${id}`));
  }

  /** Adds an appointment or access to the open draft, leaving the recorded values as they are. */
  const prepare = (draft: Sheet, reference: { scheduleOccurrenceId: string } | { vascularAccessId: string }) =>
    run(async () => {
      try {
        updateSheet(await api.request<Sheet>(`/treatment-sheets/${draft.sessionId}`, "PUT", {
          revision: draft.revision, state: draft.state, startedAt: draft.startedAt, endedAt: draft.endedAt,
          terminationReason: draft.terminationReason, measurements: draft.measurements, ...reference,
        }));
      } catch (problem) {
        if (problem instanceof StaffApiError && problem.status === 409) await refreshSheet(draft.sessionId);
        throw problem;
      }
    });

  return <>
    <TaskStatus task={task} />
    {!can("patient.read") && <p>Your staff role has no patient access.</p>}
    {can("patient.read") && <PatientSearch api={api} disabled={busy} onOpen={(id) => void run(() => openPatient(id))} />}
    {can("patient.create") && (
      <form className={panel} onSubmit={(event) => {
        const form = event.currentTarget;
        submit(event, async (data) => {
          const created = await api.request<Patient>("/patients", "POST", {
            firstName: value(data, "firstName"), middleName: value(data, "middleName") || null,
            lastName: value(data, "lastName"), dateOfBirth: value(data, "dateOfBirth"),
            gender: value(data, "gender"), hospitalPatientNumber: value(data, "hospitalPatientNumber"),
            governmentId: value(data, "governmentId"), bloodGroup: value(data, "bloodGroup") || null,
          });
          onPatient(created);
          setSheet(null);
          setSheets([]);
          form.reset();
        });
      }}>
        <h2 className="mb-3 text-lg font-semibold">Register patient</h2>
        <div className={grid}>
          <Field label="First name" name="firstName" required />
          <Field label="Middle name" name="middleName" />
          <Field label="Last name" name="lastName" required />
          <Field label="Date of birth" name="dateOfBirth" type="date" required />
          <div className="grid gap-1 text-sm font-medium">
            <label htmlFor="staff-patient-gender">Gender</label>
            <select id="staff-patient-gender" name="gender" className={control} defaultValue="UNKNOWN">
              <option value="UNKNOWN">Unknown</option><option value="FEMALE">Female</option>
              <option value="MALE">Male</option><option value="OTHER">Other</option>
            </select>
          </div>
          <Field label="Hospital patient number" name="hospitalPatientNumber" placeholder="DEMO-HOSP-000001" required />
          <Field label="Government ID" name="governmentId" placeholder="DEMO-GOV-00000001" required />
          <Field label="Blood group" name="bloodGroup" />
        </div>
        <Button className="mt-4" disabled={busy}>Register patient</Button>
      </form>
    )}
    {patient && (
      <section className={panel}>
        <h2 className="text-lg font-semibold">{patient.firstName} {patient.lastName}</h2>
        <p className="text-sm text-muted-foreground">{patient.hospitalPatientNumber} &middot; Born {patient.dateOfBirth}</p>
        <div className="flex flex-wrap gap-4"><PatientLinks staff={staff} /></div>
        {can("treatment.write") && (
          <Button className="mt-3" disabled={busy} onClick={() => void run(async () => {
            const created = await api.create<Sheet>("/treatment-sheets", { patientId: patient.patientId });
            updateSheet(created);
            await openSheet(created.sessionId);
          })}>New treatment sheet</Button>
        )}
        {!!sheets.length && (
          <ul className="mt-3 divide-y">
            {sheets.map((entry) => <li key={entry.sessionId}>
              <Button variant="ghost" disabled={busy} onClick={() => void run(() => openSheet(entry.sessionId))}>
                {entry.startedAt ? new Date(entry.startedAt).toLocaleString() : "Unstarted treatment"}
                {" · "}{entry.signedAt ? "Signed" : stateLabels[entry.state]}
              </Button>
            </li>)}
          </ul>
        )}
      </section>
    )}
    {patient && sheet?.patientId === patient.patientId && <>
      <AppointmentLink key={`link-${sheet.sessionId}`} api={api} staff={staff} sheet={sheet} busy={busy}
        onLink={(occurrenceId) => prepare(sheet, { scheduleOccurrenceId: occurrenceId })} />
      <AccessSelection key={`access-${sheet.sessionId}-${sheet.state}`} api={api} staff={staff} sheet={sheet} busy={busy}
        onSelect={(accessId) => prepare(sheet, { vascularAccessId: accessId })} />
      {(can("treatment.session-events.read") || can("treatment.session-events.record")) &&
        <TreatmentEvents key={`events-${sheet.sessionId}-${sheet.state}`} api={api} staff={staff} sheet={sheet}
          onRecorded={() => refreshSheet(sheet.sessionId)} />}
      <TreatmentSheetEditor key={editorContent(sheet)} sheet={sheet} issued={issued} busy={busy}
        canEdit={can("treatment.write")} canSign={can("treatment.sign")}
        onSave={(data) => run(async () => {
          updateSheet(await api.request<Sheet>(`/treatment-sheets/${sheet.sessionId}`, "PUT", {
            revision: sheet.revision, state: value(data, "state"), startedAt: instant(data, "startedAt", sheet.startedAt),
            endedAt: instant(data, "endedAt", sheet.endedAt), terminationReason: value(data, "terminationReason") || null,
            measurements: readMeasurements(data),
            // The service accepts a version only on the request that starts the treatment.
            prescriptionVersionId: value(data, "state") === "IN_PROGRESS" && sheet.state === "DRAFT"
              ? value(data, "prescriptionVersionId") || null : null,
          }));
        })}
        onSign={() => run(async () => {
          updateSheet(await api.request<Sheet>(`/treatment-sheets/${sheet.sessionId}/sign`, "POST", { revision: sheet.revision }));
        })} />
    </>}
  </>;
}
