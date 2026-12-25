import { useState } from "react";
import { Button } from "../../components/ui/button";
import { PrescriptionSettingsList, type Prescription, type PrescriptionSettings } from "./PrescriptionsSection";
import { control, Field, formatInstant, grid, panel, value } from "./shared";

export type State = "DRAFT" | "IN_PROGRESS" | "COMPLETED" | "TERMINATED_EARLY";
export type Measurements = Record<string, string | number | boolean | null>;
export type Sheet = {
  sessionId: string; patientId: string; state: State; revision: number;
  startedAt: string | null; endedAt: string | null; terminationReason: string | null;
  measurements: Measurements; signedAt: string | null; signerName: string | null;
  prescriptionVersionId: string | null; prescriptionSnapshot: PrescriptionSettings | null;
  scheduleOccurrenceId?: string; vascularAccessId?: string;
  vascularAccessSnapshot?: { accessType: string; site: string; side: string; establishedDate: string };
};

export const stateLabels: Record<State, string> = {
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

/**
 * Changes only when the editor's content does. Recording an event, linking an appointment or selecting an access raises the
 * revision without touching these fields, and must not discard what is typed but not yet saved.
 */
export function editorContent(sheet: Sheet) {
  return JSON.stringify([sheet.sessionId, sheet.state, sheet.startedAt, sheet.endedAt, sheet.terminationReason,
    sheet.measurements, sheet.signedAt]);
}

export function readMeasurements(data: FormData): Measurements {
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
  return measurements;
}

export function localDateTime(iso: string | null) {
  if (!iso) return "";
  const parsed = new Date(iso);
  return new Date(parsed.getTime() - parsed.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}

export function TreatmentSheetEditor({ sheet, issued, busy, canEdit, canSign, onSave, onSign }: {
  sheet: Sheet; issued: Prescription[]; busy: boolean; canEdit: boolean; canSign: boolean;
  onSave: (data: FormData) => Promise<void>; onSign: () => Promise<void>;
}) {
  const [confirming, setConfirming] = useState(false);
  const finished = sheet.state === "COMPLETED" || sheet.state === "TERMINATED_EARLY";
  const states: State[] = sheet.state === "DRAFT" ? ["DRAFT", "IN_PROGRESS"] : sheet.state === "IN_PROGRESS"
    ? ["IN_PROGRESS", "COMPLETED", "TERMINATED_EARLY"] : [sheet.state];
  return (
    <section className={panel} aria-labelledby="staff-treatment-sheet">
      <h2 id="staff-treatment-sheet" className="text-2xl font-semibold leading-none tracking-tight">Treatment sheet</h2>
      {sheet.signedAt && <p role="status" className="mt-2 text-sm">Signed and locked by {sheet.signerName} on {new Date(sheet.signedAt).toLocaleString()}.</p>}
      {sheet.prescriptionSnapshot && (
        <div className="mt-3 grid gap-2 rounded-lg border p-3">
          <h3 className="text-sm font-semibold">Prescription recorded at start</h3>
          <PrescriptionSettingsList settings={sheet.prescriptionSnapshot} />
        </div>
      )}
      <form className="mt-3 grid gap-4" onSubmit={(event) => {
        event.preventDefault();
        void onSave(new FormData(event.currentTarget));
      }}>
        <fieldset className="grid gap-4" disabled={busy || !canEdit || !!sheet.signedAt || confirming}>
          {sheet.state === "DRAFT" && issued.length > 0 && (
            <div className="grid gap-1 text-sm font-medium">
              <label htmlFor="sheet-prescription">Prescription version for starting</label>
              <select id="sheet-prescription" name="prescriptionVersionId" className={control} defaultValue="">
                <option value="">None selected</option>
                {issued.map((version) => <option key={version.versionId} value={version.versionId}>
                  Version {version.versionNumber}, issued {formatInstant(version.issuedAt)} (prescription {version.prescriptionId.slice(0, 8)})
                </option>)}
              </select>
              <p className="text-xs font-normal text-muted-foreground">
                Acknowledge the version under Prescriptions first. Leave the target weight empty to take the prescribed value.
              </p>
            </div>
          )}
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
