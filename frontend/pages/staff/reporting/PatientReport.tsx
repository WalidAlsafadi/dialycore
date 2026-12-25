import { Fragment, useState, type ReactNode } from "react";
import { Button } from "../../../components/ui/button";
import type { StaffApi, Staff } from "../../../services/staffApi";
import { control, formatInstant, panel, TaskStatus, useTask, type Patient } from "../shared";
import HistoryDetail, { type HistoryKind } from "./History";
import Trends from "./Trends";
import {
  column, show, StatusNote, statusColumn, timeColumn, type Column, type PatientReportData, type ReportSection, type Row,
} from "./types";

type Detail = { kind: HistoryKind; label: string };
type Definition = {
  key: string; title: string; note?: string; columns: Column[]; id?: string; details?: Detail[];
};

const measurement = (label: string, key: string): Column => ({
  label, render: (row) => show((row.measurements as Row | undefined)?.[key]),
});
const pressure = (label: string, when: "Before" | "After"): Column => ({
  label,
  render: (row) => {
    const m = (row.measurements ?? {}) as Row;
    return <>{show(m[`bp${when}Sys`])} / {show(m[`bp${when}Dia`])}</>;
  },
});

const treatmentColumns: Column[] = [
  timeColumn("Started", "startedAt"), timeColumn("Ended", "endedAt"), statusColumn("Status", "state"),
  { label: "Signed", render: (row) => (row.signedAt ? formatInstant(String(row.signedAt)) : "Not signed") },
];
const measurementColumns: Column[] = [
  timeColumn("Treatment", "startedAt"), measurement("Weight before (kg)", "weightBeforeKg"),
  measurement("Weight after (kg)", "weightAfterKg"), measurement("Target (kg)", "targetWeightKg"),
  pressure("BP before", "Before"), pressure("BP after", "After"),
  measurement("Medication noted on sheet", "medicationDuringDialysis"), measurement("Transfusion", "bloodTransfusion"),
  measurement("Amount", "bloodTransfusionAmount"), measurement("Unit type", "bloodTransfusionUnitType"),
];

const sections: Definition[] = [
  {
    key: "prescribedMedications", title: "Medication orders",
    note: "Orders record what was prescribed. They are not evidence that a medication was given.",
    columns: [column("Medication", "drugNameSnapshot"),
      { label: "Prescribed dose", render: (row) => <>{show(row.prescribedDose)} {row.doseUnit ? String(row.doseUnit) : ""}</> },
      column("Route", "administrationRoute"), column("Frequency", "frequency"), column("Date prescribed", "datePrescribed"),
      statusColumn("Course status", "courseStatus")],
  },
  {
    key: "investigations", title: "Laboratory investigations", id: "investigationId",
    details: [{ kind: "lab-results", label: "Results" }],
    columns: [column("Test", "testName"), column("Code", "testCode"), column("Specimen", "specimen"),
      timeColumn("Collected", "collectedAt"), column("Laboratory", "laboratoryName")],
  },
  {
    key: "serology", title: "Viral serology", id: "serologyId", details: [{ kind: "serology-results", label: "Results" }],
    columns: [column("Marker", "testMarker"), timeColumn("Collected", "collectedAt"), column("Laboratory", "laboratoryName")],
  },
  {
    key: "cultures", title: "Cultures", id: "cultureId", details: [{ kind: "culture-reports", label: "Report versions" }],
    columns: [column("Specimen", "specimen"), timeColumn("Collected", "collectedAt"), column("Laboratory", "laboratoryName"),
      { label: "Treatment link", render: (row) => (row.sessionId ? "Linked to a treatment" : "Not linked") }],
  },
  {
    key: "vascularAccess", title: "Vascular access history",
    columns: [column("Type", "accessType"), column("Site", "site"), column("Side", "side"), column("Primary", "isPrimary"),
      column("Established", "establishedDate"), { label: "Ended", render: (row) => row.endedDate ? show(row.endedDate) : "Current (not ended)" }],
  },
  {
    key: "appointments", title: "Appointment history",
    columns: [column("Date", "appointmentDate"), column("Period", "period"), statusColumn("Attendance", "status"),
      { label: "Room reference", render: (row) => show(typeof row.roomId === "string" ? row.roomId.slice(0, 8) : null) }],
  },
];

const notImplemented = [
  ["medicationAdministrations", "Medication administration records"],
  ["transfusionRecords", "Transfusion records"],
  ["dialysisAdequacy", "Dialysis adequacy"],
];

const missing: ReportSection = { status: "UNAVAILABLE", records: null, nextOffset: null };
const complicationDetails: Detail[] = [
  { kind: "complications", label: "Complications" }, { kind: "interventions", label: "Interventions" },
];

/** A table whose rows can each load their own history. Printed documents carry no history controls. */
function Records({ title, columns, rows, idKey, details, api, patientId }: {
  title: string; columns: Column[]; rows: Row[]; idKey?: string; details?: Detail[]; api: StaffApi | null; patientId: string;
}) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-left text-sm">
        <caption className="sr-only">{title}</caption>
        <thead>
          <tr className="border-b">{columns.map(({ label }) => <th key={label} scope="col" className="h-10 sm:h-12 px-2 sm:px-4 text-left align-middle font-medium text-muted-foreground text-xs sm:text-sm">{label}</th>)}</tr>
        </thead>
        <tbody>
          {rows.map((row, index) => {
            const id = idKey ? String(row[idKey] ?? "") : "";
            return <Fragment key={id || index}>
              <tr className="border-b transition-colors hover:bg-muted/50">
                {columns.map(({ label, render }) => <td key={label} className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{render(row)}</td>)}
              </tr>
              {api && details && id && <tr className="no-print">
                <td colSpan={columns.length} className="p-2 sm:p-4 align-middle text-xs sm:text-sm">
                  <div className="flex flex-wrap items-start gap-3">
                    {details.map(({ kind, label }) => <HistoryDetail key={kind} api={api} patientId={patientId}
                      kind={kind} parent={id} label={label} />)}
                  </div>
                </td>
              </tr>}
            </Fragment>;
          })}
        </tbody>
      </table>
    </div>
  );
}

function SectionBlock({ title, note, section, offset, children }: {
  title: string; note?: string; section: ReportSection; offset: number;
  children: (rows: Row[]) => ReactNode; key?: string;
}) {
  return (
    <section className={`${panel} grid gap-3`} aria-label={title}>
      <h2 className="text-2xl font-semibold leading-none tracking-tight">{title}</h2>
      {note && <p className="text-sm text-muted-foreground">{note}</p>}
      <StatusNote status={section.status} />
      {section.status === "AVAILABLE" && <>
        {section.records?.length
          ? children(section.records)
          : <p className="text-sm">{offset || section.nextOffset !== null ? "No records on this page." : "No records."}</p>}
        {section.nextOffset !== null && <p className="text-sm font-medium">More records exist on the next page.</p>}
      </>}
    </section>
  );
}

/** `api` is null in the prepared print document, which therefore shows only what the print request returned. */
function ReportDocument({ report, patient, api }: { report: PatientReportData; patient: Patient; api: StaffApi | null }) {
  const section = (key: string) => report.sections[key] ?? missing;
  const treatments = section("treatments");
  const shared = { offset: report.offset };
  return (
    <article className="report-document grid gap-4">
      <div className={`${panel} grid gap-1`}>
        <h1 className="text-xl font-semibold">DialyCore patient report</h1>
        <p className="font-semibold">{patient.firstName} {patient.lastName}</p>
        <p className="text-sm">Hospital number {patient.hospitalPatientNumber} &middot; Born {patient.dateOfBirth}</p>
        <p className="text-sm text-muted-foreground">
          Generated {formatInstant(report.generatedAt)} &middot; report reference {report.reportId.slice(0, 8)} &middot;{" "}
          page {Math.floor(report.offset / report.limit) + 1}, up to {report.limit} records per section
        </p>
        {!api && <p className="text-sm">
          Result versions, susceptibility, complications and interventions are not part of this printed report.
          Review them on screen.
        </p>}
      </div>

      <SectionBlock {...shared} title="Dialysis treatment history" section={treatments}
        note="Started treatments only. Unstarted drafts are excluded.">
        {(rows) => <Records title="Dialysis treatment history" columns={treatmentColumns} rows={rows} idKey="sessionId"
          details={complicationDetails} api={api} patientId={report.patientId} />}
      </SectionBlock>
      <SectionBlock {...shared} title="Weights, blood pressure and treatment notes" section={treatments}>
        {(rows) => <>
          <Trends treatments={rows} fixed={!api} />
          <Records title="Treatment measurements" columns={measurementColumns} rows={rows} api={api} patientId={report.patientId} />
        </>}
      </SectionBlock>
      {sections.map(({ key, title, note, columns, id, details }) =>
        <SectionBlock key={key} {...shared} title={title} note={note} section={section(key)}>
          {(rows) => <Records title={title} columns={columns} rows={rows} idKey={id} details={details}
            api={api} patientId={report.patientId} />}
        </SectionBlock>)}
      <section className={`${panel} grid gap-2`} aria-label="Not implemented">
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Not provided by this report</h2>
        <ul className="list-inside list-disc text-sm">
          {notImplemented.map(([key, title]) => <li key={key}>
            {title}: {section(key).status === "NOT_IMPLEMENTED" ? "not implemented" : "unavailable"}
          </li>)}
          <li>Dialysis prescription versions: not included (see the Prescriptions workspace)</li>
        </ul>
      </section>
    </article>
  );
}

export default function PatientReport({ api, staff, patient, onPrepared }: {
  api: StaffApi; staff: Staff; patient: Patient; onPrepared: (prepared: boolean) => void; key?: string;
}) {
  const [report, setReport] = useState<PatientReportData | null>(null);
  const [prepared, setPrepared] = useState(false);
  const [limit, setLimit] = useState(25);
  const task = useTask();
  const canExport = staff.permissions.includes("reporting.export");

  function load(offset: number, print: boolean, size = limit) {
    void task.run(async () => {
      // Never leave an earlier report on screen as if it answered this request.
      setReport(null);
      setPrepared(false);
      onPrepared(false);
      const query = `limit=${size}&offset=${offset}`;
      setReport(await api.request<PatientReportData>(
        `/reports/patients/${patient.patientId}${print ? "/print" : ""}?${query}`, print ? "POST" : "GET"));
      setPrepared(print);
      onPrepared(print);
    });
  }

  const more = !!report && Object.values(report.sections).some(({ nextOffset }) => nextOffset !== null);

  return <>
    <div className={`${panel} no-print flex flex-wrap items-center gap-3`}>
      {!prepared && <>
        <Button disabled={task.busy} onClick={() => load(0, false)}>{report ? "Reload report" : "Show report"}</Button>
        <label className="flex items-center gap-2 text-sm font-medium">Records per section
          <select className={`${control} w-24`} value={limit} disabled={task.busy} onChange={(event) => {
            const size = Number(event.target.value);
            setLimit(size);
            if (report) load(0, false, size);
          }}>
            {[10, 25, 50, 100].map((size) => <option key={size} value={size}>{size}</option>)}
          </select>
        </label>
        {report && report.offset > 0 && <Button variant="outline" disabled={task.busy}
          onClick={() => load(Math.max(0, report.offset - report.limit), false)}>Previous page</Button>}
        {report && more && <Button variant="outline" disabled={task.busy}
          onClick={() => load(report.offset + report.limit, false)}>Next page</Button>}
        {report && canExport && <Button variant="outline" disabled={task.busy}
          onClick={() => load(report.offset, true)}>Prepare print</Button>}
        {!canExport && <span className="text-sm text-muted-foreground">Printing requires the reporting export permission.</span>}
      </>}
      {prepared && report && <>
        <Button onClick={() => window.print()}>Print / Save as PDF</Button>
        <Button variant="outline" onClick={() => load(report.offset, false)}>Back to report</Button>
        <span className="text-sm">Print request recorded. Choose "Save as PDF" in the print dialog to keep a file.</span>
      </>}
    </div>
    <TaskStatus task={task} />
    {report && <ReportDocument report={report} patient={patient} api={prepared ? null : api} />}
  </>;
}
