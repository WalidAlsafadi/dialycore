import { useEffect, useState } from "react";
import { Plus, Settings2 } from "lucide-react";
import { Button } from "../../components/ui/button";
import { Card, CardContent } from "../../components/ui/card";
import { Dialog, DialogFooter, DialogHeader, DialogTitle } from "../../components/ui/dialog";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/table";
import { Card as Panel } from "./clinical/common";
import { PageHeader, control, Field, formatInstant, TaskStatus, useTask, value, type StaffSectionProps } from "./shared";

type Effect = "ALLOW" | "DENY" | "DEFAULT";
type Member = {
  staffId: string; username: string; displayName: string; active: boolean; roles: string[];
  permissions: string[]; overrides: { permission: string; effect: Effect }[];
  jobTitle: string | null; department: string | null; passwordChangeRequired: boolean;
};
type Role = { role: string; permissions: string[] };
type Change = {
  occurredAt: string; actorName: string | null; action: string; username: string;
  detail: string | null; reason: string | null;
};
type SecurityEvent = {
  occurredAt: string; action: string; outcome: string; actorName: string | null; detail: string | null;
  reason: string | null;
};
type Credential = { account: Member; temporaryPassword: string };

const readable = (code: string) => {
  const text = code.toLowerCase().replace(/_/g, " ");
  return text.charAt(0).toUpperCase() + text.slice(1);
};

function AccountStatus({ member }: { member: Member }) {
  const [text, style] = !member.active ? ["Deactivated", "bg-gray-100 text-gray-600"]
    : member.passwordChangeRequired ? ["Temporary password", "bg-yellow-100 text-yellow-800"]
    : ["Active", "bg-green-100 text-green-800"];
  return <span className={`inline-flex items-center whitespace-nowrap rounded-full px-2 py-0.5 text-xs font-semibold ${style}`}>{text}</span>;
}

export default function AdministrationSection({ api, staff }: StaffSectionProps) {
  const [members, setMembers] = useState<Member[] | null>(null);
  const [roles, setRoles] = useState<Role[]>([]);
  const [codes, setCodes] = useState<string[]>([]);
  const [changes, setChanges] = useState<Change[]>([]);
  const [selectedId, setSelectedId] = useState("");
  const [adding, setAdding] = useState(false);
  // Shown once, and only held while its dialog is open.
  const [credential, setCredential] = useState<Credential | null>(null);
  const task = useTask();
  const selected = members?.find(({ staffId }) => staffId === selectedId);

  async function load() {
    const [accounts, catalog, permissions, recent] = await Promise.all([
      api.request<Member[]>("/identity/staff"),
      api.request<Role[]>("/identity/roles"),
      api.request<string[]>("/identity/permissions"),
      api.request<Change[]>("/identity/staff-changes"),
    ]);
    setMembers(accounts);
    setRoles(catalog);
    setCodes(permissions);
    setChanges(recent);
  }

  useEffect(() => { void task.run(load); }, []);

  return <>
    <PageHeader title="Staff Administration" subtitle="Accounts, roles, permissions and account security.">
      <Button className="font-medium" onClick={() => setAdding(true)}>
        <Plus className="mr-2 h-5 w-5" aria-hidden="true" /> Add Staff Account
      </Button>
    </PageHeader>
    <TaskStatus task={task} />
    <Card>
      <CardContent className="p-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Name</TableHead>
              <TableHead className="hidden sm:table-cell">Username</TableHead>
              <TableHead className="hidden md:table-cell">Job Title</TableHead>
              <TableHead className="hidden lg:table-cell">Roles</TableHead>
              <TableHead>Status</TableHead>
              <TableHead className="text-right">Actions</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {members?.map((member) => <TableRow key={member.staffId}>
              <TableCell className="font-medium">{member.displayName}</TableCell>
              <TableCell className="hidden sm:table-cell font-mono">{member.username}</TableCell>
              <TableCell className="hidden md:table-cell">{member.jobTitle ?? "-"}</TableCell>
              <TableCell className="hidden lg:table-cell">{member.roles.map(readable).join(", ")}</TableCell>
              <TableCell><AccountStatus member={member} /></TableCell>
              <TableCell className="text-right">
                <Button variant="outline" size="sm" aria-label={`Manage ${member.username}`}
                  onClick={() => setSelectedId(member.staffId)}>
                  <Settings2 className="mr-1 sm:mr-2 h-4 w-4" aria-hidden="true" />
                  <span className="hidden sm:inline">Manage</span>
                </Button>
              </TableCell>
            </TableRow>)}
          </TableBody>
        </Table>
      </CardContent>
    </Card>

    <Panel title="Recent staff changes" note="The latest 100 account and permission changes.">
      {changes.length === 0 && <p role="status" className="text-sm">No changes recorded.</p>}
      {!!changes.length && <div className="max-h-80 overflow-y-auto">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>When</TableHead><TableHead>By</TableHead><TableHead>Change</TableHead>
              <TableHead>Account</TableHead><TableHead className="hidden lg:table-cell">Reason</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {changes.map((change, index) => <TableRow key={`${change.occurredAt}-${index}`}>
              <TableCell>{formatInstant(change.occurredAt)}</TableCell>
              <TableCell>{change.actorName}</TableCell>
              <TableCell>{readable(change.action)}{change.detail ? `: ${change.detail}` : ""}</TableCell>
              <TableCell className="font-mono">{change.username}</TableCell>
              <TableCell className="hidden lg:table-cell">{change.reason ?? "-"}</TableCell>
            </TableRow>)}
          </TableBody>
        </Table>
      </div>}
    </Panel>

    <Dialog open={adding} onOpenChange={setAdding} className="sm:max-w-2xl">
      <AddAccount api={api} roles={roles} onCancel={() => setAdding(false)} onCreated={(created) => {
        setAdding(false);
        setCredential(created);
        void task.run(load);
      }} />
    </Dialog>
    <Dialog open={!!selected && !credential} onOpenChange={() => setSelectedId("")} className="sm:max-w-3xl">
      {selected && <ManageAccount key={selected.staffId} api={api} member={selected} roles={roles} codes={codes}
        own={selected.staffId === staff.staffId} reload={load} onCredential={setCredential} />}
    </Dialog>
    <Dialog open={!!credential} onOpenChange={() => setCredential(null)}>
      {credential && <div className="space-y-4">
        <DialogHeader><DialogTitle>Temporary password</DialogTitle></DialogHeader>
        <p className="text-sm">
          Give this to {credential.account.displayName} privately. It is shown only once, and must be replaced at the
          first sign-in.
        </p>
        <p className="text-sm">Username <span className="font-mono font-semibold">{credential.account.username}</span></p>
        <p data-private className="select-all rounded-lg border bg-muted p-3 text-center font-mono text-lg">
          {credential.temporaryPassword}
        </p>
        <DialogFooter><Button onClick={() => setCredential(null)}>Done</Button></DialogFooter>
      </div>}
    </Dialog>
  </>;
}

function RoleChoices({ roles, chosen }: { roles: Role[]; chosen: string[] }) {
  return (
    <fieldset className="grid gap-2 text-sm">
      <legend className="mb-1 font-medium">Roles</legend>
      <div className="flex flex-wrap gap-4">
        {roles.map(({ role }) => <label key={role} className="flex items-center gap-2">
          <input type="checkbox" name="roles" value={role} defaultChecked={chosen.includes(role)}
            className="h-4 w-4 accent-primary" />
          {readable(role)}
        </label>)}
      </div>
    </fieldset>
  );
}

function chosenRoles(data: FormData) {
  const chosen = data.getAll("roles").map(String);
  if (!chosen.length) throw new Error("Choose at least one role.");
  return chosen;
}

function AddAccount({ api, roles, onCancel, onCreated }: {
  api: StaffSectionProps["api"]; roles: Role[]; onCancel: () => void; onCreated: (created: Credential) => void;
}) {
  const task = useTask();
  return (
    <div className="space-y-4">
      <DialogHeader><DialogTitle>Add Staff Account</DialogTitle></DialogHeader>
      <form className="space-y-4" onSubmit={(event) => task.submit(event, async (data) => {
        onCreated(await api.request<Credential>("/identity/staff", "POST", {
          username: value(data, "username"), displayName: value(data, "displayName"),
          jobTitle: value(data, "jobTitle"), department: value(data, "department"),
          roles: chosenRoles(data), reason: value(data, "reason"),
        }));
      })}>
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <Field label="Full name" name="displayName" maxLength={120} required />
          <Field label="Username" name="username" minLength={3} maxLength={80} pattern="[A-Za-z][A-Za-z0-9._\-]+"
            autoComplete="off" required />
          <Field label="Job title" name="jobTitle" maxLength={80} />
          <Field label="Department" name="department" maxLength={80} />
        </div>
        <RoleChoices roles={roles} chosen={[]} />
        <Field label="Reason" name="reason" maxLength={200} required />
        <TaskStatus task={task} />
        <DialogFooter>
          <Button type="button" variant="outline" onClick={onCancel}>Cancel</Button>
          <Button type="submit" disabled={task.busy}>Create Account</Button>
        </DialogFooter>
      </form>
    </div>
  );
}

function ManageAccount({ api, member, roles, codes, own, reload, onCredential }: {
  api: StaffSectionProps["api"]; member: Member; roles: Role[]; codes: string[]; own: boolean;
  reload: () => Promise<void>; onCredential: (credential: Credential) => void;
}) {
  const [events, setEvents] = useState<SecurityEvent[] | null>(null);
  const task = useTask();
  const path = `/identity/staff/${member.staffId}`;
  const loadEvents = async () => setEvents(await api.request<SecurityEvent[]>(`${path}/security-events`));

  useEffect(() => { void task.run(loadEvents); }, []);

  async function save(target: string, body: unknown) {
    try {
      await api.request<Member>(target, "PUT", body);
    } finally {
      // Also after a refusal, so the screen shows what is actually stored.
      await reload();
      await loadEvents();
    }
  }

  const section = "grid gap-3 rounded-lg border p-3";
  return (
    <div className="space-y-4">
      <DialogHeader><DialogTitle>{member.displayName}</DialogTitle></DialogHeader>
      <p className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
        <span className="font-mono">{member.username}</span> {member.jobTitle} <AccountStatus member={member} />
      </p>
      <TaskStatus task={task} />
      {own ? <p role="status" className="text-sm">
        This is your own account. Another administrator has to change it; your password is under Account security.
      </p> : <>
        <form className={section} aria-label="Change roles" onSubmit={(event) => task.submit(event, (data) =>
          save(`${path}/roles`, { roles: chosenRoles(data), jobTitle: value(data, "jobTitle"),
            department: value(data, "department"), reason: value(data, "reason") }))}>
          <h3 className="font-semibold">Roles and position</h3>
          <RoleChoices roles={roles} chosen={member.roles} />
          <div className="grid gap-3 sm:grid-cols-3">
            <Field label="Job title" name="jobTitle" maxLength={80} defaultValue={member.jobTitle ?? ""} />
            <Field label="Department" name="department" maxLength={80} defaultValue={member.department ?? ""} />
            <Field label="Reason for the role change" name="reason" maxLength={200} required />
          </div>
          <Button className="justify-self-start" disabled={task.busy}>Save roles</Button>
        </form>
        <form className={section} aria-label="Change a permission" onSubmit={(event) => task.submit(event, (data) =>
          save(`${path}/permissions/${encodeURIComponent(value(data, "permission"))}`,
            { effect: value(data, "effect"), reason: value(data, "reason") }))}>
          <h3 className="font-semibold">Individual permission</h3>
          <p className="text-sm text-muted-foreground">An explicit deny wins over a role.</p>
          <div className="grid gap-3 sm:grid-cols-3">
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
          </div>
          <Button className="justify-self-start" disabled={task.busy}>Save permission</Button>
        </form>
        <form className={section} aria-label="Reset password" onSubmit={(event) => task.submit(event, async (data) => {
          onCredential(await api.request<Credential>(`${path}/password-reset`, "POST", { reason: value(data, "reason") }));
          await reload();
        })}>
          <h3 className="font-semibold">Password reset</h3>
          <p className="text-sm text-muted-foreground">
            Creates a temporary password and signs the account out everywhere.
          </p>
          <Field label="Reason for the reset" name="reason" maxLength={200} required />
          <Button variant="outline" className="justify-self-start" disabled={task.busy}>Reset password</Button>
        </form>
        <form className={section} aria-label="Change account status" onSubmit={(event) => task.submit(event, (data) =>
          save(`${path}/active`, { active: !member.active, reason: value(data, "reason") }))}>
          <h3 className="font-semibold">Account status</h3>
          <Field label="Reason for the account change" name="reason" maxLength={200} required />
          <Button variant="outline" className="justify-self-start" disabled={task.busy}>
            {member.active ? "Deactivate account" : "Reactivate account"}
          </Button>
        </form>
      </>}
      <details className="rounded-lg border p-3">
        <summary className="cursor-pointer text-sm font-semibold">
          Effective permissions ({member.permissions.length})
        </summary>
        <p className="mt-2 break-words text-sm">{member.permissions.join(", ") || "None"}</p>
        {!!member.overrides.length && <p className="mt-2 break-words text-sm">
          Set for this account: {member.overrides.map((entry) =>
            `${entry.permission} (${entry.effect === "ALLOW" ? "allowed" : "denied"})`).join(", ")}
        </p>}
      </details>
      <div>
        <h3 className="mb-2 font-semibold">Security events</h3>
        {events?.length === 0 && <p role="status" className="text-sm">No events recorded.</p>}
        {!!events?.length && <div className="max-h-56 overflow-y-auto rounded-lg border">
          <Table>
            <TableHeader>
              <TableRow><TableHead>When</TableHead><TableHead>Event</TableHead><TableHead>Outcome</TableHead></TableRow>
            </TableHeader>
            <TableBody>
              {events.map((event, index) => <TableRow key={`${event.occurredAt}-${index}`}>
                <TableCell>{formatInstant(event.occurredAt)}</TableCell>
                <TableCell>{readable(event.action)}</TableCell>
                <TableCell>{readable(event.outcome)}</TableCell>
              </TableRow>)}
            </TableBody>
          </Table>
        </div>}
      </div>
    </div>
  );
}
