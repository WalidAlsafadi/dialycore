import { useEffect, useState, type ReactNode } from "react";
import { Droplets, Edit, HeartPulse, Pill, Scale, Shield, Stethoscope, Syringe, Waypoints } from "lucide-react";
import { Button } from "../../components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "../../components/ui/card";
import { Input } from "../../components/ui/input";
import { Label } from "../../components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/table";
import { Textarea } from "../../components/ui/textarea";
import { PatientContext } from "./PatientSearch";
import { unavailable, useRelated, type Access, type Condition, type Order } from "./related";
import { SectionHeader,
  ConfirmButton, formatInstant, grid, optional, optionalNumber, staffName, TaskStatus, useTask,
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
const statusStyles: Record<PrescriptionStatus, string> = {
  DRAFT: "bg-yellow-100 text-yellow-800", ISSUED: "bg-green-100 text-green-800",
  SUPERSEDED: "bg-gray-100 text-gray-600", DISCONTINUED: "bg-red-100 text-red-800",
};

export const settingFields = [
  ["dryWeightKg", "Dry weight (kg)", "decimal"], ["orderedDurationHours", "Ordered duration (hours)", "decimal"],
  ["frequencyPerWeek", "Sessions per week", "integer"], ["bloodFlowMlMin", "Prescribed blood flow (mL/min)", "integer"],
  ["dialysateFlowMlMin", "Dialysate flow (mL/min)", "integer"], ["dialyzerType", "Dialyzer type", "text"],
  ["anticoagulationPlan", "Anticoagulation plan", "text"], ["notes", "Prescription notes", "text"],
] as const;
type SettingName = typeof settingFields[number][0];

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
    {props.patient && <DoctorOrder key={props.patient.patientId} {...props} patient={props.patient} />}
  </>;
}

function Section({ icon: Icon, title, children }: { icon: typeof Pill; title: string; children: ReactNode }) {
  return (
    <div className="space-y-3">
      <h3 className="font-medium flex items-center gap-2"><Icon className="h-4 w-4" aria-hidden="true" /> {title}</h3>
      {children}
    </div>
  );
}

/** A value kept by another record, shown in the sheet's field style. */
function ReadOnly({ label, value }: { label: string; value: string }) {
  return (
    <div className="space-y-2">
      <Label>{label}<Input className="mt-2" value={value} disabled readOnly /></Label>
    </div>
  );
}

type Serology = { serologyId: string; testMarker: string; collectedAt: string };

function SerologyRow({ api, staff, patient }: PatientViewProps) {
  const records = useRelated<Serology[]>(api, staff, "laboratory.serology.read",
    `/viral-serologies?patientId=${patient.patientId}&limit=100`);
  const [latest, setLatest] = useState<Record<string, { result: string; date: string }>>({});

  useEffect(() => {
    if (!records) return;
    const newest = new Map<string, Serology>();
    [...records].sort((a, b) => a.collectedAt.localeCompare(b.collectedAt))
      .forEach((record) => newest.set(record.testMarker, record));
    newest.forEach((record, marker) => {
      api.request<{ versionNumber: number; result: string }[]>(`/viral-serologies/${record.serologyId}/results`)
        .then((versions) => {
          const current = [...versions].sort((a, b) => b.versionNumber - a.versionNumber)[0];
          if (current) {
            setLatest((known) => ({ ...known, [marker]: { result: current.result, date: record.collectedAt.slice(0, 10) } }));
          }
        }, () => {});
    });
  }, [records]);

  const shown = (marker: string) => records ? latest[marker]?.result ?? "Not recorded" : unavailable(records);
  const date = Object.values(latest).map((entry) => entry.date).sort().pop();
  return (
    <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
      <ReadOnly label="Date" value={date ?? "-"} />
      <ReadOnly label="HCV (anti-HCV)" value={shown("anti-HCV")} />
      <ReadOnly label="HBV (HBsAg)" value={shown("HBsAg")} />
      <ReadOnly label="HIV" value={shown("HIV")} />
    </div>
  );
}

function DoctorOrder(props: PatientViewProps) {
  const { api, staff, patient } = props;
  const [versions, setVersions] = useState<Prescription[] | null>(null);
  const [selectedId, setSelectedId] = useState("");
  const [editing, setEditing] = useState(false);
  const [acknowledgments, setAcknowledgments] = useState<Acknowledgment[]>([]);
  const task = useTask();
  const has = (permission: string) => staff.permissions.includes(permission);
  const canPrescribe = staff.roles.includes("PHYSICIAN") && has("orders.issue");
  const current = versions?.find(({ status }) => status === "ISSUED") ?? versions?.[0];
  const selected = versions?.find(({ versionId }) => versionId === selectedId) ?? current;
  const canAcknowledge = staff.roles.includes("NURSE") && has("orders.acknowledge") && selected?.status === "ISSUED"
    && !acknowledgments.some((entry) => entry.nurseUserId === staff.staffId);

  const conditions = useRelated<Condition[]>(api, staff, "patient.clinical.read",
    `/patients/${patient.patientId}/medical-conditions?limit=100`);
  const accesses = useRelated<Access[]>(api, staff, "treatment.access.read",
    `/vascular-accesses?patientId=${patient.patientId}&limit=100`);
  const orders = useRelated<Order[]>(api, staff, "orders.read", `/medication-orders?patientId=${patient.patientId}&limit=100`);
  const access = accesses?.find((entry) => entry.isPrimary && !entry.endedDate);
  const active = orders?.filter((entry) => entry.courseStatus === "PRESCRIBED");

  async function load() {
    const found = await api.request<Prescription[]>(`/prescriptions?patientId=${patient.patientId}&limit=100`);
    // Newest first, so the current order and the history read the same way.
    setVersions(found.sort((a, b) => b.createdAt.localeCompare(a.createdAt) || b.versionNumber - a.versionNumber));
  }

  async function loadAcknowledgments(versionId: string) {
    setAcknowledgments(await api.request<Acknowledgment[]>(`/prescriptions/${versionId}/acknowledgments`));
  }

  useEffect(() => { void task.run(load); }, []);
  useEffect(() => {
    setAcknowledgments([]);
    if (selected) void task.run(() => loadAcknowledgments(selected.versionId));
  }, [selected?.versionId, selected?.status]);

  function transition(action: "issue" | "discontinue", versionId: string) {
    void task.run(async () => {
      try {
        await api.request<Prescription>(`/prescriptions/${versionId}/${action}`, "POST");
      } finally {
        // Also after a conflict, so the sheet shows what another user changed.
        await load();
      }
    });
  }

  function field(name: SettingName) {
    const [, label, type] = settingFields.find(([field]) => field === name)!;
    const shown = selected?.settings[name];
    const id = `rx-${name}`;
    return (
      <div key={`${name}-${selected?.versionId}-${editing}`} className="space-y-2">
        <Label htmlFor={id}>{label}</Label>
        {name === "notes" || name === "anticoagulationPlan"
          ? <Textarea id={id} name={name} disabled={!editing} maxLength={name === "notes" ? 4000 : 1000}
            defaultValue={shown ?? ""} />
          : <Input id={id} name={name} disabled={!editing} type={type === "text" ? "text" : "number"}
            maxLength={type === "text" ? 120 : undefined}
            min={type === "integer" ? 1 : type === "decimal" ? "0.01" : undefined}
            step={type === "decimal" ? "any" : undefined} defaultValue={shown ?? ""} />}
      </div>
    );
  }

  const two = "grid grid-cols-1 md:grid-cols-2 gap-4";
  return <>
    <TaskStatus task={task} />
    <Card>
      <form onSubmit={(event) => task.submit(event, async (data) => {
        const settings = Object.fromEntries(settingFields.map(([name, , type]) =>
          [name, type === "text" ? optional(data, name) : optionalNumber(data, name)]));
        const draft = await api.create<Prescription>("/prescriptions", {
          patientId: patient.patientId, prescriptionId: selected?.prescriptionId ?? null, settings,
        });
        setEditing(false);
        await load();
        setSelectedId(draft.versionId);
      })}>
        <CardHeader className="flex flex-col sm:flex-row items-start sm:items-center justify-between gap-3">
          <div>
            <CardTitle>Doctor Order Sheet</CardTitle>
            <CardDescription>
              {editing ? "Saving creates a new draft version. It applies to treatment only after you issue it."
                : !versions ? "Loading the order\u2026"
                : !selected ? "No prescription has been written for this patient."
                : <>Version {selected.versionNumber}{selected.issuedAt
                  ? <>, issued {formatInstant(selected.issuedAt)} by {staffName(staff, selected.issuedByUserId)}</>
                  : <>, not issued</>}</>}
            </CardDescription>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {selected && !editing && <span className={`rounded-full px-2 py-0.5 text-xs font-semibold ${statusStyles[selected.status]}`}>
              {prescriptionStatusLabels[selected.status]}</span>}
            {canPrescribe && versions && !editing && <Button type="button" variant="outline" size="sm"
              disabled={task.busy} onClick={() => setEditing(true)}>
              <Edit className="mr-2 h-4 w-4" aria-hidden="true" /> {selected ? "Edit Sheet" : "New prescription"}
            </Button>}
            {editing && <>
              <Button type="button" variant="outline" size="sm" onClick={() => setEditing(false)}>Cancel</Button>
              <Button size="sm" disabled={task.busy}>Save draft</Button>
            </>}
            {!editing && canPrescribe && selected?.status === "DRAFT" && <span key={`issue-${selected.versionId}`}>
              <ConfirmButton label="Issue version" disabled={task.busy}
                prompt="Issuing locks this version and supersedes the currently issued one."
                onConfirm={() => transition("issue", selected.versionId)} /></span>}
            {!editing && canPrescribe && selected?.status === "ISSUED" && <span key={`stop-${selected.versionId}`}>
              <ConfirmButton label="Discontinue" disabled={task.busy} prompt="Discontinue this issued version?"
                onConfirm={() => transition("discontinue", selected.versionId)} /></span>}
            {!editing && canAcknowledge && <span key={`ack-${selected!.versionId}`}>
              <ConfirmButton label="Acknowledge this version" disabled={task.busy}
                prompt="Record that you personally reviewed this exact version?"
                onConfirm={() => void task.run(async () => {
                  await api.request(`/prescriptions/${selected!.versionId}/acknowledgments`, "POST");
                  await loadAcknowledgments(selected!.versionId);
                })} /></span>}
          </div>
        </CardHeader>

        <CardContent className="space-y-6">
          <Section icon={HeartPulse} title="HD Order Details">
            <ReadOnly label="Recorded diagnoses (cause of HD)" value={conditions
              ? conditions.map((entry) => entry.conditionName).join("; ") || "None recorded" : unavailable(conditions)} />
          </Section>
          <Section icon={Droplets} title="Blood Group RH & Transfusion">
            <div className={two}>
              <ReadOnly label="Blood Group RH" value={patient.bloodGroup ?? "Unknown"} />
              <ReadOnly label="Blood Transfusion" value="Recorded on each dialysis sheet" />
            </div>
          </Section>
          <Section icon={Shield} title="Viral Serology"><SerologyRow {...props} /></Section>
          <Section icon={Syringe} title="Anti-Coagulant">{field("anticoagulationPlan")}</Section>
          <Section icon={Scale} title="Dry Weight"><div className={two}>{field("dryWeightKg")}</div></Section>
          <Section icon={Waypoints} title="IV Access">
            <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
              <ReadOnly label="Current access" value={accesses ? access?.accessType ?? "None recorded" : unavailable(accesses)} />
              <ReadOnly label="Site and side" value={access ? `${access.site}, ${access.side}` : "-"} />
              <ReadOnly label="Since" value={access?.establishedDate ?? "-"} />
            </div>
          </Section>
          <Section icon={Stethoscope} title="HD Prescription">
            <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
              {field("orderedDurationHours")}{field("frequencyPerWeek")}{field("bloodFlowMlMin")}
              {field("dialysateFlowMlMin")}{field("dialyzerType")}
            </div>
          </Section>
          <Section icon={Pill} title="Active Medications">
            {!active ? <p className="text-sm text-muted-foreground">{unavailable(orders)}</p>
              : !active.length ? <p className="text-sm text-muted-foreground">No active medication orders.</p>
              : <Table>
                <TableHeader><TableRow>
                  <TableHead>Drug</TableHead><TableHead>Strength</TableHead><TableHead>Dose</TableHead>
                  <TableHead>Frequency</TableHead>
                </TableRow></TableHeader>
                <TableBody>{active.map((entry) => <TableRow key={entry.orderId}>
                  <TableCell className="font-medium">{entry.drugNameSnapshot}</TableCell>
                  <TableCell>{entry.strengthValueSnapshot} {entry.strengthUnitSnapshot}</TableCell>
                  <TableCell>{entry.prescribedDose} {entry.doseUnit}</TableCell>
                  <TableCell>{entry.frequency}</TableCell>
                </TableRow>)}</TableBody>
              </Table>}
          </Section>
          {field("notes")}
          {!!acknowledgments.length && !editing && <div className="border-t pt-4 text-sm" role="status">
            <p className="font-medium">Nurse acknowledgments of this version</p>
            <ul className="mt-1 text-muted-foreground">
              {acknowledgments.map((entry) => <li key={entry.acknowledgmentId}>
                {staffName(staff, entry.nurseUserId)}, {formatInstant(entry.acknowledgedAt)}
              </li>)}
            </ul>
          </div>}
        </CardContent>
      </form>
    </Card>

    {!!versions?.length && <Card>
      <CardHeader>
        <CardTitle>Order history</CardTitle>
        <CardDescription>Issued versions are kept unchanged. Choose one to view it above.</CardDescription>
      </CardHeader>
      <CardContent>
        <Table>
          <TableHeader><TableRow>
            <TableHead>Version</TableHead><TableHead>Status</TableHead><TableHead>Created</TableHead>
            <TableHead className="hidden sm:table-cell">Dry weight</TableHead><TableHead className="text-right">Actions</TableHead>
          </TableRow></TableHeader>
          <TableBody>{versions.map((version) => <TableRow key={version.versionId}
            data-state={version.versionId === selected?.versionId ? "selected" : undefined}>
            <TableCell>{version.versionNumber}</TableCell>
            <TableCell>{prescriptionStatusLabels[version.status]}</TableCell>
            <TableCell>{formatInstant(version.createdAt)}</TableCell>
            <TableCell className="hidden sm:table-cell">{version.settings.dryWeightKg ?? "-"}</TableCell>
            <TableCell className="text-right">
              <Button variant="outline" size="sm" aria-label={`View version ${version.versionNumber}`}
                onClick={() => { setEditing(false); setSelectedId(version.versionId); }}>View</Button>
            </TableCell>
          </TableRow>)}</TableBody>
        </Table>
      </CardContent>
    </Card>}
  </>;
}
