import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { Card, Confirmation } from "./clinical/common";
import PasswordForm from "./PasswordForm";
import { PageHeader, formatInstant, TaskStatus, useTask, type StaffSectionProps } from "./shared";

type Device = {
  sessionId: string; deviceLabel: string; createdAt: string; expiresAt: string; revokedAt: string | null;
};

export default function AccountSection({ api, staff }: StaffSectionProps) {
  const [changed, setChanged] = useState(false);
  const [devices, setDevices] = useState<Device[] | null>(null);
  const [pending, setPending] = useState<Device | null>(null);
  const task = useTask();
  const active = devices?.filter((device) => !device.revokedAt && new Date(device.expiresAt) > new Date());

  async function load() {
    setDevices(await api.request<Device[]>("/identity/sessions"));
  }

  useEffect(() => { void task.run(load); }, []);

  async function revoke(device: Device) {
    if (device.sessionId === staff.sessionId) {
      // Signing out revokes this session; the workspace then returns to the sign-in form.
      await api.logout();
      api.onSignedOut();
      return;
    }
    try {
      await api.request(`/identity/sessions/${device.sessionId}/revoke`, "POST");
    } finally {
      setPending(null);
      await load();
    }
  }

  return <>
    <PageHeader title="Account security" subtitle="Your password and active sign-in sessions." />
    <Card title="Password">
      {changed && <p role="status" className="text-sm font-medium text-green-700">
        Your password was changed and your other sessions were signed out.
      </p>}
      <PasswordForm api={api} onChanged={(next) => {
        api.onStaffChanged(next);
        setChanged(true);
        void task.run(load);
      }} />
    </Card>
    <Card title="Active sign-in sessions"
      note="A revoked session is refused and has to sign in again.">
      <TaskStatus task={task} />
      {active?.length === 0 && <p role="status" className="text-sm">No active sessions were returned.</p>}
      <ul className="divide-y text-sm">
        {active?.map((device) => {
          const current = device.sessionId === staff.sessionId;
          return <li key={device.sessionId} className="grid gap-2 py-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <p className="flex items-center gap-2 font-medium">{device.deviceLabel}
                  {current && <span className="rounded-full border border-primary px-2 py-0.5 text-xs text-primary">This session</span>}
                </p>
                <p className="text-muted-foreground">
                  Signed in {formatInstant(device.createdAt)} · expires {formatInstant(device.expiresAt)}
                </p>
              </div>
              <Button size="sm" variant="outline" disabled={task.busy} onClick={() => setPending(device)}>
                {current ? "Sign out this session" : "Revoke"}
              </Button>
            </div>
            {pending?.sessionId === device.sessionId && <Confirmation busy={task.busy} onCancel={() => setPending(null)}
              onConfirm={() => void task.run(() => revoke(device))}
              message={current ? "This is the session you are using. Sign out now?"
                : `Revoke the session signed in ${formatInstant(device.createdAt)}?`} />}
          </li>;
        })}
      </ul>
      <Button variant="outline" size="sm" className="justify-self-start" disabled={task.busy}
        onClick={() => { setPending(null); void task.run(load); }}>Reload</Button>
      {devices?.length === 100 && <p className="text-sm">The service returns the 100 newest sessions only.</p>}
    </Card>
  </>;
}
