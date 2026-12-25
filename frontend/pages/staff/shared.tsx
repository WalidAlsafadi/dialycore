import { createContext, useContext, useEffect, useRef, useState, type FormEvent, type InputHTMLAttributes, type ReactNode } from "react";
import { Button } from "../../components/ui/button";
import { Input } from "../../components/ui/input";
import type { StaffApi, Staff } from "../../services/staffApi";

export type Patient = {
  patientId: string; firstName: string; lastName: string; hospitalPatientNumber: string; dateOfBirth: string;
  middleName?: string | null; gender?: string; governmentId?: string; bloodGroup?: string | null;
};

export type StaffSectionProps = {
  api: StaffApi;
  staff: Staff;
  patient: Patient | null;
  onPatient: (patient: Patient | null) => void;
};

/** Props for a view bound to one patient. */
export type PatientViewProps = StaffSectionProps & { patient: Patient; key?: string };

export const panel = "rounded-xl border border-primary/10 bg-card p-4 sm:p-6 text-card-foreground shadow-lg hover:shadow-xl transition-all duration-200 hover:border-primary/20";

/** Which laboratory records a patient-file tab shows; null shows all of them. */
export const LabView = createContext<"investigations" | "cultures" | null>(null);

/** True inside a patient file, where the patient is already on screen. */
export const PatientFile = createContext(false);

export function age(dateOfBirth: string) {
  const birth = new Date(dateOfBirth);
  const today = new Date();
  const months = today.getMonth() - birth.getMonth();
  return today.getFullYear() - birth.getFullYear() - (months < 0 || (months === 0 && today.getDate() < birth.getDate()) ? 1 : 0);
}

/** A page heading that is left out inside a patient file, which has its own. */
export function SectionHeader(props: { title: string; subtitle: string }) {
  return useContext(PatientFile) ? null : <PageHeader {...props} />;
}

/** The original page heading: large title, muted subtitle and the page's action. */
export function PageHeader({ title, subtitle, children }: { title: string; subtitle: string; children?: ReactNode }) {
  return (
    <div className="no-print flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
      <div>
        <h1 className="text-2xl sm:text-3xl md:text-4xl font-bold tracking-tight text-foreground mb-2">{title}</h1>
        <p className="text-sm sm:text-base md:text-lg text-muted-foreground font-medium">{subtitle}</p>
      </div>
      {children}
    </div>
  );
}
export const grid = "grid gap-3 sm:grid-cols-2 lg:grid-cols-3";
export const control = "min-h-10 w-full rounded-md border bg-background px-3 py-2 text-sm";

export function Field({ label, ...input }: InputHTMLAttributes<HTMLInputElement> & { label: string }) {
  return <label className="grid gap-1 text-sm font-medium">{label}<Input {...input} /></label>;
}

export function value(data: FormData, name: string) {
  return String(data.get(name) ?? "").trim();
}

export function optional(data: FormData, name: string) {
  return value(data, name) || null;
}

export function optionalNumber(data: FormData, name: string) {
  return value(data, name) ? Number(value(data, name)) : null;
}

export function formatInstant(iso: string | null) {
  return iso ? new Date(iso).toLocaleString() : "Not recorded";
}

/** Lets records show who wrote them. The services store staff UUIDs; Identity resolves their names. */
export const NameDirectory = createContext<StaffApi | null>(null);

const names = new Map<string, string>();
const wanted = new Set<string>();
const listeners = new Set<() => void>();
let scheduled = false;

// One request for all the names a screen asks for in the same turn.
function requestName(api: StaffApi, staffId: string) {
  wanted.add(staffId);
  if (scheduled) return;
  scheduled = true;
  setTimeout(() => {
    scheduled = false;
    const ids = [...wanted].slice(0, 100);
    ids.forEach((id) => wanted.delete(id));
    api.request<{ staffId: string; displayName: string }[]>(`/identity/staff-names?${ids.map((id) => `id=${id}`).join("&")}`)
      .then((found) => {
        found.forEach((entry) => names.set(entry.staffId, entry.displayName));
        listeners.forEach((notify) => notify());
      }, () => {});
  });
}

function StaffName({ staff, staffId }: { staff: Staff; staffId: string }) {
  const api = useContext(NameDirectory);
  const [, setVersion] = useState(0);
  useEffect(() => {
    if (staffId === staff.staffId || names.has(staffId) || !api) return;
    const notify = () => setVersion((version) => version + 1);
    listeners.add(notify);
    requestName(api, staffId);
    return () => { listeners.delete(notify); };
  }, [staffId]);
  return <>{staffId === staff.staffId ? "you" : names.get(staffId) ?? `staff ${staffId.slice(0, 8)}`}</>;
}

export function staffName(staff: Staff, staffId: string | null): ReactNode {
  return staffId ? <StaffName staff={staff} staffId={staffId} /> : "an unrecorded staff member";
}

export function useTask() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function run(action: () => Promise<void>) {
    setBusy(true);
    setError("");
    try {
      await action();
    } catch (problem) {
      setError(problem instanceof Error ? problem.message : "The request could not be completed.");
    } finally {
      setBusy(false);
    }
  }

  function submit(event: FormEvent<HTMLFormElement>, action: (data: FormData) => Promise<void>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    void run(() => action(data));
  }

  return { busy, error, run, submit };
}

export function TaskStatus({ task }: { task: { busy: boolean; error: string } }) {
  const alert = useRef<HTMLParagraphElement>(null);
  // Long pages: an error reported far from the button that caused it must still be seen.
  useEffect(() => { alert.current?.scrollIntoView({ block: "center" }); }, [task.error]);
  return <>
    {task.error && <p ref={alert} role="alert" className="rounded-lg border border-destructive p-3 text-sm">{task.error}</p>}
    {task.busy && <p role="status" className="text-sm text-muted-foreground">Working&hellip;</p>}
  </>;
}

/** Two-step button for actions that lock or supersede a record. */
export function ConfirmButton({ label, prompt, disabled, onConfirm }: {
  label: string; prompt: ReactNode; disabled: boolean; onConfirm: () => void;
}) {
  const [confirming, setConfirming] = useState(false);
  if (!confirming) {
    return <Button type="button" variant="outline" disabled={disabled} onClick={() => setConfirming(true)}>{label}</Button>;
  }
  return (
    <span className="flex flex-wrap items-center gap-3">
      <span className="text-sm">{prompt}</span>
      <Button type="button" disabled={disabled} onClick={() => { setConfirming(false); onConfirm(); }}>Confirm</Button>
      <Button type="button" variant="outline" disabled={disabled} onClick={() => setConfirming(false)}>Cancel</Button>
    </span>
  );
}

/** Shows the unit's period codes, such as PERIOD-1 or 1, as "Period 1"; any other code as written. */
export const periodLabel = (period: string) => /^(PERIOD-)?\d+$/.test(period) ? `Period ${period.replace("PERIOD-", "")}` : period;
