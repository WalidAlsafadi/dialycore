import { useEffect } from "react";
import { Button } from "../../../components/ui/button";
import { Field, formatInstant, grid, optional, staffName, useTask, TaskStatus, value, type PatientViewProps } from "../shared";
import { Card, Disclosure, Records, TextArea, today, usePaged } from "./common";

type Condition = {
  id: string; conditionName: string; diagnosisDate: string | null; status: string; notes: string | null;
  createdByUserId: string; updatedByUserId: string; createdAt: string; updatedAt: string;
};
type Surgery = {
  id: string; procedureName: string; procedureDate: string; hospital: string | null; notes: string | null;
  createdByUserId: string; createdAt: string;
};

export function Conditions({ api, staff, patient }: PatientViewProps) {
  const path = `/patients/${patient.patientId}/medical-conditions`;
  const list = usePaged<Condition>(api, path);
  const task = useTask();
  const canWrite = staff.permissions.includes("patient.clinical.write");

  useEffect(() => { void list.task.run(() => list.load()); }, []);

  return (
    <Card title="Medical conditions">
      <TaskStatus task={task} />
      <Records list={list} empty="No medical conditions are recorded.">{(items) => (
        <ul className="divide-y text-sm">
          {items.map((entry) => <li key={entry.id} className="grid gap-1 py-2">
            <p className="font-medium">{entry.conditionName} &middot; {entry.status}</p>
            <p>Diagnosed: {entry.diagnosisDate ?? "Not recorded"}</p>
            {entry.notes && <p className="whitespace-pre-wrap">{entry.notes}</p>}
            <p className="text-muted-foreground">
              Recorded {formatInstant(entry.createdAt)} by {staffName(staff, entry.createdByUserId)}
              {entry.updatedAt !== entry.createdAt &&
                <>; status updated {formatInstant(entry.updatedAt)} by {staffName(staff, entry.updatedByUserId)}</>}
            </p>
            {canWrite && <Disclosure label="Update status">
              <form className="flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, async (data) => {
                await api.request(`${path}/${entry.id}`, "PATCH", { status: value(data, "status") });
                await list.load();
              })}>
                <Field label="Status" name="status" defaultValue={entry.status} maxLength={80} required />
                <Button size="sm" disabled={task.busy}>Save status</Button>
              </form>
            </Disclosure>}
          </li>)}
        </ul>
      )}</Records>
      {canWrite && <Disclosure label="Add a condition">
        <form className="grid gap-3" onSubmit={(event) => {
          const form = event.currentTarget;
          task.submit(event, async (data) => {
            await api.create(path, {
              conditionName: value(data, "conditionName"), diagnosisDate: optional(data, "diagnosisDate"),
              status: value(data, "status"), notes: optional(data, "notes"),
            });
            form.reset();
            await list.load();
          });
        }}>
          <div className={grid}>
            <Field label="Condition" name="conditionName" maxLength={160} required />
            <Field label="Status" name="status" maxLength={80} required />
            <Field label="Diagnosis date" name="diagnosisDate" type="date" max={today()} />
          </div>
          <TextArea label="Notes" name="notes" maxLength={2000} />
          <Button className="justify-self-start" disabled={task.busy}>Save condition</Button>
        </form>
      </Disclosure>}
    </Card>
  );
}

export function Surgeries({ api, staff, patient }: PatientViewProps) {
  const path = `/patients/${patient.patientId}/surgery-history`;
  const list = usePaged<Surgery>(api, path);
  const task = useTask();

  useEffect(() => { void list.task.run(() => list.load()); }, []);

  return (
    <Card title="Surgery history">
      <TaskStatus task={task} />
      <Records list={list} empty="No surgeries are recorded.">{(items) => (
        <ul className="divide-y text-sm">
          {items.map((entry) => <li key={entry.id} className="py-2">
            <p className="font-medium">{entry.procedureName} &middot; {entry.procedureDate}</p>
            <p>Hospital: {entry.hospital ?? "Not recorded"}</p>
            {entry.notes && <p className="whitespace-pre-wrap">{entry.notes}</p>}
            <p className="text-muted-foreground">Recorded {formatInstant(entry.createdAt)} by {staffName(staff, entry.createdByUserId)}</p>
          </li>)}
        </ul>
      )}</Records>
      {staff.permissions.includes("patient.clinical.write") && <Disclosure label="Record a surgery">
        <form className="grid gap-3" onSubmit={(event) => {
          const form = event.currentTarget;
          task.submit(event, async (data) => {
            await api.create(path, {
              procedureName: value(data, "procedureName"), procedureDate: value(data, "procedureDate"),
              hospital: optional(data, "hospital"), notes: optional(data, "notes"),
            });
            form.reset();
            await list.load();
          });
        }}>
          <div className={grid}>
            <Field label="Procedure" name="procedureName" maxLength={160} required />
            <Field label="Procedure date" name="procedureDate" type="date" max={today()} required />
            <Field label="Hospital" name="hospital" maxLength={160} />
          </div>
          <TextArea label="Notes" name="notes" maxLength={2000} />
          <Button className="justify-self-start" disabled={task.busy}>Save surgery</Button>
        </form>
      </Disclosure>}
    </Card>
  );
}
