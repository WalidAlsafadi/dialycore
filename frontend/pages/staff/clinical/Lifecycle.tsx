import { useEffect, useState } from "react";
import { Button } from "../../../components/ui/button";
import {
  control, formatInstant, optional, staffName, TaskStatus, useTask, value, type PatientViewProps,
} from "../shared";
import { Card, Confirmation, Disclosure, Records, TextArea, usePaged } from "./common";

export type PatientStatus =
  "ACTIVE" | "TEMPORARILY_INACTIVE" | "TRANSFERRED" | "DIALYSIS_DISCONTINUED" | "DECEASED";

export const statusLabels: Record<PatientStatus, string> = {
  ACTIVE: "Active", TEMPORARILY_INACTIVE: "Temporarily inactive", TRANSFERRED: "Transferred",
  DIALYSIS_DISCONTINUED: "Dialysis discontinued", DECEASED: "Deceased",
};
const discontinuationLabels: Record<string, string> = {
  KIDNEY_TRANSPLANTATION: "Kidney transplantation", RECOVERY: "Recovery", ANOTHER_MODALITY: "Another modality",
  OTHER: "Other",
};
const label = (status: string | null) => status ? statusLabels[status as PatientStatus] ?? status : "Not recorded";

type Change = {
  id: string; previousStatus: string | null; newStatus: string; reason: string; discontinuationReason: string | null;
  changedByUserId: string; changedAt: string;
};
type Command = { status: PatientStatus; reason: string; discontinuationReason: string | null };

export function Lifecycle({ api, staff, patient, status, onStatus }: PatientViewProps & {
  status: PatientStatus | null | undefined; onStatus: (status: PatientStatus | null) => void;
}) {
  const history = usePaged<Change>(api, `/patients/${patient.patientId}/status-history`);
  const task = useTask();
  const [chosen, setChosen] = useState("");
  const [pending, setPending] = useState<Command | null>(null);
  const canWrite = staff.permissions.includes("patient.lifecycle.write");
  // Reactivation and death reversal are separate decisions that the backend refuses.
  const targets = (Object.keys(statusLabels) as PatientStatus[])
    .filter((target) => target !== status && (status == null || target !== "ACTIVE"));

  async function load() {
    onStatus((await api.request<{ status: PatientStatus | null }>(`/patients/${patient.patientId}/status`)).status);
    await history.load();
  }

  useEffect(() => { void task.run(load); }, []);

  return (
    <Card title="Patient status">
      <TaskStatus task={task} />
      {status !== undefined && <p className="text-sm">
        Current status: <span className={`rounded-full border px-2 py-0.5 text-xs font-semibold ${status === "ACTIVE"
          ? "border-green-700 text-green-700" : "border-amber-700 text-amber-700"}`}>{label(status)}</span>
        {status && status !== "ACTIVE" && " — this patient is not active. Recorded history remains available."}
      </p>}
      {canWrite && status !== undefined && status !== "DECEASED" && (
        <Disclosure label="Change status">
          <form className="grid gap-3" onSubmit={(event) => {
            event.preventDefault();
            const data = new FormData(event.currentTarget);
            setPending({
              status: value(data, "status") as PatientStatus, reason: value(data, "reason"),
              discontinuationReason: optional(data, "discontinuationReason"),
            });
          }}>
            <label className="grid gap-1 text-sm font-medium">New status
              <select name="status" className={control} required value={chosen}
                onChange={(event) => { setChosen(event.target.value); setPending(null); }}>
                <option value="" disabled>Choose a status</option>
                {targets.map((target) => <option key={target} value={target}>{statusLabels[target]}</option>)}
              </select>
            </label>
            {chosen === "DIALYSIS_DISCONTINUED" && <label className="grid gap-1 text-sm font-medium">
              Discontinuation reason
              <select name="discontinuationReason" className={control} required defaultValue="">
                <option value="" disabled>Choose a reason</option>
                {Object.entries(discontinuationLabels).map(([code, text]) => <option key={code} value={code}>{text}</option>)}
              </select>
            </label>}
            <TextArea label="Reason for the change" name="reason" maxLength={1000} required />
            {!pending && <Button className="justify-self-start" disabled={task.busy}>Review change</Button>}
          </form>
          {pending && <div className="mt-3"><Confirmation busy={task.busy} onCancel={() => setPending(null)}
            message={<>Change the status to <strong>{statusLabels[pending.status]}</strong>? This application cannot
              reactivate a patient or reverse a recorded death.</>}
            onConfirm={() => void task.run(async () => {
              try {
                await api.request(`/patients/${patient.patientId}/status`, "PATCH", pending);
                setChosen("");
              } finally {
                setPending(null);
                await load();
              }
            })} /></div>}
        </Disclosure>
      )}
      <h3 className="text-sm font-semibold">Status history</h3>
      <Records list={history} empty="No status changes are recorded.">{(items) => (
        <ul className="divide-y text-sm">
          {items.map((entry) => <li key={entry.id} className="py-2">
            <p className="font-medium">{label(entry.previousStatus)} &rarr; {label(entry.newStatus)}
              {entry.discontinuationReason && ` (${discontinuationLabels[entry.discontinuationReason] ?? entry.discontinuationReason})`}
            </p>
            <p className="whitespace-pre-wrap">{entry.reason}</p>
            <p className="text-muted-foreground">{formatInstant(entry.changedAt)} by {staffName(staff, entry.changedByUserId)}</p>
          </li>)}
        </ul>
      )}</Records>
    </Card>
  );
}
