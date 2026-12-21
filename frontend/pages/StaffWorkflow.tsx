import { useState, type FormEvent, type InputHTMLAttributes } from "react";
import { BrandLogo } from "../components/auth/BrandPanel";
import { Button } from "../components/ui/button";
import { Input } from "../components/ui/input";
import { StaffApi, type Staff } from "../services/staffApi";
import "./Login.css";

type Patient = { patientId: string; firstName: string; lastName: string; hospitalPatientNumber: string; dateOfBirth: string };
type State = "DRAFT" | "IN_PROGRESS" | "COMPLETED" | "TERMINATED_EARLY";
type Measurements = Record<string, string | number | boolean | null>;
type Sheet = {
  sessionId: string; patientId: string; state: State; revision: number;
  startedAt: string | null; endedAt: string | null; terminationReason: string | null;
  measurements: Measurements; signedAt: string | null; signerName: string | null;
};

const stateLabels: Record<State, string> = {
  DRAFT: "Draft", IN_PROGRESS: "In progress", COMPLETED: "Completed", TERMINATED_EARLY: "Terminated early",
};

const measurementInputs = [
  ["weightBeforeKg", "Pre-treatment weight (kg)", "number"], ["weightAfterKg", "Post-treatment weight (kg)", "number"],
  ["targetWeightKg", "Target weight (kg)", "number"], ["bpBeforeSys", "Pre-treatment systolic BP", "integer"],
  ["bpBeforeDia", "Pre-treatment diastolic BP", "integer"], ["bpAfterSys", "Post-treatment systolic BP", "integer"],
  ["bpAfterDia", "Post-treatment diastolic BP", "integer"], ["bloodFlowMlMin", "Blood flow (mL/min)", "integer"],
  ["venPressure", "Venous pressure", "integer"], ["tmp", "TMP", "integer"], ["ufr", "UFR", "number"],
  ["heparinType", "Heparin type", "text"], ["anticoagulantDose", "Anticoagulant dose", "text"],
  ["accessSite", "Access site used", "text"], ["needleSize", "Needle size", "text"],
  ["bloodTransfusionRh", "Transfusion blood group", "text"],
  ["bloodTransfusionAmount", "Transfusion amount", "number"], ["bloodTransfusionUnitType", "Transfusion unit type", "text"],
] as const;

const flags = [
  ["anticoagulationUsed", "Anticoagulation used"], ["erythropoietin", "Erythropoietin"],
  ["venofer", "Venofer"], ["bloodTransfusion", "Blood transfusion"],
] as const;

function Field({ label, ...input }: InputHTMLAttributes<HTMLInputElement> & { label: string }) {
  return <label className="grid gap-1 text-sm font-medium">{label}<Input {...input} /></label>;
}

function value(data: FormData, name: string) {
  return String(data.get(name) ?? "").trim();
}

function instant(data: FormData, name: string) {
  return value(data, name) ? new Date(value(data, name)).toISOString() : null;
}

function localDateTime(iso: string | null) {
  if (!iso) return "";
  const parsed = new Date(iso);
  return new Date(parsed.getTime() - parsed.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}

const panel = "rounded-xl border bg-card p-5 shadow-sm";
const grid = "grid gap-3 sm:grid-cols-2 lg:grid-cols-3";
const control = "min-h-10 w-full rounded-md border bg-background px-3 py-2 text-sm";

export default function StaffWorkflow() {
  const [api] = useState(() => new StaffApi());
  const [staff, setStaff] = useState<Staff | null>(null);
  const [patients, setPatients] = useState<Patient[] | null>(null);
  const [patient, setPatient] = useState<Patient | null>(null);
  const [sheets, setSheets] = useState<Sheet[]>([]);
  const [sheet, setSheet] = useState<Sheet | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const can = (permission: string) => Boolean(staff?.permissions.includes(permission));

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

  async function openPatient(id: string) {
    setPatient(null);
    setSheet(null);
    setSheets([]);
    const found = await api.request<Patient>(`/patients/${id}`);
    setPatient(found);
    if (can("treatment.read")) setSheets(await api.request<Sheet[]>(`/treatment-sheets?patientId=${id}`));
  }

  function updateSheet(updated: Sheet) {
    setSheet(updated);
    setSheets((current) => [updated, ...current.filter(({ sessionId }) => sessionId !== updated.sessionId)]);
  }

  const busyStatus = busy && <p role="status" className="text-sm text-muted-foreground">Working&hellip;</p>;
  const errorStatus = error && <p role="alert" className="rounded-lg border border-destructive p-3 text-sm">{error}</p>;

  if (!staff) return (
    <main className="mx-auto grid min-h-screen max-w-md content-center gap-4 p-5">
      <BrandLogo />
      <form className={`${panel} grid gap-4`} onSubmit={(event) => submit(event, async (data) => {
        setStaff(await api.login(value(data, "username"), String(data.get("password") ?? "")));
      })}>
        <h1 className="text-xl font-semibold">Staff sign-in</h1>
        <Field label="Username" name="username" autoComplete="username" required />
        <Field label="Password" name="password" type="password" autoComplete="current-password" required />
        {errorStatus}
        {busyStatus}
        <Button disabled={busy}>Sign in</Button>
      </form>
    </main>
  );

  return (
    <main className="mx-auto grid max-w-6xl gap-4 p-5">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <BrandLogo compact />
        <div className="flex items-center gap-3">
          <span className="text-sm">{staff.displayName}</span>
          <Button variant="outline" disabled={busy} onClick={() => void run(async () => {
            await api.logout();
            setStaff(null);
            setPatients(null);
            setPatient(null);
            setSheet(null);
            setSheets([]);
          })}>Sign out</Button>
        </div>
      </header>
      {errorStatus}
      {busyStatus}
      {!can("patient.read") && <p>Your staff role has no patient access.</p>}
      {can("patient.read") && (
        <section className={panel} aria-labelledby="staff-patients">
          <h1 id="staff-patients" className="text-xl font-semibold">Patients</h1>
          <form className="mt-3 flex flex-wrap items-end gap-3" onSubmit={(event) => submit(event, async (data) => {
            setPatients(await api.request<Patient[]>(`/patients?search=${encodeURIComponent(value(data, "search"))}`));
          })}>
            <Field label="Search by name or patient number" name="search" />
            <Button disabled={busy}>Search</Button>
          </form>
          {patients?.length === 0 && <p role="status" className="mt-3 text-sm">No patients found.</p>}
          {!!patients?.length && (
            <ul className="mt-3 divide-y">
              {patients.map((entry) => (
                <li key={entry.patientId}>
                  <Button variant="ghost" disabled={busy} onClick={() => void run(() => openPatient(entry.patientId))}>
                    {entry.firstName} {entry.lastName} &middot; {entry.hospitalPatientNumber}
                  </Button>
                </li>
              ))}
            </ul>
          )}
        </section>
      )}
      {can("patient.create") && (
        <form className={panel} onSubmit={(event) => submit(event, async (data) => {
          const created = await api.request<Patient>("/patients", "POST", {
            firstName: value(data, "firstName"), middleName: value(data, "middleName") || null,
            lastName: value(data, "lastName"), dateOfBirth: value(data, "dateOfBirth"),
            gender: value(data, "gender"), hospitalPatientNumber: value(data, "hospitalPatientNumber"),
            governmentId: value(data, "governmentId"), bloodGroup: value(data, "bloodGroup") || null,
          });
          setPatient(created);
          setSheet(null);
          setSheets([]);
        })}>
          <h2 className="mb-3 text-lg font-semibold">Register patient</h2>
          <div className={grid}>
            <Field label="First name" name="firstName" required />
            <Field label="Middle name" name="middleName" />
            <Field label="Last name" name="lastName" required />
            <Field label="Date of birth" name="dateOfBirth" type="date" required />
            <div className="grid gap-1 text-sm font-medium">
              <label htmlFor="staff-patient-gender">Gender</label>
              <select id="staff-patient-gender" name="gender" className={control} defaultValue="UNKNOWN">
                <option value="UNKNOWN">Unknown</option><option value="FEMALE">Female</option>
                <option value="MALE">Male</option><option value="OTHER">Other</option>
              </select>
            </div>
            <Field label="Hospital patient number" name="hospitalPatientNumber" placeholder="DEMO-HOSP-000001" required />
            <Field label="Government ID" name="governmentId" placeholder="DEMO-GOV-00000001" required />
            <Field label="Blood group" name="bloodGroup" />
          </div>
          <Button className="mt-4" disabled={busy}>Register patient</Button>
        </form>
      )}
      {patient && (
        <section className={panel}>
          <h2 className="text-lg font-semibold">{patient.firstName} {patient.lastName}</h2>
          <p className="text-sm text-muted-foreground">{patient.hospitalPatientNumber} &middot; Born {patient.dateOfBirth}</p>
          {can("treatment.write") && (
            <Button className="mt-3" disabled={busy} onClick={() => void run(async () => {
              updateSheet(await api.request<Sheet>("/treatment-sheets", "POST", { patientId: patient.patientId }));
            })}>New treatment sheet</Button>
          )}
          {!!sheets.length && (
            <ul className="mt-3 divide-y">
              {sheets.map((entry) => <li key={entry.sessionId}>
                <Button variant="ghost" disabled={busy} onClick={() => void run(async () => {
                  setSheet(await api.request<Sheet>(`/treatment-sheets/${entry.sessionId}`));
                })}>
                  {entry.startedAt ? new Date(entry.startedAt).toLocaleString() : "Unstarted treatment"}
                  {" \u00b7 "}{entry.signedAt ? "Signed" : stateLabels[entry.state]}
                </Button>
              </li>)}
            </ul>
          )}
        </section>
      )}
      {sheet && <div key={`${sheet.sessionId}-${sheet.revision}`}><SheetEditor sheet={sheet} busy={busy}
        canEdit={can("treatment.write")} canSign={can("treatment.sign")}
        onSave={(data) => run(async () => {
          const measurements: Measurements = {};
          for (const [name, , type] of measurementInputs) {
            const input = value(data, name);
            measurements[name] = input ? (type === "text" ? input : Number(input)) : null;
          }
          for (const [name] of flags) {
            const chosen = value(data, name);
            measurements[name] = chosen ? chosen === "yes" : null;
          }
          measurements.medicationDuringDialysis = value(data, "medicationDuringDialysis") || null;
          measurements.notes = value(data, "notes") || null;
          updateSheet(await api.request<Sheet>(`/treatment-sheets/${sheet.sessionId}`, "PUT", {
            revision: sheet.revision, state: value(data, "state"), startedAt: instant(data, "startedAt"),
            endedAt: instant(data, "endedAt"), terminationReason: value(data, "terminationReason") || null, measurements,
          }));
        })}
        onSign={() => run(async () => {
          updateSheet(await api.request<Sheet>(`/treatment-sheets/${sheet.sessionId}/sign`, "POST", { revision: sheet.revision }));
        })} /></div>}
    </main>
  );
}

function SheetEditor({ sheet, busy, canEdit, canSign, onSave, onSign }: {
  sheet: Sheet; busy: boolean; canEdit: boolean; canSign: boolean;
  onSave: (data: FormData) => Promise<void>; onSign: () => Promise<void>;
}) {
  const [confirming, setConfirming] = useState(false);
  const finished = sheet.state === "COMPLETED" || sheet.state === "TERMINATED_EARLY";
  const states: State[] = sheet.state === "DRAFT" ? ["DRAFT", "IN_PROGRESS"] : sheet.state === "IN_PROGRESS"
    ? ["IN_PROGRESS", "COMPLETED", "TERMINATED_EARLY"] : [sheet.state];
  return (
    <section className={panel} aria-labelledby="staff-treatment-sheet">
      <h2 id="staff-treatment-sheet" className="text-lg font-semibold">Treatment sheet</h2>
      {sheet.signedAt && <p role="status" className="mt-2 text-sm">Signed and locked by {sheet.signerName} on {new Date(sheet.signedAt).toLocaleString()}.</p>}
      <form className="mt-3 grid gap-4" onSubmit={(event) => {
        event.preventDefault();
        void onSave(new FormData(event.currentTarget));
      }}>
        <fieldset className="grid gap-4" disabled={busy || !canEdit || !!sheet.signedAt || confirming}>
          <div className={grid}>
            <div className="grid gap-1 text-sm font-medium">
              <label htmlFor="treatment-sheet-status">Status</label>
              <select id="treatment-sheet-status" name="state" defaultValue={sheet.state} className={control}>
                {states.map((state) => <option value={state} key={state}>{stateLabels[state]}</option>)}
              </select>
            </div>
            <Field label="Actual start" name="startedAt" type="datetime-local" defaultValue={localDateTime(sheet.startedAt)} />
            <Field label="Actual end" name="endedAt" type="datetime-local" defaultValue={localDateTime(sheet.endedAt)} />
            <Field label="Early termination reason" name="terminationReason" defaultValue={sheet.terminationReason ?? ""} />
            {measurementInputs.map(([name, label, type]) => (
              <Field key={name} label={label} name={name} type={type === "text" ? "text" : "number"}
                step={type === "number" ? "any" : undefined} defaultValue={String(sheet.measurements[name] ?? "")} />
            ))}
            {flags.map(([name, label]) => <div key={name} className="grid gap-1 text-sm font-medium">
              <label htmlFor={`sheet-${name}`}>{label}</label>
              <select id={`sheet-${name}`} name={name}
                defaultValue={sheet.measurements[name] == null ? "" : sheet.measurements[name] ? "yes" : "no"} className={control}>
                <option value="">Unrecorded</option><option value="yes">Yes</option><option value="no">No</option>
              </select>
            </div>)}
          </div>
          <div className="grid gap-1 text-sm font-medium">
            <label htmlFor="sheet-medication">Medication during dialysis</label>
            <textarea id="sheet-medication" name="medicationDuringDialysis" className={control}
              defaultValue={String(sheet.measurements.medicationDuringDialysis ?? "")} />
          </div>
          <div className="grid gap-1 text-sm font-medium">
            <label htmlFor="sheet-notes">Notes</label>
            <textarea id="sheet-notes" name="notes" className={control} defaultValue={String(sheet.measurements.notes ?? "")} />
          </div>
          {canEdit && !sheet.signedAt && <Button className="justify-self-start">Save treatment sheet</Button>}
        </fieldset>
      </form>
      {finished && canSign && !sheet.signedAt && (
        <div className="mt-4 flex flex-wrap items-center gap-3">
          {confirming ? <>
            <span className="text-sm">Sign and lock the last saved version?</span>
            <Button disabled={busy} onClick={() => void onSign()}>Confirm signature</Button>
            <Button disabled={busy} variant="outline" onClick={() => setConfirming(false)}>Cancel</Button>
          </> : <Button disabled={busy} variant="outline" onClick={() => setConfirming(true)}>Sign &amp; lock</Button>}
        </div>
      )}
    </section>
  );
}
