import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { PatientContext } from "./PatientSearch";
import { SectionHeader,
  ConfirmButton, control, Field, formatInstant, grid, optional, optionalNumber, panel, staffName, TaskStatus, useTask,
  type PatientViewProps, type StaffSectionProps,
} from "./shared";

export type PrescriptionStatus = "DRAFT" | "ISSUED" | "SUPERSEDED" | "DISCONTINUED";
export type PrescriptionSettings = {
  dryWeightKg: number | null; orderedDurationHours: number | null; frequencyPerWeek: number | null;
  bloodFlowMlMin: number | null; dialysateFlowMlMin: number | null; dialyzerType: string | null;
  anticoagulationPlan: string | null; notes: string | null;
};
export type Prescription = {
  versionId: string; prescriptionId: string; patientId: string; versionNumber: number; status: PrescriptionStatus;
  settings: PrescriptionSettings; issuedByUserId: string | null; issuedAt: string | null; createdAt: string;
};
type Acknowledgment = { acknowledgmentId: string; versionId: string; nurseUserId: string; acknowledgedAt: string };

export const prescriptionStatusLabels: Record<PrescriptionStatus, string> = {
  DRAFT: "Draft", ISSUED: "Issued", SUPERSEDED: "Superseded", DISCONTINUED: "Discontinued",
};

export const settingFields = [
  ["dryWeightKg", "Dry weight (kg)", "decimal"], ["orderedDurationHours", "Ordered duration (hours)", "decimal"],
  ["frequencyPerWeek", "Sessions per week", "integer"], ["bloodFlowMlMin", "Prescribed blood flow (mL/min)", "integer"],
  ["dialysateFlowMlMin", "Dialysate flow (mL/min)", "integer"], ["dialyzerType", "Dialyzer type", "text"],
  ["anticoagulationPlan", "Anticoagulation plan", "text"], ["notes", "Prescription notes", "text"],
] as const;

export function PrescriptionSettingsList({ settings }: { settings: PrescriptionSettings }) {
  return (
    <dl className={grid}>
      {settingFields.map(([name, label]) => <div key={name}>
        <dt className="text-xs text-muted-foreground">{label}</dt>
        <dd className="whitespace-pre-wrap text-sm">{settings[name] ?? "Not specified"}</dd>
      </div>)}
    </dl>
  );
}

export default function PrescriptionsSection(props: StaffSectionProps) {
  return <>
    <SectionHeader title="Prescriptions" subtitle="Doctor's orders and nurse acknowledgment." />
    <PatientContext {...props} />
    {props.patient && <PatientPrescriptions key={props.patient.patientId} {...props} patient={props.patient} />}
  </>;
}

type Form = { prescriptionId: string | null; settings: PrescriptionSettings | null };

function PatientPrescriptions({ api, staff, patient }: PatientViewProps) {
  const [versions, setVersions] = useState<Prescription[] | null>(null);
  const [selectedId, setSelectedId] = useState("");
  const [form, setForm] = useState<Form | null>(null);
  const [acknowledged, setAcknowledged] = useState<Record<string, string>>({});
  const task = useTask();
  const has = (permission: string) => staff.permissions.includes(permission);
  const canPrescribe = staff.roles.includes("PHYSICIAN") && has("orders.issue");
  const canAcknowledge = staff.roles.includes("NURSE") && has("orders.acknowledge");
  const selected = versions?.find(({ versionId }) => versionId === selectedId);

  async function load() {
    setVersions(await api.request<Prescription[]>(`/prescriptions?patientId=${patient.patientId}&limit=100`));
  }

  useEffect(() => { void task.run(load); }, []);

  function transition(action: "issue" | "discontinue", versionId: string) {
    void task.run(async () => {
      try {
        await api.request<Prescription>(`/prescriptions/${versionId}/${action}`, "POST");
      } finally {
        // Also after a conflict, so the list shows what another user changed.
        await load();
      }
    });
  }

  return <>
    <TaskStatus task={task} />
    <section className={panel} aria-labelledby="prescription-history">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="prescription-history" className="text-2xl font-semibold leading-none tracking-tight">Prescription versions</h2>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" disabled={task.busy} onClick={() => void task.run(load)}>Reload</Button>
          {canPrescribe && <Button disabled={task.busy} onClick={() => setForm({ prescriptionId: null, settings: null })}>
            New prescription
          </Button>}
        </div>
      </div>
      {versions?.length === 0 && <p role="status" className="mt-3 text-sm">
        No prescription versions are visible to you for this patient.
      </p>}
      {!!versions?.length && (
        <ul className="mt-3 divide-y">
          {versions.map((version) => <li key={version.versionId}>
            <Button variant="ghost" aria-pressed={version.versionId === selectedId}
              className="h-auto min-h-10 whitespace-normal text-left" onClick={() => setSelectedId(version.versionId)}>
              Version {version.versionNumber} &middot; {prescriptionStatusLabels[version.status]} &middot; created {formatInstant(version.createdAt)}
              {" "}&middot; prescription {version.prescriptionId.slice(0, 8)}
            </Button>
          </li>)}
        </ul>
      )}
    </section>

    {selected && (
      <section className={`${panel} grid gap-4`} aria-labelledby="prescription-detail">
        <div>
          <h2 id="prescription-detail" className="text-2xl font-semibold leading-none tracking-tight">
            Version {selected.versionNumber}: {prescriptionStatusLabels[selected.status]}
          </h2>
          {selected.issuedAt && <p className="text-sm text-muted-foreground">
            Issued {formatInstant(selected.issuedAt)} by {staffName(staff, selected.issuedByUserId)}
          </p>}
        </div>
        <PrescriptionSettingsList settings={selected.settings} />
        {acknowledged[selected.versionId] && <p role="status" className="text-sm">
          Your acknowledgment of this version is recorded ({formatInstant(acknowledged[selected.versionId])}).
        </p>}
        <div className="flex flex-wrap items-center gap-3">
          {canPrescribe && selected.status === "DRAFT" && <span key={`issue-${selected.versionId}`}><ConfirmButton
            label="Issue version" disabled={task.busy}
            prompt="Issuing locks this version and supersedes the currently issued one."
            onConfirm={() => transition("issue", selected.versionId)} /></span>}
          {canPrescribe && selected.status === "ISSUED" && <span key={`stop-${selected.versionId}`}><ConfirmButton
            label="Discontinue" disabled={task.busy} prompt="Discontinue this issued version?"
            onConfirm={() => transition("discontinue", selected.versionId)} /></span>}
          {canPrescribe && <Button variant="outline" disabled={task.busy}
            onClick={() => setForm({ prescriptionId: selected.prescriptionId, settings: selected.settings })}>
            Draft a new version from this one
          </Button>}
          {canAcknowledge && selected.status === "ISSUED" && !acknowledged[selected.versionId] && <span key={`ack-${selected.versionId}`}><ConfirmButton label="Acknowledge this version" disabled={task.busy}
            prompt="Record that you personally reviewed this exact version?"
            onConfirm={() => void task.run(async () => {
              const record = await api.request<Acknowledgment>(`/prescriptions/${selected.versionId}/acknowledgments`, "POST");
              setAcknowledged((current) => ({ ...current, [record.versionId]: record.acknowledgedAt }));
            })} /></span>}
        </div>
      </section>
    )}

    {canPrescribe && form && (
      <form key={`${form.prescriptionId ?? "new"}-${form.settings ? "copy" : "blank"}`} className={`${panel} grid gap-4`}
        onSubmit={(event) => task.submit(event, async (data) => {
          const settings = Object.fromEntries(settingFields.map(([name, , type]) =>
            [name, type === "text" ? optional(data, name) : optionalNumber(data, name)]));
          const draft = await api.create<Prescription>("/prescriptions", {
            patientId: patient.patientId, prescriptionId: form.prescriptionId, settings,
          });
          setForm(null);
          await load();
          setSelectedId(draft.versionId);
        })}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">
          {form.prescriptionId ? "Draft a new version" : "Draft a new prescription"}
        </h2>
        <p className="text-sm text-muted-foreground">
          Saved as a draft. It does not apply to treatment until you issue it.
        </p>
        <div className={grid}>
          {settingFields.map(([name, label, type]) => type === "text" && name !== "dialyzerType"
            ? <div key={name} className="grid gap-1 text-sm font-medium">
              <label htmlFor={`rx-${name}`}>{label}</label>
              <textarea id={`rx-${name}`} name={name} className={control} maxLength={name === "notes" ? 4000 : 1000}
                defaultValue={form.settings?.[name] ?? ""} />
            </div>
            : <Field key={name} label={label} name={name} type={type === "text" ? "text" : "number"}
              maxLength={type === "text" ? 120 : undefined}
              min={type === "integer" ? 1 : type === "decimal" ? "0.01" : undefined}
              step={type === "decimal" ? "any" : undefined} defaultValue={form.settings?.[name] ?? ""} />)}
        </div>
        <div className="flex gap-3">
          <Button disabled={task.busy}>Save draft</Button>
          <Button type="button" variant="outline" disabled={task.busy} onClick={() => setForm(null)}>Cancel</Button>
        </div>
      </form>
    )}
  </>;
}
