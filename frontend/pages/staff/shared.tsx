import { useEffect, useRef, useState, type FormEvent, type InputHTMLAttributes, type ReactNode } from "react";
import { Button } from "../../components/ui/button";
import { Input } from "../../components/ui/input";
import type { StaffApi, Staff } from "../../services/staffApi";

export type Patient = {
  patientId: string; firstName: string; lastName: string; hospitalPatientNumber: string; dateOfBirth: string;
};

export type StaffSectionProps = {
  api: StaffApi;
  staff: Staff;
  patient: Patient | null;
  onPatient: (patient: Patient | null) => void;
};

/** Props for a view bound to one patient. */
export type PatientViewProps = StaffSectionProps & { patient: Patient; key?: string };

export const panel = "rounded-xl border bg-card p-5 shadow-sm";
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

/** The services return staff UUIDs only; there is no staff directory to resolve other names. */
export function staffName(staff: Staff, staffId: string | null) {
  if (!staffId) return "an unrecorded staff member";
  return staffId === staff.staffId ? "you" : `staff ${staffId.slice(0, 8)}`;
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
