import { lazy, Suspense, useEffect, useState, type ComponentType } from "react";
import { Activity, CalendarDays, ClipboardList, FileHeart, FlaskConical, History, LayoutDashboard, Pill, ShieldCheck, Users, type LucideIcon } from "lucide-react";
import { AppHeader } from "../components/layout/AppHeader";
import { StaffApi, type Staff } from "../services/staffApi";
import AccountSection from "./staff/AccountSection";
import AdministrationSection from "./staff/AdministrationSection";
import AuditSection from "./staff/AuditSection";
import ClinicalSection from "./staff/clinical/ClinicalSection";
import Dashboard from "./staff/Dashboard";
import LaboratorySection from "./staff/LaboratorySection";
import MedicationsSection from "./staff/MedicationsSection";
import PatientsSection from "./staff/PatientsSection";
import PrescriptionsSection from "./staff/PrescriptionsSection";
import SchedulingSection from "./staff/SchedulingSection";
import { NameDirectory, panel, TaskStatus, useTask, type Patient, type StaffSectionProps } from "./staff/shared";
import PasswordForm from "./staff/PasswordForm";
import { Button } from "../components/ui/button";
import StaffLogin from "./staff/StaffLogin";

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
  { id: "dashboard", label: "Dashboard", icon: LayoutDashboard,
    permissions: ["patient.read", "reporting.unit.read"], component: Dashboard },
  { id: "patients", label: "Patients", icon: Users, permissions: ["patient.read", "patient.create"], component: PatientsSection },
  { id: "scheduling", label: "Schedule", icon: CalendarDays, permissions: ["scheduling.read"], component: SchedulingSection },
  { id: "reporting", label: "Unit Stats", icon: Activity,
    permissions: ["reporting.patient.read", "reporting.unit.read"], component: ReportingSection },
  { id: "prescriptions", label: "Prescriptions", icon: ClipboardList, permissions: ["orders.read"], component: PrescriptionsSection },
  { id: "medications", label: "Medications", icon: Pill,
    permissions: ["orders.read", "orders.catalog.submit", "orders.catalog.approve"], component: MedicationsSection },
  { id: "laboratory", label: "Laboratory", icon: FlaskConical,
    permissions: ["laboratory.read", "laboratory.serology.read", "laboratory.culture.read"], component: LaboratorySection },
  { id: "clinical", label: "Clinical", icon: FileHeart,
    permissions: ["patient.lifecycle.read", "patient.clinical.read", "treatment.access.read"], component: ClinicalSection },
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
  api.onStaffChanged = setStaff;

  useEffect(() => {
    const follow = () => setRoute(currentHash());
    window.addEventListener("hashchange", follow);
    return () => window.removeEventListener("hashchange", follow);
  }, []);

  if (!staff) return <StaffLogin notice={notice} onSubmit={async (username, password) => {
    setNotice("");
    setStaff(await api.login(username, password));
  }} />;

  if (staff.passwordChangeRequired) return (
    <main className="min-h-screen bg-background p-4 sm:p-8">
      <section className={`${panel} mx-auto grid max-w-lg gap-4`} aria-labelledby="new-password">
        <div>
          <h1 id="new-password" className="text-2xl font-bold tracking-tight">Choose your password</h1>
          <p className="text-sm text-muted-foreground">
            Your administrator gave you a temporary password. Replace it to start working.
          </p>
        </div>
        <PasswordForm api={api} onChanged={setStaff} />
        <Button variant="outline" className="justify-self-start"
          onClick={() => void task.run(async () => { await api.logout(); signedOut(""); })}>Sign out</Button>
      </section>
    </main>
  );

  const available = sections.filter(({ permissions }) => permissions.some((code) => staff.permissions.includes(code)));
  // Every signed-in account can manage its own sessions, so this is outside the permission-filtered list.
  const onAccount = route === "account";
  const active = onAccount ? undefined : available.find(({ id }) => id === route) ?? available[0];

  return (
    <NameDirectory.Provider value={api}>
    <div className="flex min-h-screen w-full flex-col">
      <AppHeader items={available} activeId={onAccount ? "account" : active?.id ?? ""} name={staff.displayName}
        role={staff.roles.join(", ").toLowerCase().replace(/_/g, " ")} busy={task.busy}
        // Choosing Patients returns to the list, as in the original application.
        onSelect={(id) => { if (id === "patients") setPatient(null); }}
        onLogout={() => void task.run(async () => {
          try {
            await api.logout();
            signedOut("");
          } catch {
            signedOut("Signed out in this browser. The server did not confirm that the session was revoked.");
          }
        })} />
      <main className="flex-1 bg-background p-4 sm:p-6 md:p-8">
        <div className="mx-auto grid w-full max-w-7xl grid-cols-[minmax(0,1fr)] content-start gap-4">
          <TaskStatus task={task} />
          <Suspense fallback={<p role="status">Loading&hellip;</p>}>
            {onAccount ? <AccountSection api={api} staff={staff} patient={patient} onPatient={setPatient} />
              : active
              ? <active.component key={active.id} api={api} staff={staff} patient={patient} onPatient={setPatient} />
              : <p>Your staff role has no workspace in this application.</p>}
          </Suspense>
        </div>
      </main>
    </div>
    </NameDirectory.Provider>
  );
}
