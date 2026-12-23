import { useState } from "react";
import { Button } from "../../../components/ui/button";
import { PatientContext } from "../PatientSearch";
import type { StaffSectionProps } from "../shared";
import MonthlyReport from "./MonthlyReport";
import PatientReport from "./PatientReport";
import "./reporting.css";

export default function ReportingSection(props: StaffSectionProps) {
  const { api, staff, patient } = props;
  const tabs = [
    { id: "patient", label: "Patient report", permission: "reporting.patient.read" },
    { id: "monthly", label: "Monthly unit statistics", permission: "reporting.unit.read" },
  ].filter(({ permission }) => staff.permissions.includes(permission));
  const [tab, setTab] = useState(tabs[0]?.id);
  // Only a prepared (audited) print view may reach paper.
  const [prepared, setPrepared] = useState(false);

  return (
    <div className={`reporting-root grid gap-4 ${prepared ? "is-prepared" : ""}`}>
      <p className="print-refusal">Use "Prepare print" in Reporting before printing a report.</p>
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
