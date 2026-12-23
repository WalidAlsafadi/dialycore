import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import type { StaffApi, Staff } from "../../services/staffApi";
import { Card } from "./clinical/common";
import { control, TaskStatus, useTask, value } from "./shared";
import type { Sheet } from "./TreatmentSheetEditor";

type Access = {
  accessId: string; accessType: string; site: string; side: string; isPrimary: boolean;
  establishedDate: string; endedDate: string | null;
};

const describe = (access: Pick<Access, "accessType" | "site" | "side" | "establishedDate">) =>
  `${access.accessType} · ${access.side} ${access.site}, established ${access.establishedDate}`;

/**
 * The optional vascular access of a treatment sheet: chosen while the sheet is a draft, frozen as a
 * snapshot when the treatment starts. The service checks ownership and eligibility again on both.
 */
export function AccessSelection({ api, staff, sheet, busy, onSelect }: {
  api: StaffApi; staff: Staff; sheet: Sheet; busy: boolean; onSelect: (accessId: string) => Promise<void>;
}) {
  const [accesses, setAccesses] = useState<Access[] | null>(null);
  const task = useTask();
  const has = (permission: string) => staff.permissions.includes(permission);
  const draft = sheet.state === "DRAFT" && !sheet.signedAt;
  const canRead = has("treatment.access.read");
  const canSelect = draft && canRead && has("treatment.access.use") && has("treatment.write");
  const current = accesses?.find(({ accessId }) => accessId === sheet.vascularAccessId);
  // The service compares with today's date in UTC.
  const today = new Date().toISOString().slice(0, 10);
  const eligible = accesses?.filter(({ endedDate, establishedDate }) => !endedDate && establishedDate <= today) ?? [];

  useEffect(() => {
    if (draft && canRead) void task.run(async () => {
      setAccesses(await api.request<Access[]>(`/vascular-accesses?patientId=${sheet.patientId}&limit=100`));
    });
  }, [draft]);

  if (!draft) {
    return (
      <Card title="Vascular access used" note="As recorded when the treatment started. Later changes to the access do not alter it.">
        <p className="text-sm">{sheet.vascularAccessSnapshot ? describe(sheet.vascularAccessSnapshot)
          : "No vascular access was recorded for this treatment."}</p>
      </Card>
    );
  }
  // Nothing to show: none selected and no way to look any up.
  if (!canRead && !sheet.vascularAccessId) return null;

  return (
    <Card title="Vascular access for this treatment" note="Optional. A selection can be changed while the sheet is a draft, but not removed.">
      <TaskStatus task={task} />
      <p className="text-sm">
        Selected: {current ? describe(current) : sheet.vascularAccessId
          ? canRead ? accesses ? "an access that is not in the loaded list" : "loading…" : "yes (details need access read permission)"
          : "none"}
      </p>
      {current?.endedDate && <p role="alert" className="text-sm text-destructive">
        This access ended on {current.endedDate}. Choose another before starting the treatment.
      </p>}
      {sheet.vascularAccessId && !has("treatment.access.use") && <p className="text-sm text-amber-700">
        Starting a sheet with a selected access needs the vascular access use permission.
      </p>}
      {canSelect && accesses && eligible.length === 0 &&
        <p role="status" className="text-sm">This patient has no current vascular access to select.</p>}
      {canSelect && eligible.length > 0 && <form key={sheet.vascularAccessId ?? "none"} className="flex flex-wrap items-end gap-3"
        onSubmit={(event) => {
          event.preventDefault();
          const chosen = value(new FormData(event.currentTarget), "accessId");
          if (chosen !== sheet.vascularAccessId) void onSelect(chosen);
        }}>
        <label className="grid gap-1 text-sm font-medium">Current accesses
          <select name="accessId" className={control} required
            defaultValue={eligible.some(({ accessId }) => accessId === sheet.vascularAccessId) ? sheet.vascularAccessId : ""}>
            <option value="" disabled>Choose an access</option>
            {eligible.map((access) => <option key={access.accessId} value={access.accessId}>
              {access.isPrimary ? "Primary: " : ""}{describe(access)}
            </option>)}
          </select>
        </label>
        <Button variant="outline" disabled={busy || task.busy}>Use this access</Button>
      </form>}
    </Card>
  );
}
