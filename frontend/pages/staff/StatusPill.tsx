import { statusLabels, type PatientStatus } from "./clinical/Lifecycle";

const styles: Record<PatientStatus, string> = {
  ACTIVE: "bg-green-100 text-green-800",
  TEMPORARILY_INACTIVE: "bg-yellow-100 text-yellow-800",
  TRANSFERRED: "bg-amber-100 text-amber-800",
  DIALYSIS_DISCONTINUED: "bg-slate-200 text-slate-800",
  DECEASED: "bg-gray-100 text-gray-600",
};

export function StatusPill({ status }: { status?: PatientStatus | null }) {
  if (!status) return <span className="text-muted-foreground">-</span>;
  return <span className={`inline-flex items-center whitespace-nowrap rounded-full px-2 py-0.5 text-xs font-semibold ${styles[status]}`}>
    {statusLabels[status] ?? status}
  </span>;
}
