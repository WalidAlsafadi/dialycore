import { Card, CardContent, CardHeader, CardTitle } from "../../components/ui/card";
import type { Prescription } from "./PrescriptionsSection";
import { unavailable, useRelated, type Access, type Condition, type Order } from "./related";
import { age, type PatientViewProps, type StaffSectionProps } from "./shared";

const genders: Record<string, string> = { FEMALE: "Female", MALE: "Male", OTHER: "Other", UNKNOWN: "Unknown" };
type Sheet = { sessionId: string; state: string; startedAt: string | null; signedAt: string | null };
type Appointment = { occurrenceId: string; appointmentDate: string; period: string; status: string };
type Allergy = { id: string; substance: string; reaction: string };

export const periodLabel = (period: string) => period.replace(/^PERIOD-/, "Period ");

function Facts({ title, rows }: { title: string; rows: [string, string][] }) {
  return (
    <Card>
      <CardHeader><CardTitle className="text-lg sm:text-xl">{title}</CardTitle></CardHeader>
      <CardContent>
        <dl className="divide-y text-sm">
          {rows.map(([label, value]) => <div key={label} className="flex justify-between gap-4 py-2">
            <dt className="text-muted-foreground">{label}</dt>
            <dd className="text-right font-medium">{value}</dd>
          </div>)}
        </dl>
      </CardContent>
    </Card>
  );
}

function Overview({ api, staff, patient }: PatientViewProps) {
  const id = patient.patientId;
  const sheets = useRelated<Sheet[]>(api, staff, "treatment.read", `/treatment-sheets?patientId=${id}&limit=100`);
  const versions = useRelated<Prescription[]>(api, staff, "orders.read", `/prescriptions?patientId=${id}&limit=100`);
  const orders = useRelated<Order[]>(api, staff, "orders.read", `/medication-orders?patientId=${id}&limit=100`);
  const appointments = useRelated<Appointment[]>(api, staff, "scheduling.read", `/schedule-occurrences?patientId=${id}&limit=100`);
  const accesses = useRelated<Access[]>(api, staff, "treatment.access.read", `/vascular-accesses?patientId=${id}&limit=100`);
  const conditions = useRelated<Condition[]>(api, staff, "patient.clinical.read", `/patients/${id}/medical-conditions?limit=100`);
  const allergies = useRelated<Allergy[]>(api, staff, "patient.clinical.read", `/patients/${id}/allergies?limit=100`);
  const allergy = useRelated<{ allergyStatus: string }>(api, staff, "patient.clinical.read", `/patients/${id}/allergy-status`);

  const today = new Date().toLocaleDateString("en-CA");
  const order = versions?.find(({ status }) => status === "ISSUED");
  const access = accesses?.find((entry) => entry.isPrimary && !entry.endedDate);
  const last = sheets?.map((sheet) => sheet.startedAt).filter(Boolean).sort().pop();
  const next = appointments?.filter((entry) => entry.status === "SCHEDULED" && entry.appointmentDate >= today)
    .sort((a, b) => a.appointmentDate.localeCompare(b.appointmentDate))[0];
  const recorded = (result: unknown, text: () => string) => result ? text() : unavailable(result);
  // Unknown allergies and no known allergies are different statements.
  const allergyText = () => allergies?.length ? allergies.map((entry) => `${entry.substance} (${entry.reaction})`).join(", ")
    : allergy?.allergyStatus === "NO_KNOWN_ALLERGIES" ? "No known allergies" : "Unknown";

  return (
    <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
      <Facts title="Demographics" rows={[
        ["File number", patient.hospitalPatientNumber], ["Government ID", patient.governmentId ?? "Not recorded"],
        ["Date of birth", `${patient.dateOfBirth} (${age(patient.dateOfBirth)} years)`],
        ["Gender", genders[patient.gender ?? ""] ?? "Not recorded"], ["Blood group", patient.bloodGroup ?? "Unknown"],
      ]} />
      <Facts title="Treatment summary" rows={[
        ["Dialysis order", recorded(versions, () => order
          ? `${order.settings.frequencyPerWeek ?? "-"} per week, ${order.settings.orderedDurationHours ?? "-"} h`
          : "No issued order")],
        ["Dry weight", recorded(versions, () => order?.settings.dryWeightKg ? `${order.settings.dryWeightKg} kg` : "Not set")],
        ["Vascular access", recorded(accesses, () => access ? `${access.accessType}, ${access.side} ${access.site}` : "None recorded")],
        ["Dialysis sheets", recorded(sheets, () => `${sheets!.length}`)],
        ["Last session", recorded(sheets, () => last?.slice(0, 10) ?? "None")],
        ["Next appointment", recorded(appointments, () => next
          ? `${next.appointmentDate}, ${periodLabel(next.period)}` : "None booked")],
      ]} />
      <Facts title="Safety information" rows={[
        ["Allergies", recorded(allergies, allergyText)],
        ["Conditions", recorded(conditions, () => conditions!.map((entry) => entry.conditionName).join(", ") || "None recorded")],
      ]} />
      <Facts title="Medications" rows={orders ? orders.filter((entry) => entry.courseStatus === "ACTIVE")
        .map((entry) => [entry.drugNameSnapshot, `${entry.prescribedDose} ${entry.doseUnit}, ${entry.frequency}`])
        : [["Active orders", unavailable(orders)]]} />
    </div>
  );
}

export default function PatientOverview(props: StaffSectionProps) {
  return <Overview key={props.patient!.patientId} {...props} patient={props.patient!} />;
}
