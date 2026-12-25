import { useEffect, useState } from "react";
import { Activity, AlertTriangle, ArrowRight, CalendarDays, Users, type LucideIcon } from "lucide-react";
import { Bar, BarChart, CartesianGrid, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { Badge } from "../../components/ui/badge";
import { Button } from "../../components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "../../components/ui/card";
import { Spinner } from "../../components/ui/spinner";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/table";
import type { StaffApiError } from "../../services/staffApi";
import type { MonthlyReportData, MetricSource } from "./reporting/types";
import type { Patient, StaffSectionProps } from "./shared";

const PAGE = 100;
const MAX_PAGES = 20;

/** Counts the registry by paging it: the Patient service has no count endpoint. */
async function countPatients(api: StaffSectionProps["api"]) {
  let first: Patient[] = [];
  for (let page = 0; page < MAX_PAGES; page++) {
    const found = await api.request<Patient[]>(`/patients?limit=${PAGE}&offset=${page * PAGE}`);
    if (page === 0) first = found;
    if (found.length < PAGE) return { total: String(page * PAGE + found.length), first };
  }
  return { total: `${MAX_PAGES * PAGE}+`, first };
}

/** null when the service did not supply the figure. It is never shown as zero. */
const count = (source: MetricSource | undefined, key: string) =>
  source?.status === "AVAILABLE" ? source.metrics?.[key]?.count ?? null : null;

function Kpi({ title, figure, loading, note, icon: Icon, border, tint, chip, ink }: {
  title: string; figure: string | number | null; loading: boolean; note: string; icon: LucideIcon;
  border: string; tint: string; chip: string; ink: string;
}) {
  return (
    <Card className={`border-l-4 ${border} bg-gradient-to-br from-card ${tint}`}>
      <CardHeader className="flex flex-row items-start justify-between space-y-0 pb-3">
        <CardTitle className="text-sm font-semibold text-muted-foreground uppercase tracking-wide">{title}</CardTitle>
        <div className={`rounded-lg p-3 ${chip}`}><Icon className={`h-6 w-6 ${ink}`} aria-hidden="true" /></div>
      </CardHeader>
      <CardContent>
        <div className={figure === null ? "text-lg font-semibold text-muted-foreground" : "text-3xl font-bold text-foreground"}>
          {figure ?? (loading ? <Spinner className="text-primary" /> : "Unavailable")}
        </div>
        <p className="text-sm text-muted-foreground mt-1">{note}</p>
      </CardContent>
    </Card>
  );
}

function Chart({ title, description, source, bars, colors, unavailable }: {
  title: string; description: string; source: MetricSource | undefined; bars: [key: string, name: string][];
  colors: string[]; unavailable: string;
}) {
  const data = bars.flatMap(([key, name]) => {
    const found = count(source, key);
    return found === null ? [] : [{ name, total: found }];
  });
  return (
    <>
      <CardHeader>
        <CardTitle className="text-lg sm:text-xl">{title}</CardTitle>
        <CardDescription className="text-xs sm:text-sm">{description}</CardDescription>
      </CardHeader>
      <CardContent className="pl-2">
        <div className="h-[240px] w-full">
          {data.length === bars.length ? (
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={data}>
                <CartesianGrid strokeDasharray="3 3" vertical={false} />
                <XAxis dataKey="name" stroke="#888888" fontSize={12} tickLine={false} axisLine={false} />
                <YAxis stroke="#888888" fontSize={12} tickLine={false} axisLine={false} allowDecimals={false} />
                <Tooltip cursor={{ fill: "#f3f4f6" }}
                  contentStyle={{ borderRadius: "8px", border: "none", boxShadow: "0 4px 6px -1px rgb(0 0 0 / 0.1)" }} />
                <Bar dataKey="total" name="Count" radius={[4, 4, 0, 0]} isAnimationActive={false}>
                  {data.map((entry, index) => <Cell key={entry.name} fill={colors[index % colors.length]} />)}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          ) : (
            <p className="flex h-full items-center justify-center px-6 text-center text-sm text-muted-foreground">
              {unavailable}
            </p>
          )}
        </div>
      </CardContent>
    </>
  );
}

const thisMonth = () => {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}`;
};

export default function Dashboard({ api, staff, onPatient }: StaffSectionProps) {
  const [registry, setRegistry] = useState<{ total: string; first: Patient[] } | null>(null);
  const [report, setReport] = useState<MonthlyReportData | null>(null);
  const [reportNote, setReportNote] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const canPatients = staff.permissions.includes("patient.read");
  const canReport = staff.permissions.includes("reporting.unit.read");

  useEffect(() => {
    let current = true;
    const patients = canPatients
      ? countPatients(api).then((found) => { if (current) setRegistry(found); },
        (problem: StaffApiError) => { if (current) setError(problem.message); })
      : Promise.resolve();
    const monthly = canReport
      ? api.request<MonthlyReportData>(`/reports/unit/monthly/${thisMonth()}`).then(
        (found) => { if (current) setReport(found); },
        (problem: StaffApiError) => { if (current) setReportNote(problem.message); })
      : Promise.resolve();
    void Promise.all([patients, monthly]).finally(() => { if (current) setLoading(false); });
    return () => { current = false; };
  }, []);

  const why = !canReport ? "Needs the unit reporting permission"
    : reportNote || (loading ? "Loading…" : "The monthly statistics could not be supplied");
  const note = (source: MetricSource | undefined, key: string, label: string) => {
    const found = count(source, key);
    return found === null ? why : `${label}: ${found}`;
  };

  return (
    <div className="space-y-8">
      <div>
        <h1 className="text-2xl sm:text-3xl md:text-4xl font-bold tracking-tight text-foreground mb-2">
          {staff.roles.includes("PHYSICIAN") ? `Good day, ${staff.displayName}`
            : staff.roles.includes("NURSE") ? `${staff.displayName} - Shift Overview` : "Unit Dashboard"}
        </h1>
        <div className="text-sm sm:text-base text-muted-foreground font-medium">
          {new Date().toLocaleDateString("en-US", { weekday: "long", year: "numeric", month: "long", day: "numeric" })}
        </div>
      </div>

      {error && <p role="alert" className="rounded-lg border border-destructive p-3 text-sm">{error}</p>}

      <div className="grid gap-4 grid-cols-1 sm:grid-cols-2 lg:grid-cols-4">
        <Kpi title="Registered Patients" figure={registry?.total ?? null} loading={canPatients && loading}
          note={canPatients ? "Total Registered" : "Needs the patient read permission"} icon={Users}
          border="border-l-primary" tint="to-primary/5" chip="bg-primary/10" ink="text-primary" />
        <Kpi title="Booked Appointments" figure={count(report?.appointments, "bookedAppointments")} loading={canReport && loading}
          note={note(report?.appointments, "attended", "Attended")} icon={CalendarDays}
          border="border-l-green-500" tint="to-green-50" chip="bg-green-100" ink="text-green-600" />
        <Kpi title="Treatments This Month" figure={count(report?.treatments, "started")} loading={canReport && loading}
          note={note(report?.treatments, "completed", "Completed")} icon={Activity}
          border="border-l-blue-500" tint="to-blue-50" chip="bg-blue-100" ink="text-blue-500" />
        <Kpi title="Complications This Month" figure={count(report?.treatments, "complicationEvents")} loading={canReport && loading}
          note={note(report?.treatments, "sessionsWithComplications", "Sessions affected")} icon={AlertTriangle}
          border="border-l-orange-500" tint="to-orange-50" chip="bg-orange-100" ink="text-orange-500" />
      </div>

      <div className="grid gap-4 grid-cols-1 md:grid-cols-2 lg:grid-cols-7">
        <Card className="col-span-1 md:col-span-2 lg:col-span-4">
          <Chart title="Appointments by Status" description="This month, by appointment date" source={report?.appointments}
            bars={[["scheduled", "Scheduled"], ["attended", "Attended"], ["missed", "Missed"], ["cancelled", "Cancelled"],
              ["rescheduled", "Rescheduled"]]} colors={["#38bdf8", "#0f766e", "#14b8a6", "#94a3b8", "#5eead4"]}
            unavailable={why} />
        </Card>
        <Card className="col-span-1 md:col-span-2 lg:col-span-3">
          <Chart title="Treatments by State" description="Treatments started this month" source={report?.treatments}
            bars={[["inProgress", "In progress"], ["completed", "Completed"], ["terminatedEarly", "Ended early"]]}
            colors={["#0f766e", "#14b8a6", "#94a3b8"]} unavailable={why} />
        </Card>
      </div>

      <Card>
        <CardHeader><CardTitle>Patient Files</CardTitle></CardHeader>
        <CardContent>
          {!canPatients ? <p className="text-sm text-muted-foreground">Your staff role has no patient access.</p>
            : !registry && loading ? (
              <div className="flex h-40 items-center justify-center" role="status">
                <Spinner size="lg" className="text-primary" /><span className="sr-only">Loading patients</span>
              </div>
            ) : (
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Patient</TableHead><TableHead>File No</TableHead><TableHead>Blood Group</TableHead>
                    <TableHead className="text-right">Action</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {!registry?.first.length
                    ? <TableRow><TableCell colSpan={4} className="text-center">No patients to show.</TableCell></TableRow>
                    : registry.first.slice(0, 5).map((entry) => (
                      <TableRow key={entry.patientId}>
                        <TableCell className="font-medium">{entry.firstName} {entry.lastName}</TableCell>
                        <TableCell>{entry.hospitalPatientNumber}</TableCell>
                        <TableCell>{entry.bloodGroup ? <Badge variant="secondary">{entry.bloodGroup}</Badge> : "-"}</TableCell>
                        <TableCell className="text-right">
                          <Button variant="ghost" size="sm" onClick={() => { onPatient(entry); window.location.hash = "/patients"; }}>
                            Open File <ArrowRight className="ml-2 h-4 w-4" aria-hidden="true" />
                          </Button>
                        </TableCell>
                      </TableRow>
                    ))}
                </TableBody>
              </Table>
            )}
        </CardContent>
      </Card>
    </div>
  );
}
