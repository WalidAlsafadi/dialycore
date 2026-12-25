import { useEffect, useState } from "react";
import { Bar, BarChart, CartesianGrid, LabelList, ResponsiveContainer, XAxis, YAxis } from "recharts";
import { Button } from "../../../components/ui/button";
import type { StaffApi, Staff } from "../../../services/staffApi";
import { Field, formatInstant, panel, TaskStatus, useTask, value } from "../shared";
import { show, StatusNote, Table, type Column, type Metric, type MetricSource, type MonthlyReportData } from "./types";

type Label = [key: string, title: string];

const appointmentLabels: Label[] = [
  ["bookedAppointments", "Booked appointments"], ["scheduled", "Scheduled (still open)"], ["attended", "Attended"],
  ["missed", "Missed"], ["cancelled", "Cancelled"], ["rescheduled", "Rescheduled"],
];
const treatmentLabels: Label[] = [
  ["started", "Started treatments"], ["inProgress", "In progress"], ["completed", "Completed"],
  ["terminatedEarly", "Early terminations"], ["unsignedFinished", "Unsigned finished sheets"],
  ["complicationEvents", "Recorded complication events"], ["sessionsWithComplications", "Sessions with complications"],
];
const unavailableLabels: Record<string, string> = {
  machineCapacityUtilization: "Machine capacity utilization", infections: "Infections",
};

const unavailable = <span className="font-medium text-amber-800">Unavailable</span>;
const metricColumns: Column[] = [
  { label: "Measure", render: (row) => show(row.title) },
  { label: "Count", render: (row) => (typeof row.count === "number" ? row.count : unavailable) },
  { label: "Denominator", render: (row) => (typeof row.denominator === "number" ? row.denominator : unavailable) },
  { label: "Definition", render: (row) => show(row.definition) },
];

const row = (title: string, metric: Metric | undefined) =>
  ({ title, count: metric?.count, denominator: metric?.denominator, definition: metric?.definition });

/** Counts only: each bar is a stored count, and only counts of the same kind share a chart. */
function Counts({ title, data, fixed }: { title: string; data: { name: string; count: number }[]; fixed: boolean }) {
  const chart = (
    <BarChart data={data} margin={{ top: 20, right: 8, bottom: 0, left: 0 }} {...(fixed ? { width: 640, height: 200 } : {})}>
      <CartesianGrid strokeDasharray="3 3" vertical={false} />
      <XAxis dataKey="name" fontSize={11} interval={0} />
      <YAxis allowDecimals={false} width={40} fontSize={11} />
      <Bar dataKey="count" fill="#4f63d7" isAnimationActive={false}>
        <LabelList dataKey="count" position="top" fontSize={11} />
      </Bar>
    </BarChart>
  );
  return (
    <figure className="report-figure">
      <figcaption className="mb-1 text-sm font-semibold">{title}</figcaption>
      {fixed ? <div className="overflow-x-auto">{chart}</div> : <div className="h-52 w-full"><ResponsiveContainer>{chart}</ResponsiveContainer></div>}
    </figure>
  );
}

function SourceBlock({ title, note, source, labels, chartTitle, charted, fixed }: {
  title: string; note: string; source: MetricSource; labels: Label[]; chartTitle: string; charted: Label[]; fixed: boolean;
}) {
  const metrics = source.status === "AVAILABLE" ? source.metrics : null;
  const bars = charted.flatMap(([key, name]) => {
    const count = metrics?.[key]?.count;
    return typeof count === "number" ? [{ name, count }] : [];
  });
  return (
    <section className={`${panel} grid gap-3`} aria-label={title}>
      <h2 className="text-2xl font-semibold leading-none tracking-tight">{title}</h2>
      <p className="text-sm text-muted-foreground">
        Source status: {source.status}{source.zone ? ` · time zone ${source.zone}` : ""}. {note}
      </p>
      <StatusNote status={source.status} />
      {metrics && <>
        {bars.length === charted.length && <Counts title={chartTitle} data={bars} fixed={fixed} />}
        <Table caption={title} columns={metricColumns} rows={labels.map(([key, name]) => row(name, metrics[key]))} />
      </>}
    </section>
  );
}

function ReportDocument({ report, printing }: { report: MonthlyReportData; printing: boolean }) {
  return (
    <article className="report-document grid gap-4">
      <div className={`${panel} grid gap-1`}>
        <h1 className="text-xl font-semibold">DialyCore monthly unit statistics</h1>
        <p className="font-semibold">Reporting period {report.month}</p>
        <p className="text-sm">From {report.startInclusive} up to, but not including, {report.endExclusive}</p>
        <p className="text-sm text-muted-foreground">
          Generated {formatInstant(report.generatedAt)} &middot; report reference {report.reportId.slice(0, 8)}
        </p>
      </div>
      <SourceBlock title="Appointments" note="Counted by appointment date." source={report.appointments} fixed={printing}
        labels={appointmentLabels} chartTitle="Appointments by status"
        charted={[["scheduled", "Scheduled"], ["attended", "Attended"], ["missed", "Missed"], ["cancelled", "Cancelled"],
          ["rescheduled", "Rescheduled"]]} />
      <SourceBlock title="Treatments" note="Counted by treatment start." source={report.treatments} fixed={printing}
        labels={treatmentLabels} chartTitle="Started treatments by current state"
        charted={[["inProgress", "In progress"], ["completed", "Completed"], ["terminatedEarly", "Early termination"]]} />
      <section className={`${panel} grid gap-3`} aria-label="Unavailable measures">
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Unavailable measures</h2>
        <Table caption="Unavailable measures" columns={metricColumns}
          rows={Object.entries(report.unavailableMetrics).map(([key, metric]) => row(unavailableLabels[key] ?? key, metric))} />
      </section>
    </article>
  );
}

function currentMonth() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}`;
}

export default function MonthlyReport({ api, staff, onPrepared }: {
  api: StaffApi; staff: Staff; onPrepared: (prepared: boolean) => void;
}) {
  const [report, setReport] = useState<MonthlyReportData | null>(null);
  const [prepared, setPrepared] = useState(false);
  const task = useTask();
  const canExport = staff.permissions.includes("reporting.export");

  async function load(month: string, print: boolean) {
    setReport(null);
    setPrepared(false);
    onPrepared(false);
    setReport(await api.request<MonthlyReportData>(
      `/reports/unit/monthly/${encodeURIComponent(month)}${print ? "/print" : ""}`, print ? "POST" : "GET"));
    setPrepared(print);
    onPrepared(print);
  }

  // Like the original statistics page, this one opens with figures: the current month.
  useEffect(() => { void task.run(() => load(currentMonth(), false)); }, []);

  return <>
    <div className={`${panel} no-print flex flex-wrap items-end gap-3`}>
      <form className="flex flex-wrap items-end gap-3"
        onSubmit={(event) => task.submit(event, (data) => load(value(data, "month"), false))}>
        <Field label="Month (YYYY-MM)" name="month" type="month" required pattern="[0-9]{4}-[0-9]{2}" defaultValue={currentMonth()} />
        <Button disabled={task.busy}>Show statistics</Button>
      </form>
      {report && canExport && !prepared && <Button variant="outline" disabled={task.busy}
        onClick={() => void task.run(() => load(report.month, true))}>Prepare print</Button>}
      {report && prepared && <>
        <Button onClick={() => window.print()}>Print / Save as PDF</Button>
        <span className="text-sm">Print request recorded for {report.month}.</span>
      </>}
      {!canExport && <span className="text-sm text-muted-foreground">Printing requires the reporting export permission.</span>}
    </div>
    <TaskStatus task={task} />
    {report && <ReportDocument report={report} printing={prepared} />}
  </>;
}
