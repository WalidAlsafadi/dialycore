import { useEffect, useState } from "react";
import { Button } from "../../../components/ui/button";
import {
  Field, formatInstant, grid, optional, staffName, TaskStatus, useTask, value, type PatientViewProps,
} from "../shared";
import { Card, Confirmation, Disclosure, Records, TextArea, usePaged } from "./common";

type Knowledge = "UNKNOWN" | "NO_KNOWN_ALLERGIES" | "KNOWN_ALLERGIES";
type Allergy = {
  id: string; substance: string; reaction: string; severity: string; notes: string | null;
  createdByUserId: string; createdAt: string;
};

const knowledge: Record<Knowledge, { title: string; meaning: string; style: string }> = {
  UNKNOWN: {
    title: "Allergy status unknown", style: "border-amber-700 text-amber-700",
    meaning: "Allergies have not been established. This does not mean the patient has none.",
  },
  NO_KNOWN_ALLERGIES: {
    title: "No known allergies", style: "border-green-700 text-green-700",
    meaning: "Staff have declared that no allergies are known.",
  },
  KNOWN_ALLERGIES: {
    title: "Known allergies", style: "border-destructive text-destructive",
    meaning: "Allergies are recorded below.",
  },
};

export function Allergies({ api, staff, patient }: PatientViewProps) {
  const base = `/patients/${patient.patientId}`;
  const list = usePaged<Allergy>(api, `${base}/allergies`);
  const task = useTask();
  const [state, setState] = useState<Knowledge | null>(null);
  const [declaring, setDeclaring] = useState<Knowledge | null>(null);
  const canWrite = staff.permissions.includes("patient.clinical.write");

  async function load() {
    setState((await api.request<{ allergyStatus: Knowledge }>(`${base}/allergy-status`)).allergyStatus);
    await list.load();
  }

  useEffect(() => { void task.run(load); }, []);

  return (
    <Card title="Allergies">
      <TaskStatus task={task} />
      {state && <p className={`rounded-lg border p-3 text-sm ${knowledge[state].style}`}>
        <strong>{knowledge[state].title}.</strong> {knowledge[state].meaning}
      </p>}
      <Records list={list} empty="No allergy records.">{(items) => (
        <ul className="divide-y text-sm">
          {items.map((entry) => <li key={entry.id} className="py-2">
            <p className="font-medium">{entry.substance} &middot; {entry.reaction} &middot; severity: {entry.severity}</p>
            {entry.notes && <p className="whitespace-pre-wrap">{entry.notes}</p>}
            <p className="text-muted-foreground">Recorded {formatInstant(entry.createdAt)} by {staffName(staff, entry.createdByUserId)}</p>
          </li>)}
        </ul>
      )}</Records>
      {canWrite && state && state !== "KNOWN_ALLERGIES" && <div className="grid gap-2">
        <Button variant="outline" size="sm" className="justify-self-start" disabled={task.busy}
          onClick={() => setDeclaring(state === "UNKNOWN" ? "NO_KNOWN_ALLERGIES" : "UNKNOWN")}>
          {state === "UNKNOWN" ? "Declare no known allergies" : "Mark allergy status unknown"}
        </Button>
        {declaring && <Confirmation busy={task.busy} onCancel={() => setDeclaring(null)}
          message={`Record "${knowledge[declaring].title}" for this patient?`}
          onConfirm={() => void task.run(async () => {
            try {
              await api.request(`${base}/allergy-status`, "PATCH", { status: declaring });
            } finally {
              setDeclaring(null);
              await load();
            }
          })} />}
      </div>}
      {canWrite && <Disclosure label="Record an allergy">
        <form className="grid gap-3" onSubmit={(event) => {
          const form = event.currentTarget;
          task.submit(event, async (data) => {
            await api.create(`${base}/allergies`, {
              substance: value(data, "substance"), reaction: value(data, "reaction"),
              severity: value(data, "severity"), notes: optional(data, "notes"),
            });
            form.reset();
            await load();
          });
        }}>
          <div className={grid}>
            <Field label="Substance" name="substance" maxLength={160} required />
            <Field label="Reaction" name="reaction" maxLength={160} required />
            <Field label="Severity" name="severity" maxLength={80} required />
          </div>
          <TextArea label="Notes" name="notes" maxLength={2000} />
          <p className="text-xs text-muted-foreground">Allergy records cannot be edited or removed in this application.</p>
          <Button className="justify-self-start" disabled={task.busy}>Save allergy</Button>
        </form>
      </Disclosure>}
    </Card>
  );
}
