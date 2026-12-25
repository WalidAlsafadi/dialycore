import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { Card } from "./clinical/common";
import { PageHeader, control, Field, formatInstant, TaskStatus, useTask, value, type StaffSectionProps } from "./shared";

type Effect = "ALLOW" | "DENY" | "DEFAULT";
type Member = {
  staffId: string; username: string; displayName: string; active: boolean; roles: string[];
  permissions: string[]; overrides: { permission: string; effect: Effect }[];
};
type Change = {
  occurredAt: string; actorName: string | null; action: string; username: string;
  detail: string | null; reason: string | null;
};

export default function AdministrationSection({ api, staff }: StaffSectionProps) {
  const [members, setMembers] = useState<Member[] | null>(null);
  const [codes, setCodes] = useState<string[]>([]);
  const [changes, setChanges] = useState<Change[]>([]);
  const [selectedId, setSelectedId] = useState("");
  const task = useTask();
  const selected = members?.find(({ staffId }) => staffId === selectedId);

  async function load() {
    const [accounts, permissions, recent] = await Promise.all([
      api.request<Member[]>("/identity/staff"),
      api.request<string[]>("/identity/permissions"),
      api.request<Change[]>("/identity/staff-changes"),
    ]);
    setMembers(accounts);
    setCodes(permissions);
    setChanges(recent);
  }

  useEffect(() => { void task.run(load); }, []);

  async function save(path: string, body: unknown) {
    try {
      await api.request<Member>(path, "PUT", body);
    } finally {
      // Also after a refusal, so the screen shows what is actually stored.
      await load();
    }
  }

  return <>
    <PageHeader title="Staff and permissions" subtitle="Manage staff access and account status." />
    <TaskStatus task={task} />
    <Card title="Staff accounts" note="You cannot change your own account. Accounts are never deleted.">
      <ul className="divide-y">
        {members?.map((member) => <li key={member.staffId}>
          <Button variant="ghost" aria-pressed={member.staffId === selectedId}
            className="h-auto min-h-10 whitespace-normal text-left" onClick={() => setSelectedId(member.staffId)}>
            {member.displayName} &middot; {member.username} &middot; {member.roles.join(", ")}
            {member.active ? "" : " \u00b7 Deactivated"}
          </Button>
        </li>)}
      </ul>
    </Card>

    {selected && <Card key={selected.staffId} title={`Access of ${selected.displayName}`}
      note="An explicit deny wins over a role. A change applies to the next request; new menus appear at the next sign-in.">
      <p className="break-words text-sm"><span className="font-semibold">Effective permissions: </span>
        {selected.permissions.join(", ") || "none"}</p>
      <p className="break-words text-sm"><span className="font-semibold">Set for this account: </span>
        {selected.overrides.map((entry) => `${entry.permission} (${entry.effect === "ALLOW" ? "allowed" : "denied"})`)
          .join(", ") || "nothing beyond the role"}</p>
      {selected.staffId === staff.staffId ? <p role="status" className="text-sm">This is your own account.</p> : <>
        <form className="grid gap-3 rounded-lg border p-3 sm:grid-cols-3" aria-label="Change a permission"
          onSubmit={(event) => task.submit(event, (data) => save(
            `/identity/staff/${selected.staffId}/permissions/${encodeURIComponent(value(data, "permission"))}`,
            { effect: value(data, "effect"), reason: value(data, "reason") }))}>
          <label className="grid gap-1 text-sm font-medium">Permission
            <select name="permission" className={control} required defaultValue="">
              <option value="" disabled>Choose a permission</option>
              {codes.map((code) => <option key={code} value={code}>{code}</option>)}
            </select>
          </label>
          <label className="grid gap-1 text-sm font-medium">Setting
            <select name="effect" className={control} required defaultValue="">
              <option value="" disabled>Choose a setting</option>
              <option value="ALLOW">Allow</option><option value="DENY">Deny</option>
              <option value="DEFAULT">Follow the role</option>
            </select>
          </label>
          <Field label="Reason for the permission change" name="reason" maxLength={200} required />
          <Button className="justify-self-start" disabled={task.busy}>Save permission</Button>
        </form>
        <form className="grid gap-3 rounded-lg border p-3 sm:grid-cols-3" aria-label="Change account status"
          onSubmit={(event) => task.submit(event, (data) => save(`/identity/staff/${selected.staffId}/active`,
            { active: !selected.active, reason: value(data, "reason") }))}>
          <Field label="Reason for the account change" name="reason" maxLength={200} required />
          <Button variant="outline" className="self-end justify-self-start" disabled={task.busy}>
            {selected.active ? "Deactivate account" : "Reactivate account"}
          </Button>
        </form>
      </>}
    </Card>}

    <Card title="Recent staff changes" note="The latest 100 permission and account changes.">
      {changes.length === 0 && <p role="status" className="text-sm">No changes recorded.</p>}
      <ul className="divide-y text-sm">
        {changes.map((change, index) => <li key={`${change.occurredAt}-${index}`} className="py-2">
          {formatInstant(change.occurredAt)} &middot; {change.actorName} &middot; {change.action}
          {" "}&middot; {change.username}{change.detail ? ` \u00b7 ${change.detail}` : ""}
          {change.reason ? ` \u00b7 ${change.reason}` : ""}
        </li>)}
      </ul>
    </Card>
  </>;
}
