import type { ReactNode } from "react";

/** Response shapes of the Reporting Service. Owner fields that were null or absent stay that way. */
export type SectionStatus = "AVAILABLE" | "FORBIDDEN" | "UNAVAILABLE" | "NOT_IMPLEMENTED";
export type Row = Record<string, unknown>;
export type ReportSection = { status: SectionStatus; records: Row[] | null; nextOffset: number | null };
export type PatientReportData = {
  reportId: string; patientId: string; generatedAt: string; limit: number; offset: number;
  sections: Record<string, ReportSection>;
};
export type History = { reportId: string; patientId: string; generatedAt: string; section: ReportSection };

export type Metric = { count: number | null; denominator: number | null; definition: string };
export type MetricSource = {
  status: SectionStatus; zone: string | null; metrics: Record<string, Metric> | null;
};
export type MonthlyReportData = {
  reportId: string; month: string; startInclusive: string; endExclusive: string; generatedAt: string;
  appointments: MetricSource; treatments: MetricSource; unavailableMetrics: Record<string, Metric>;
};

/** A missing value is named as missing. It is never shown as zero, "No" or blank. */
export function show(value: unknown): ReactNode {
  if (value === null || value === undefined || value === "") {
    return <span className="italic text-muted-foreground">Not recorded</span>;
  }
  if (value === true) return "Yes";
  if (value === false) return "No";
  return String(value);
}

/** For status fields only: IN_PROGRESS reads "In progress". Other stored text is never rewritten. */
export function status(value: unknown): ReactNode {
  if (typeof value !== "string" || !value) return show(null);
  return value.charAt(0) + value.slice(1).toLowerCase().replace(/_/g, " ");
}

export function instant(value: unknown): ReactNode {
  return typeof value === "string" && value ? new Date(value).toLocaleString() : show(null);
}

const unavailableText: Record<Exclude<SectionStatus, "AVAILABLE">, string> = {
  FORBIDDEN: "Forbidden: your permissions do not include these records. This does not mean there are none.",
  UNAVAILABLE: "Unavailable: the owning service could not supply these records. This does not mean there are none.",
  NOT_IMPLEMENTED: "Not implemented: DialyCore does not record or calculate this.",
};

export function StatusNote({ status }: { status: SectionStatus }) {
  if (status === "AVAILABLE") return null;
  return <p role="status" className="rounded-md border-2 border-dashed border-amber-700 p-3 text-sm text-amber-800">
    {unavailableText[status] ?? "Unavailable."}
  </p>;
}

export type Column = { label: string; render: (row: Row) => ReactNode };
export const column = (label: string, key: string): Column => ({ label, render: (row) => show(row[key]) });
export const statusColumn = (label: string, key: string): Column => ({ label, render: (row) => status(row[key]) });
export const timeColumn = (label: string, key: string): Column => ({ label, render: (row) => instant(row[key]) });

export function Table({ caption, columns, rows }: { caption: string; columns: Column[]; rows: Row[] }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-left text-sm">
        <caption className="sr-only">{caption}</caption>
        <thead>
          <tr className="border-b">{columns.map(({ label }) => <th key={label} scope="col" className="h-10 sm:h-12 px-2 sm:px-4 text-left align-middle font-medium text-muted-foreground text-xs sm:text-sm">{label}</th>)}</tr>
        </thead>
        <tbody>
          {rows.map((row, index) => <tr key={index} className="border-b transition-colors hover:bg-muted/50">
            {columns.map(({ label, render }) => <td key={label} className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{render(row)}</td>)}
          </tr>)}
        </tbody>
      </table>
    </div>
  );
}
