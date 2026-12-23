import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { StaffApiError, type StaffApi, type Staff } from "../../services/staffApi";
import { Card, Records, TextArea, usePaged } from "./clinical/common";
import { control, Field, formatInstant, grid, optional, staffName, TaskStatus, useTask, value } from "./shared";
import type { Sheet } from "./TreatmentSheetEditor";

type Complication = {
  complicationId: string; complicationType: string; severity: string; outcome: string | null;
  occurredAt: string; recordedByUserId: string; createdAt: string;
};
type Intervention = {
  interventionId: string; complicationId: string | null; interventionType: string; description: string;
  patientResponse: string | null; performedAt: string; performedByUserId: string; createdAt: string;
};
/** Which entry form is open; an intervention may start from a specific complication. */
type Entry = { kind: "complication" } | { kind: "intervention"; complicationId: string };

const localNow = () => {
  const now = new Date();
  return new Date(now.getTime() - now.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
};

export function TreatmentEvents({ api, staff, sheet, onRecorded }: {
  api: StaffApi; staff: Staff; sheet: Sheet; onRecorded: () => Promise<void>;
}) {
  const base = `/treatment-sheets/${sheet.sessionId}`;
  const complications = usePaged<Complication>(api, `${base}/complications`);
  const interventions = usePaged<Intervention>(api, `${base}/interventions`);
  const [entry, setEntry] = useState<Entry | null>(null);
  const task = useTask();
  const canRead = staff.permissions.includes("treatment.session-events.read");
  const recordable = sheet.state !== "DRAFT" && !sheet.signedAt;
  const canRecord = recordable && staff.permissions.includes("treatment.session-events.record");

  async function load() {
    if (!canRead) return;
    await complications.load();
    await interventions.load();
  }

  useEffect(() => { if (sheet.state !== "DRAFT") void task.run(load); }, []);

  async function record(path: string, body: unknown) {
    try {
      await api.create(`${base}/${path}`, body);
    } catch (problem) {
      // The sheet may have been signed or changed while this form was open.
      if (problem instanceof StaffApiError && problem.status === 409) await onRecorded();
      throw problem;
    }
    setEntry(null);
    await load();
    await onRecorded();
  }

  const byId = new Set(complications.items?.map(({ complicationId }) => complicationId));
  const loose = interventions.items?.filter(({ complicationId }) => !complicationId || !byId.has(complicationId)) ?? [];
  const intervention = (item: Intervention) => (
    <li key={item.interventionId} className="py-1">
      <p className="font-medium">{item.interventionType}</p>
      <p className="whitespace-pre-wrap">{item.description}</p>
      {item.patientResponse && <p className="whitespace-pre-wrap">Patient response: {item.patientResponse}</p>}
      <p className="text-muted-foreground">
        Performed {formatInstant(item.performedAt)}, recorded {formatInstant(item.createdAt)} by {staffName(staff, item.performedByUserId)}
      </p>
    </li>
  );

  if (sheet.state === "DRAFT") {
    return <Card title="Treatment events"><p className="text-sm">
      Complications and interventions can be recorded once the treatment has started.
    </p></Card>;
  }

  return (
    <Card title="Treatment events" note="Entries are permanent: this application cannot edit or remove them.">
      <TaskStatus task={task} />
      {!recordable && <p role="status" className="text-sm">This sheet is signed, so no new entries are accepted.</p>}
      {canRecord && <div className="flex flex-wrap gap-3">
        <Button size="sm" disabled={task.busy} onClick={() => setEntry({ kind: "complication" })}>Record complication</Button>
        <Button size="sm" variant="outline" disabled={task.busy}
          onClick={() => setEntry({ kind: "intervention", complicationId: "" })}>Record intervention</Button>
      </div>}
      {canRecord && entry?.kind === "complication" && (
        <form className="grid gap-3 rounded-lg border p-3" aria-label="New complication"
          onSubmit={(event) => task.submit(event, (data) => record("complications", {
            complicationType: value(data, "complicationType"), severity: value(data, "severity"),
            outcome: optional(data, "outcome"), occurredAt: new Date(value(data, "occurredAt")).toISOString(),
          }))}>
          <div className={grid}>
            <Field label="Complication" name="complicationType" maxLength={200} required autoFocus />
            <Field label="Severity" name="severity" maxLength={200} required />
            <Field label="Occurred at" name="occurredAt" type="datetime-local" defaultValue={localNow()} required />
          </div>
          <TextArea label="Outcome" name="outcome" maxLength={4000} />
          <div className="flex gap-3">
            <Button size="sm" disabled={task.busy}>Save complication</Button>
            <Button type="button" size="sm" variant="ghost" onClick={() => setEntry(null)}>Cancel</Button>
          </div>
        </form>
      )}
      {canRecord && entry?.kind === "intervention" && (
        <form key={entry.complicationId} className="grid gap-3 rounded-lg border p-3" aria-label="New intervention"
          onSubmit={(event) => task.submit(event, (data) => record("interventions", {
            complicationId: optional(data, "complicationId"), interventionType: value(data, "interventionType"),
            description: value(data, "description"), patientResponse: optional(data, "patientResponse"),
            performedAt: new Date(value(data, "performedAt")).toISOString(),
          }))}>
          <div className={grid}>
            <label className="grid gap-1 text-sm font-medium">For complication
              <select name="complicationId" className={control} defaultValue={entry.complicationId}>
                <option value="">Not linked to a complication</option>
                {complications.items?.map((item) => <option key={item.complicationId} value={item.complicationId}>
                  {item.complicationType} at {formatInstant(item.occurredAt)}
                </option>)}
              </select>
            </label>
            <Field label="Intervention" name="interventionType" maxLength={200} required autoFocus />
            <Field label="Performed at" name="performedAt" type="datetime-local" defaultValue={localNow()} required />
          </div>
          <TextArea label="Description" name="description" maxLength={4000} required />
          <TextArea label="Patient response" name="patientResponse" maxLength={4000} />
          <div className="flex gap-3">
            <Button size="sm" disabled={task.busy}>Save intervention</Button>
            <Button type="button" size="sm" variant="ghost" onClick={() => setEntry(null)}>Cancel</Button>
          </div>
        </form>
      )}
      {!canRead ? <p className="text-sm">Viewing recorded events requires the session events read permission.</p> : <>
        <h3 className="text-sm font-semibold">Complications</h3>
        <Records list={complications} empty="No complications are recorded on this sheet.">{(items) => (
          <ul className="divide-y text-sm">
            {items.map((item) => <li key={item.complicationId} className="grid gap-1 py-3">
              <p className="font-medium">{item.complicationType} &middot; severity: {item.severity}</p>
              {item.outcome && <p className="whitespace-pre-wrap">Outcome: {item.outcome}</p>}
              <p className="text-muted-foreground">
                Occurred {formatInstant(item.occurredAt)}, recorded {formatInstant(item.createdAt)} by {staffName(staff, item.recordedByUserId)}
              </p>
              <ul className="border-l-2 pl-3">
                {interventions.items?.filter(({ complicationId }) => complicationId === item.complicationId).map(intervention)}
              </ul>
              {canRecord && <Button size="sm" variant="ghost" className="justify-self-start" disabled={task.busy}
                onClick={() => setEntry({ kind: "intervention", complicationId: item.complicationId })}>
                Add intervention for this
              </Button>}
            </li>)}
          </ul>
        )}</Records>
        <h3 className="text-sm font-semibold">Other interventions</h3>
        <Records list={interventions} empty="No interventions are recorded on this sheet.">{() => (
          loose.length
            ? <ul className="divide-y text-sm">{loose.map(intervention)}</ul>
            : <p className="text-sm text-muted-foreground">All loaded interventions are listed under their complication.</p>
        )}</Records>
      </>}
    </Card>
  );
}
