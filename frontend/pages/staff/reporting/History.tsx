import { useState, type ReactNode } from "react";
import { Button } from "../../../components/ui/button";
import type { StaffApi } from "../../../services/staffApi";
import { ResultValue } from "../LaboratorySection";
import { TaskStatus, useTask } from "../shared";
import {
  column, show, StatusNote, statusColumn, Table, timeColumn, type Column, type History, type ReportSection, type Row,
} from "./types";

export type HistoryKind = "lab-results" | "serology-results" | "culture-reports" | "complications" | "interventions";

const pageSize = 25;
const result = (label: string, key: string): Column => ({
  label, render: (row) => (typeof row[key] === "string" && row[key] ? <ResultValue text={row[key] as string} /> : show(row[key])),
});

const columns: Record<HistoryKind, Column[]> = {
  "lab-results": [column("Version", "versionNumber"), column("Numeric result", "numericResult"),
    result("Qualitative result", "qualitativeResult"), column("Unit", "unit"), statusColumn("Result status", "resultStatus"),
    timeColumn("Reported", "reportedAt")],
  "serology-results": [column("Version", "versionNumber"), result("Result as reported", "result"),
    timeColumn("Reported", "reportedAt")],
  "culture-reports": [column("Version", "versionNumber"), statusColumn("Report status", "reportStatus"),
    result("Culture result", "cultureResult"), column("Organism", "organism"), timeColumn("Reported", "reportedAt")],
  complications: [timeColumn("Occurred", "occurredAt"), column("Type", "complicationType"), column("Severity", "severity"),
    column("Outcome", "outcome")],
  interventions: [timeColumn("Performed", "performedAt"), column("Type", "interventionType"),
    column("Description", "description"), column("Patient response", "patientResponse")],
};

/** Susceptibility belongs to one culture report version and is read for exactly that version. */
function Susceptibility({ api, path, version }: { api: StaffApi; path: string; version: string }) {
  const [section, setSection] = useState<ReportSection | null>(null);
  const task = useTask();
  if (!section) return <>
    <Button variant="outline" size="sm" disabled={task.busy} onClick={() => void task.run(async () => {
      setSection((await api.request<History>(`${path}?version=${version}`)).section);
    })}>Show susceptibility</Button>
    <TaskStatus task={task} />
  </>;
  const entries = (section.records?.[0]?.susceptibilities ?? []) as Row[];
  if (section.status !== "AVAILABLE") return <StatusNote status={section.status} />;
  if (!entries.length) return <p className="text-sm">No susceptibility entries for this version.</p>;
  return <ul className="text-sm">
    {entries.map((entry, index) => <li key={index}>
      {show(entry.antimicrobialName)}: <strong>{show(entry.interpretation)}</strong> &middot; MIC {show(entry.micValue)}
    </li>)}
  </ul>;
}

/** One owner record's history, requested only when asked for: each request is separately audited. */
export default function HistoryDetail({ api, patientId, kind, parent, label }: {
  api: StaffApi; patientId: string; kind: HistoryKind; parent: string; label: string; key?: string;
}) {
  const [page, setPage] = useState<{ section: ReportSection; offset: number } | null>(null);
  const task = useTask();
  const path = `/reports/patients/${patientId}/history/${kind}/${parent}`;

  function load(offset: number) {
    void task.run(async () => {
      setPage(null);
      const history = await api.request<History>(`${path}?limit=${pageSize}&offset=${offset}`);
      setPage({ section: history.section, offset });
    });
  }

  const rows = page?.section.records ?? [];
  const shown: Column[] = kind === "culture-reports"
    ? [...columns[kind], {
      label: "Susceptibility",
      render: (row): ReactNode => <Susceptibility key={String(row.versionId)} api={api} path={path} version={String(row.versionId)} />,
    }]
    : columns[kind];

  return (
    <div className="grid gap-2">
      <div className="flex flex-wrap gap-2">
        <Button variant="outline" size="sm" disabled={task.busy} onClick={() => load(0)}>{label}</Button>
        {page && <Button variant="ghost" size="sm" onClick={() => setPage(null)}>Hide</Button>}
      </div>
      <TaskStatus task={task} />
      {page && <StatusNote status={page.section.status} />}
      {page?.section.status === "AVAILABLE" && <>
        {rows.length
          ? <Table caption={label} columns={shown} rows={rows} />
          : <p className="text-sm">{page.offset ? "No further records." : "No records."}</p>}
        <div className="flex gap-2">
          {page.offset > 0 && <Button variant="outline" size="sm" disabled={task.busy}
            onClick={() => load(page.offset - pageSize)}>Previous records</Button>}
          {page.section.nextOffset !== null && <Button variant="outline" size="sm" disabled={task.busy}
            onClick={() => load(page.section.nextOffset as number)}>More records</Button>}
        </div>
      </>}
    </div>
  );
}
