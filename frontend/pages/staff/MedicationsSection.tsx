import { MedicationCatalog } from "./MedicationCatalog";
import { MedicationOrders } from "./MedicationOrders";
import { PatientContext } from "./PatientSearch";
import type { StaffSectionProps } from "./shared";
import { SectionHeader } from "./shared";

export default function MedicationsSection(props: StaffSectionProps) {
  const canReadOrders = props.staff.permissions.includes("orders.read");
  return <>
    <SectionHeader title="Medications" subtitle="Medication catalog and patient orders." />
    {canReadOrders && <PatientContext {...props} />}
    {canReadOrders && props.patient &&
      <MedicationOrders key={props.patient.patientId} {...props} patient={props.patient} />}
    <MedicationCatalog api={props.api} staff={props.staff} />
  </>;
}
