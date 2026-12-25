import { useContext, useState } from "react";
import { Button } from "../../../components/ui/button";
import { PatientContext } from "../PatientSearch";
import { PatientFile, SectionHeader, type StaffSectionProps } from "../shared";
import MonthlyReport from "./MonthlyReport";
import PatientReport from "./PatientReport";
import "./reporting.css";

export default function ReportingSection(props: StaffSectionProps) {
  const { api, staff, patient } = props;
  const inFile = useContext(PatientFile);
  const tabs = [
    { id: "monthly", label: "Monthly unit statistics", permission: "reporting.unit.read" },
    { id: "patient", label: "Patient report", permission: "reporting.patient.read" },
  ].filter(({ id, permission }) => staff.permissions.includes(permission) && (!inFile || id === "patient"));
  const [tab, setTab] = useState(tabs[0]?.id);
  // Only a prepared (audited) print view may reach paper.
  const [prepared, setPrepared] = useState(false);

  return (
    <div className={`reporting-root grid gap-4 ${prepared ? "is-prepared" : ""}`}>
      <p className="print-refusal">Use "Prepare print" in Reporting before printing a report.</p>
      <SectionHeader title="Unit Stats" subtitle="Monthly statistics and patient reports." />
      <div className="no-print flex flex-wrap gap-2" role="group" aria-label="Report type">
        {tabs.map(({ id, label }) => <Button key={id} variant={tab === id ? "default" : "outline"} aria-pressed={tab === id}
          onClick={() => { setTab(id); setPrepared(false); }}>{label}</Button>)}
      </div>
      {tab === "patient" && <>
        <div className="no-print grid gap-4"><PatientContext {...props} /></div>
        {patient && <PatientReport key={patient.patientId} api={api} staff={staff} patient={patient} onPrepared={setPrepared} />}
      </>}
      {tab === "monthly" && <MonthlyReport api={api} staff={staff} onPrepared={setPrepared} />}
    </div>
  );
}
