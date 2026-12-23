import { useEffect, useState } from "react";
import { Button } from "../../../components/ui/button";
import { Field, grid, staffName, TaskStatus, useTask, value, type PatientViewProps } from "../shared";
import { Card, Confirmation, Disclosure, Records, today, usePaged } from "./common";
import type { PatientStatus } from "./Lifecycle";

type Access = {
  accessId: string; accessType: string; site: string; side: string; isPrimary: boolean;
  establishedDate: string; endedDate: string | null; approvedByUserId: string;
};
type Pending = { kind: "end"; access: Access; date: string } | { kind: "primary"; access: Access };

const describe = (access: Access) => `${access.accessType} · ${access.side} ${access.site}`;

export function VascularAccess({ api, staff, patient, status }: PatientViewProps & {
  status: PatientStatus | null | undefined;
}) {
  const list = usePaged<Access>(api, `/vascular-accesses?patientId=${patient.patientId}`);
  const task = useTask();
  const [pending, setPending] = useState<Pending | null>(null);
  const has = (permission: string) => staff.permissions.includes(permission);
  // Unknown status (no lifecycle permission) leaves the decision to the service.
  const ineligible = status !== undefined && status !== "ACTIVE";
  // The service returns current accesses first, the primary one ahead of the others.
  const primary = list.items?.find((access) => access.isPrimary && !access.endedDate);

  useEffect(() => { void list.task.run(() => list.load()); }, []);

  async function confirm(command: Pending) {
    const path = `/vascular-accesses/${command.access.accessId}`;
    try {
      if (command.kind === "end") await api.request(`${path}/end`, "PUT", { endedDate: command.date });
      else await api.request(`${path}/primary`, "PUT");
    } finally {
      setPending(null);
      await list.load();
    }
  }

  return (
    <Card title="Vascular access" note="Ended accesses stay in the history. At most one current access is primary.">
      <TaskStatus task={task} />
      {list.items && <p className={`rounded-lg border p-3 text-sm ${primary ? "border-primary" : "border-amber-700 text-amber-700"}`}>
        <strong>Current primary access:</strong>{" "}
        {primary ? `${describe(primary)}, established ${primary.establishedDate}` : "None selected."}
      </p>}
      {ineligible && (has("treatment.access.approve") || has("treatment.access.manage")) &&
        <p className="text-sm text-amber-700">This patient is not active, so no access can be registered or made primary.</p>}
      <Records list={list} empty="No vascular access is recorded.">{(items) => (
        <ul className="divide-y text-sm">
          {items.map((access) => <li key={access.accessId} className="grid gap-2 py-3">
            <p className="flex flex-wrap items-center gap-2 font-medium">
              <span className={`rounded-full border px-2 py-0.5 text-xs ${access.endedDate
                ? "border-muted-foreground text-muted-foreground" : "border-green-700 text-green-700"}`}>
                {access.endedDate ? "Ended" : "Current"}
              </span>
              {access.isPrimary && <span className="rounded-full border border-primary px-2 py-0.5 text-xs text-primary">
                {access.endedDate ? "Was primary" : "Primary"}
              </span>}
              {describe(access)}
            </p>
            <p className="text-muted-foreground">
              Established {access.establishedDate}{access.endedDate && `, ended ${access.endedDate}`} · approved by{" "}
              {staffName(staff, access.approvedByUserId)}
            </p>
            {!access.endedDate && has("treatment.access.manage") && <div className="flex flex-wrap items-end gap-3">
              {!access.isPrimary && <Button size="sm" variant="outline" disabled={task.busy || ineligible}
                onClick={() => setPending({ kind: "primary", access })}>Make primary</Button>}
              <form className="flex flex-wrap items-end gap-2" onSubmit={(event) => {
                event.preventDefault();
                setPending({ kind: "end", access, date: value(new FormData(event.currentTarget), "endedDate") });
              }}>
                <Field label="End date" name="endedDate" type="date" min={access.establishedDate} max={today()} required />
                <Button size="sm" variant="outline" disabled={task.busy}>End access</Button>
              </form>
            </div>}
            {pending?.access.accessId === access.accessId && <Confirmation busy={task.busy}
              onCancel={() => setPending(null)} onConfirm={() => void task.run(() => confirm(pending))}
              message={pending.kind === "end"
                ? `End ${describe(access)} on ${pending.date}? The end date cannot be changed here afterwards.`
                : `Make ${describe(access)} the primary access?${primary ? ` It replaces ${describe(primary)}.` : ""}`} />}
          </li>)}
        </ul>
      )}</Records>
      {has("treatment.access.approve") && !ineligible && <Disclosure label="Register an access">
        <form className="grid gap-3" onSubmit={(event) => {
          const form = event.currentTarget;
          task.submit(event, async (data) => {
            await api.create("/vascular-accesses", {
              patientId: patient.patientId, accessType: value(data, "accessType"), site: value(data, "site"),
              side: value(data, "side"), establishedDate: value(data, "establishedDate"),
              isPrimary: data.get("isPrimary") === "on",
            });
            form.reset();
            await list.load();
          });
        }}>
          <div className={grid}>
            <Field label="Access type" name="accessType" maxLength={100} required />
            <Field label="Site" name="site" maxLength={120} required />
            <Field label="Side" name="side" maxLength={80} required />
            <Field label="Established date" name="establishedDate" type="date" max={today()} required />
          </div>
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" name="isPrimary" /> Register as the primary access
          </label>
          <p className="text-xs text-muted-foreground">
            Registering as primary is refused while another primary exists; use “Make primary” to replace it.
          </p>
          <Button className="justify-self-start" disabled={task.busy}>Register access</Button>
        </form>
      </Disclosure>}
    </Card>
  );
}
