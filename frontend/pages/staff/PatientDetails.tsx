import { lazy, Suspense, useEffect, useState, type ComponentType } from "react";
import { ArrowLeft } from "lucide-react";
import { Button } from "../../components/ui/button";
import { Badge } from "../../components/ui/badge";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "../../components/ui/tabs";
import ClinicalSection from "./clinical/ClinicalSection";
import { VascularAccess as VascularAccessRecord } from "./clinical/VascularAccess";
import PatientOverview from "./PatientOverview";
import { statusLabels, type PatientStatus } from "./clinical/Lifecycle";
import LaboratorySection from "./LaboratorySection";
import MedicationsSection from "./MedicationsSection";
import PrescriptionsSection from "./PrescriptionsSection";
import SchedulingSection from "./SchedulingSection";
import { age, LabView, PatientFile, type Patient, type StaffSectionProps } from "./shared";
import { SchedulePills } from "./SchedulePills";
import { TreatmentRecord } from "./TreatmentRecord";

const ReportingSection = lazy(() => import("./reporting/ReportingSection"));
const Investigations = (props: StaffSectionProps) =>
  <LabView.Provider value="investigations"><LaboratorySection {...props} /></LabView.Provider>;
const Cultures = (props: StaffSectionProps) =>
  <LabView.Provider value="cultures"><LaboratorySection {...props} /></LabView.Provider>;
const DialysisRecord = (props: StaffSectionProps) => <TreatmentRecord {...props} patient={props.patient!} />;
const genders: Record<string, string> = { FEMALE: "Female", MALE: "Male", OTHER: "Other", UNKNOWN: "Unknown" };

type FileTab = { id: string; label: string; permissions: string[]; component: ComponentType<StaffSectionProps> };

const VascularAccessTab = (props: StaffSectionProps) =>
  <VascularAccessRecord {...props} patient={props.patient!} status={undefined} />;

// An overview, the original file's five tabs, then the workflows added since.
const tabs: FileTab[] = [
  { id: "overview", label: "Overview", permissions: ["patient.read"], component: PatientOverview },
  { id: "orders", label: "Doctor's Order", permissions: ["orders.read"], component: PrescriptionsSection },
  { id: "record", label: "Dialysis Record", permissions: ["treatment.read", "treatment.write"],
    component: DialysisRecord },
  { id: "drugs", label: "Drugs", permissions: ["orders.read"], component: MedicationsSection },
  { id: "labs", label: "Lab Investigations",
    permissions: ["laboratory.read", "laboratory.serology.read"], component: Investigations },
  { id: "cultures", label: "Cultures", permissions: ["laboratory.culture.read"], component: Cultures },
  { id: "clinical", label: "Clinical Record",
    permissions: ["patient.lifecycle.read", "patient.clinical.read"], component: ClinicalSection },
  { id: "access", label: "Vascular Access", permissions: ["treatment.access.read"], component: VascularAccessTab },
  { id: "schedule", label: "Schedule", permissions: ["scheduling.read"], component: SchedulingSection },
  { id: "report", label: "Report", permissions: ["reporting.patient.read"], component: ReportingSection },
];

export function PatientDetails({ added, onBack, ...props }: StaffSectionProps & {
  patient: Patient; added: boolean; onBack: () => void;
}) {
  const { api, staff, patient } = props;
  const available = tabs.filter(({ permissions }) => permissions.some((code) => staff.permissions.includes(code)));
  const [active, setActive] = useState(available[0]?.id ?? "");
  const [status, setStatus] = useState<string | null>(null);

  // Read again when the tab changes, so a status changed on the clinical tab shows here.
  useEffect(() => {
    if (!staff.permissions.includes("patient.lifecycle.read")) return;
    let current = true;
    api.request<{ status: string | null }>(`/patients/${patient.patientId}/status`)
      .then((found) => { if (current) setStatus(found.status); }, () => { if (current) setStatus(null); });
    return () => { current = false; };
  }, [active]);

  return (
    <div className="space-y-6">
      <div className="no-print bg-card border rounded-lg p-4 sm:p-5 shadow-sm flex items-start gap-3">
        <Button variant="outline" size="icon" className="mt-0.5 flex-shrink-0" onClick={onBack}
          aria-label="Back to patients">
          <ArrowLeft className="h-4 w-4" />
        </Button>
        <div className="min-w-0">
          <h1 className="text-xl sm:text-2xl font-bold text-foreground tracking-tight flex flex-wrap items-center gap-2">
            {patient.firstName} {patient.middleName} {patient.lastName}
            {patient.bloodGroup && <Badge variant={patient.bloodGroup.includes("+") ? "default" : "destructive"}
              className="text-xs font-semibold">{patient.bloodGroup}</Badge>}
          </h1>
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 mt-1.5 text-sm text-muted-foreground">
            <span>File <span className="font-semibold text-foreground">{patient.hospitalPatientNumber}</span></span>
            {patient.governmentId && <span>ID <span className="font-semibold text-foreground">{patient.governmentId}</span></span>}
            <span>DOB <span className="font-semibold text-foreground">{patient.dateOfBirth}</span>{" "}
              <span className="text-xs">({age(patient.dateOfBirth)}y)</span></span>
            {patient.gender && <span>Gender <span className="font-semibold text-foreground">{genders[patient.gender]}</span></span>}
            {status && <span className={`text-xs font-medium ${status === "ACTIVE" ? "text-green-700"
              : status === "DECEASED" ? "text-gray-500" : "text-yellow-700"}`}>
              &#9679; {statusLabels[status as PatientStatus] ?? status}</span>}
          </div>
          <SchedulePills {...props} />
          {added && <p role="status" className="mt-2 text-sm font-medium text-green-700">Patient registered.</p>}
          {!available.length && <p className="mt-2 text-sm">Your staff role has no record tabs for this patient.</p>}
        </div>
      </div>

      <PatientFile.Provider value={true}>
        <Tabs value={active} onValueChange={setActive}>
          <TabsList className="no-print flex-wrap sm:flex-wrap">
            {available.map(({ id, label }) => <TabsTrigger key={id} value={id} className="flex-none sm:flex-1">{label}</TabsTrigger>)}
          </TabsList>
          {available.map(({ id, component: Content }) => (
            <TabsContent key={id} value={id} className="mt-4">
              <div className="grid grid-cols-[minmax(0,1fr)] gap-4">
                <Suspense fallback={<p role="status">Loading&hellip;</p>}><Content {...props} /></Suspense>
              </div>
            </TabsContent>
          ))}
        </Tabs>
      </PatientFile.Provider>
    </div>
  );
}
