import { CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import type { Row } from "./types";

type Series = { key: string; label: string; color: string; dash?: string };

const weights: Series[] = [
  { key: "weightBeforeKg", label: "Before", color: "#1a2151" },
  { key: "weightAfterKg", label: "After", color: "#0f766e", dash: "6 3" },
  { key: "targetWeightKg", label: "Target", color: "#b45309", dash: "2 3" },
];
const pressures: Series[] = [
  { key: "bpBeforeSys", label: "Systolic before", color: "#1a2151" },
  { key: "bpBeforeDia", label: "Diastolic before", color: "#4f63d7" },
  { key: "bpAfterSys", label: "Systolic after", color: "#0f766e", dash: "6 3" },
  { key: "bpAfterDia", label: "Diastolic after", color: "#b45309", dash: "6 3" },
];

function Chart({ title, unit, series, rows, fixed }: {
  title: string; unit: string; series: Series[]; rows: Row[]; fixed: boolean;
}) {
  const points = rows.map((row) => {
    const measurements = (row.measurements ?? {}) as Row;
    const started = typeof row.startedAt === "string" ? row.startedAt : "";
    // A missing measurement stays null so that the line has a gap instead of falling to zero.
    return Object.fromEntries([
      ["started", started], ["date", started ? new Date(started).toLocaleDateString() : "Undated"],
      ...series.map(({ key }) => [key, typeof measurements[key] === "number" ? measurements[key] : null]),
    ]);
  }).sort((a, b) => String(a.started).localeCompare(String(b.started)));
  const recorded = points.some((point) => series.some(({ key }) => point[key] !== null));

  const chart = (
    <LineChart data={points} margin={{ top: 8, right: 16, bottom: 0, left: 0 }} {...(fixed ? { width: 640, height: 230 } : {})}>
      <CartesianGrid strokeDasharray="3 3" />
      <XAxis dataKey="date" fontSize={11} />
      <YAxis unit={unit} domain={["auto", "auto"]} width={72} fontSize={11} />
      <Tooltip />
      <Legend />
      {series.map(({ key, label, color, dash }) => <Line key={key} dataKey={key} name={label} stroke={color}
        strokeDasharray={dash} connectNulls={false} isAnimationActive={false} />)}
    </LineChart>
  );

  return (
    <figure className="report-figure">
      <figcaption className="mb-1 text-sm font-semibold">{title}</figcaption>
      {!recorded && <p className="text-sm italic text-muted-foreground">No measurements recorded on these treatments.</p>}
      {recorded && (fixed
        ? <div className="overflow-x-auto">{chart}</div>
        : <div className="h-60 w-full"><ResponsiveContainer>{chart}</ResponsiveContainer></div>)}
    </figure>
  );
}

/** Stored measurements of the treatments on the current page, oldest first. */
export default function Trends({ treatments, fixed }: { treatments: Row[]; fixed: boolean }) {
  return (
    <div className={fixed ? "grid gap-4" : "grid gap-4 lg:grid-cols-2"}>
      <Chart title="Weight (kg)" unit=" kg" series={weights} rows={treatments} fixed={fixed} />
      <Chart title="Blood pressure (mmHg)" unit="" series={pressures} rows={treatments} fixed={fixed} />
    </div>
  );
}
