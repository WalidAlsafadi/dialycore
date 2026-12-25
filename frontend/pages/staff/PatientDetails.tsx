import { lazy, Suspense, useEffect, useState, type ComponentType } from "react";
import { ArrowLeft } from "lucide-react";
import { Button } from "../../components/ui/button";
import { Card, CardContent, CardHeader } from "../../components/ui/card";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "../../components/ui/tabs";
import ClinicalSection from "./clinical/ClinicalSection";
import { statusLabels, type PatientStatus } from "./clinical/Lifecycle";
import LaboratorySection from "./LaboratorySection";
import MedicationsSection from "./MedicationsSection";
import PrescriptionsSection from "./PrescriptionsSection";
import SchedulingSection from "./SchedulingSection";
import { age, PatientFile, type Patient, type StaffSectionProps } from "./shared";
import { TreatmentRecord } from "./TreatmentRecord";

const ReportingSection = lazy(() => import("./reporting/ReportingSection"));
const DialysisRecord = (props: StaffSectionProps) => <TreatmentRecord {...props} patient={props.patient!} />;
const genders: Record<string, string> = { FEMALE: "Female", MALE: "Male", OTHER: "Other", UNKNOWN: "Unknown" };

type FileTab = { id: string; label: string; permissions: string[]; component: ComponentType<StaffSectionProps> };

// The original file's five tabs, followed by the workflows added since.
const tabs: FileTab[] = [
  { id: "orders", label: "Doctor's Order", permissions: ["orders.read"], component: PrescriptionsSection },
  { id: "record", label: "Dialysis Record", permissions: ["treatment.read", "treatment.write"],
    component: DialysisRecord },
  { id: "drugs", label: "Drugs", permissions: ["orders.read"], component: MedicationsSection },
  { id: "labs", label: "Lab & Cultures",
    permissions: ["laboratory.read", "laboratory.serology.read", "laboratory.culture.read"], component: LaboratorySection },
  { id: "clinical", label: "Clinical Record",
    permissions: ["patient.lifecycle.read", "patient.clinical.read", "treatment.access.read"], component: ClinicalSection },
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
    <div className="space-y-4 sm:space-y-6">
      <Card className="no-print">
        <CardHeader className="pb-3 sm:pb-6">
          <div className="flex items-start gap-3 sm:gap-4">
            <Button variant="ghost" size="icon" onClick={onBack} aria-label="Back to patients">
              <ArrowLeft className="h-5 w-5" />
            </Button>
            <div className="flex-1 min-w-0">
              <div className="flex flex-wrap items-center gap-2 sm:gap-3">
                <h1 className="text-xl sm:text-2xl md:text-3xl font-bold text-foreground">
                  {patient.firstName} {patient.middleName} {patient.lastName}
                </h1>
                {patient.bloodGroup && <span className="rounded-full bg-primary px-3 py-1 text-xs font-bold text-white">
                  {patient.bloodGroup}</span>}
              </div>
              <div className="mt-1 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs sm:text-sm text-muted-foreground">
                <span>File <strong className="text-foreground">{patient.hospitalPatientNumber}</strong></span>
                {patient.governmentId && <span>ID <strong className="text-foreground">{patient.governmentId}</strong></span>}
                <span>DOB <strong className="text-foreground">{patient.dateOfBirth}</strong> ({age(patient.dateOfBirth)}y)</span>
                {patient.gender && <span>Gender <strong className="text-foreground">{genders[patient.gender]}</strong></span>}
                {status && <span className={`font-semibold ${status === "ACTIVE" ? "text-green-700" : "text-amber-700"}`}>
                  {statusLabels[status as PatientStatus] ?? status}</span>}
              </div>
              {added && <p role="status" className="mt-2 text-sm font-medium text-green-700">Patient registered.</p>}
            </div>
          </div>
        </CardHeader>
        {!available.length && <CardContent>Your staff role has no record tabs for this patient.</CardContent>}
      </Card>

      <PatientFile.Provider value={true}>
        <Tabs value={active} onValueChange={setActive}>
          <TabsList className="no-print flex-nowrap sm:flex-nowrap">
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
