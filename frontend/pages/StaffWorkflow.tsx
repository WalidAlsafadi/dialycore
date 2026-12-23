import { lazy, Suspense, useEffect, useState, type ComponentType } from "react";
import { CalendarDays, ClipboardList, FileHeart, FileBarChart, FlaskConical, History, LogOut, Pill, ShieldCheck, Users, type LucideIcon } from "lucide-react";
import { BrandLogo } from "../components/auth/BrandPanel";
import { Button } from "../components/ui/button";
import { StaffApi, type Staff } from "../services/staffApi";
import AccountSection from "./staff/AccountSection";
import AdministrationSection from "./staff/AdministrationSection";
import AuditSection from "./staff/AuditSection";
import ClinicalSection from "./staff/clinical/ClinicalSection";
import LaboratorySection from "./staff/LaboratorySection";
import MedicationsSection from "./staff/MedicationsSection";
import PatientsSection from "./staff/PatientsSection";
import PrescriptionsSection from "./staff/PrescriptionsSection";
import SchedulingSection from "./staff/SchedulingSection";
import { Field, panel, TaskStatus, useTask, value, type Patient, type StaffSectionProps } from "./staff/shared";
import "./Login.css";

// Loaded on first use: the charts are a large part of the bundle.
const ReportingSection = lazy(() => import("./staff/reporting/ReportingSection"));

type Section = {
  id: string;
  label: string;
  icon: LucideIcon;
  /** Any one of these permissions shows the section. Services still authorize every request. */
  permissions: string[];
  component: ComponentType<StaffSectionProps>;
};

const sections: Section[] = [
  { id: "patients", label: "Patients", icon: Users, permissions: ["patient.read", "patient.create"], component: PatientsSection },
  { id: "clinical", label: "Clinical record", icon: FileHeart,
    permissions: ["patient.lifecycle.read", "patient.clinical.read", "treatment.access.read"], component: ClinicalSection },
  { id: "prescriptions", label: "Prescriptions", icon: ClipboardList, permissions: ["orders.read"], component: PrescriptionsSection },
  { id: "medications", label: "Medications", icon: Pill,
    permissions: ["orders.read", "orders.catalog.submit", "orders.catalog.approve"], component: MedicationsSection },
  { id: "scheduling", label: "Scheduling", icon: CalendarDays, permissions: ["scheduling.read"], component: SchedulingSection },
  { id: "laboratory", label: "Laboratory", icon: FlaskConical,
    permissions: ["laboratory.read", "laboratory.serology.read", "laboratory.culture.read"], component: LaboratorySection },
  { id: "reporting", label: "Reporting", icon: FileBarChart,
    permissions: ["reporting.patient.read", "reporting.unit.read"], component: ReportingSection },
  { id: "audit", label: "Audit", icon: History, permissions: ["audit.read"], component: AuditSection },
  { id: "staff", label: "Staff", icon: ShieldCheck, permissions: ["identity.staff.manage"], component: AdministrationSection },
];

const currentHash = () => window.location.hash.replace(/^#\/?/, "");

export default function StaffWorkflow() {
  const [api] = useState(() => new StaffApi());
  const [staff, setStaff] = useState<Staff | null>(null);
  const [patient, setPatient] = useState<Patient | null>(null);
  const [route, setRoute] = useState(currentHash);
  const [notice, setNotice] = useState("");
  const task = useTask();

  function signedOut(message: string) {
    setStaff(null);
    setPatient(null);
    setNotice(message);
    // The chart library keeps the last label it measured, a patient value, in a hidden element.
    document.getElementById("recharts_measurement_span")?.remove();
  }

  api.onSessionExpired = () => signedOut("Your session ended. Sign in again to continue.");
  api.onSignedOut = () => signedOut("");

  useEffect(() => {
    const follow = () => setRoute(currentHash());
    window.addEventListener("hashchange", follow);
    return () => window.removeEventListener("hashchange", follow);
  }, []);

  if (!staff) return (
    <main className="mx-auto grid min-h-screen max-w-md content-center gap-4 p-5">
      <BrandLogo />
      <form className={`${panel} grid gap-4`} onSubmit={(event) => task.submit(event, async (data) => {
        setNotice("");
        setStaff(await api.login(value(data, "username"), String(data.get("password") ?? "")));
      })}>
        <h1 className="text-xl font-semibold">Staff sign-in</h1>
        {notice && <p role="status" className="text-sm">{notice}</p>}
        <Field label="Username" name="username" autoComplete="username" required />
        <Field label="Password" name="password" type="password" autoComplete="current-password" required />
        <TaskStatus task={task} />
        <Button disabled={task.busy}>Sign in</Button>
      </form>
    </main>
  );

  const available = sections.filter(({ permissions }) => permissions.some((code) => staff.permissions.includes(code)));
  // Every signed-in account can manage its own sessions, so this is outside the permission-filtered list.
  const onAccount = route === "account";
  const active = onAccount ? undefined : available.find(({ id }) => id === route) ?? available[0];

  return (
    <div className="flex min-h-screen w-full flex-col">
      <header className="sticky top-0 z-10 border-b bg-background shadow-sm">
        <div className="flex h-16 items-center justify-between gap-3 px-4 sm:h-20 sm:px-6">
          <BrandLogo compact />
          <div className="flex items-center gap-3">
            <a href="#/account" aria-current={onAccount ? "page" : undefined} title="Account security"
              className="text-right text-sm underline underline-offset-4">{staff.displayName}</a>
            <Button variant="outline" size="sm" disabled={task.busy} onClick={() => void task.run(async () => {
              try {
                await api.logout();
                signedOut("");
              } catch {
                signedOut("Signed out in this browser. The server did not confirm that the session was revoked.");
              }
            })}><LogOut className="mr-2 h-4 w-4" aria-hidden="true" />Sign out</Button>
          </div>
        </div>
        <nav aria-label="Clinical workspaces" className="flex gap-1 overflow-x-auto px-2 sm:px-6">
          {available.map(({ id, label, icon: Icon }) => (
            <a key={id} href={`#/${id}`} aria-current={active?.id === id ? "page" : undefined}
              className={`flex shrink-0 items-center gap-2 border-b-2 px-4 py-2 text-sm font-medium ${active?.id === id
                ? "border-primary text-primary"
                : "border-transparent text-muted-foreground hover:text-foreground"}`}>
              <Icon className="h-5 w-5" aria-hidden="true" />{label}
            </a>
          ))}
        </nav>
      </header>
      <main className="mx-auto grid w-full max-w-6xl content-start gap-4 p-5">
        <TaskStatus task={task} />
        <Suspense fallback={<p role="status">Loading&hellip;</p>}>
          {onAccount ? <AccountSection api={api} staff={staff} patient={patient} onPatient={setPatient} />
            : active
            ? <active.component key={active.id} api={api} staff={staff} patient={patient} onPatient={setPatient} />
            : <p>Your staff role has no workspace in this application.</p>}
        </Suspense>
      </main>
    </div>
  );
}
