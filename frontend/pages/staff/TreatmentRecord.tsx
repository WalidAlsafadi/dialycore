import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/table";
import { StaffApiError } from "../../services/staffApi";
import type { Prescription } from "./PrescriptionsSection";
import { AccessSelection } from "./AccessSelection";
import { AppointmentLink } from "./AppointmentLink";
import { panel, TaskStatus, useTask, value, type PatientViewProps } from "./shared";
import { TreatmentEvents } from "./TreatmentEvents";
import { editorContent, localDateTime, readMeasurements, stateLabels, TreatmentSheetEditor, type Sheet } from "./TreatmentSheetEditor";

/** The inputs hold minutes only, so an untouched time is sent back as recorded, seconds included. */
function instant(data: FormData, name: string, recorded: string | null) {
  const entered = value(data, name);
  if (!entered) return null;
  return entered === localDateTime(recorded) ? recorded : new Date(entered).toISOString();
}

export function TreatmentRecord({ api, staff, patient }: PatientViewProps) {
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
    void run(() => loadSheets(patient.patientId));
  }, []);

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

  return <div className="grid gap-4">
    <TaskStatus task={task} />
    <section className={panel} aria-labelledby="treatments-heading">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="treatments-heading" className="text-2xl font-semibold leading-none tracking-tight">Treatment sheets</h2>
        {can("treatment.write") && (
          <Button disabled={busy} onClick={() => void run(async () => {
            const created = await api.create<Sheet>("/treatment-sheets", { patientId: patient.patientId });
            updateSheet(created);
            await openSheet(created.sessionId);
          })}>New treatment sheet</Button>
        )}
      </div>
      {!can("treatment.read") && <p className="mt-2 text-sm">Your staff role has no access to treatment sheets.</p>}
      {!!sheets.length && (
        <Table className="mt-3">
          <TableHeader>
            <TableRow><TableHead>Started</TableHead><TableHead>State</TableHead><TableHead className="text-right">Action</TableHead></TableRow>
          </TableHeader>
          <TableBody>
            {sheets.map((entry) => <TableRow key={entry.sessionId}>
              <TableCell>{entry.startedAt ? new Date(entry.startedAt).toLocaleString() : "Unstarted treatment"}</TableCell>
              <TableCell>{entry.signedAt ? "Signed" : stateLabels[entry.state]}</TableCell>
              <TableCell className="text-right">
                <Button variant="outline" size="sm" disabled={busy} onClick={() => void run(() => openSheet(entry.sessionId))}>
                  Open
                </Button>
              </TableCell>
            </TableRow>)}
          </TableBody>
        </Table>
      )}
    </section>
    {sheet?.patientId === patient.patientId && <>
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
  </div>;
}
