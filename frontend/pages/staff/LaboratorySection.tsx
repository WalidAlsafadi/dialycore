import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { PatientContext } from "./PatientSearch";
import { control, Field, formatInstant, optional, value, type PatientViewProps, type StaffSectionProps } from "./shared";
import { instantValue, VersionedRecords, type RecordKind, type Version } from "./VersionedRecords";

type Investigation = {
  investigationId: string; testCode: string; testName: string; specimen: string; collectedAt: string; laboratoryName: string;
};
type LabResult = Version & {
  numericResult: number | null; qualitativeResult: string | null; unit: string | null; resultStatus: string;
};
type Serology = { serologyId: string; testMarker: string; collectedAt: string; laboratoryName: string };
type SerologyResult = Version & { result: string };
type Culture = {
  cultureId: string; sessionId: string | null; specimen: string; collectedAt: string; laboratoryName: string;
};
type Susceptibility = { antimicrobialName: string; interpretation: string; micValue: number | null };
type CultureReport = Version & {
  reportStatus: string; cultureResult: string; organism: string | null; susceptibilities?: Susceptibility[];
};
type ReportDetail = { report: CultureReport; susceptibilities: Susceptibility[] };

const statuses = ["PENDING", "PRELIMINARY", "FINAL"];
const local = (iso: string) => {
  const parsed = new Date(iso);
  return new Date(parsed.getTime() - parsed.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
};

/** Shows the stored text. UNKNOWN is deliberately styled so it cannot be read as NEGATIVE. */
function ResultValue({ text }: { text: string }) {
  const style = text.toUpperCase() === "UNKNOWN" ? "border-2 border-dashed border-amber-700 text-amber-800"
    : text.toUpperCase() === "NEGATIVE" ? "border-2 border-solid border-primary text-primary" : "border border-muted-foreground";
  return <span className={`inline-block rounded-md px-2 py-0.5 font-semibold ${style}`}>
    {text}{text.toUpperCase() === "UNKNOWN" ? " (not determined)" : ""}
  </span>;
}

function StatusSelect({ name, label, current }: { name: string; label: string; current?: string }) {
  return (
    <div className="grid gap-1 text-sm font-medium">
      <label htmlFor={`lab-${name}`}>{label}</label>
      <select id={`lab-${name}`} name={name} className={control} defaultValue={current ?? ""} required>
        <option value="" disabled>Choose a status</option>
        {statuses.map((status) => <option key={status}>{status}</option>)}
      </select>
    </div>
  );
}

const collectedFields = <>
  <Field label="Collected at" name="collectedAt" type="datetime-local" required />
  <Field label="Laboratory" name="laboratoryName" maxLength={200} required />
</>;

const reportedAt = <Field label="Reported at" name="reportedAt" type="datetime-local" required />;

const investigations: RecordKind<Investigation, LabResult> = {
  title: "Investigations", path: "/lab-investigations", versions: "results",
  permission: "laboratory.read", createPermission: "laboratory.create", correctPermission: "laboratory.correct",
  recordId: (record) => record.investigationId,
  describe: (record) => `${record.testName} (${record.testCode}) · ${record.specimen} · ${formatInstant(record.collectedAt)} · ${record.laboratoryName}`,
  registerFields: <>
    <Field label="Test code" name="testCode" maxLength={100} required />
    <Field label="Test name" name="testName" maxLength={200} required />
    <Field label="Specimen" name="specimen" maxLength={200} required />
    {collectedFields}
  </>,
  registerBody: (data) => ({
    testCode: value(data, "testCode"), testName: value(data, "testName"), specimen: value(data, "specimen"),
    collectedAt: instantValue(data, "collectedAt"), laboratoryName: value(data, "laboratoryName"),
  }),
  versionFields: (previous) => <>
    <Field label="Numeric result" name="numericResult" type="number" step="any" defaultValue={previous?.numericResult ?? ""} />
    <Field label="Qualitative result" name="qualitativeResult" maxLength={2000} defaultValue={previous?.qualitativeResult ?? ""} />
    <Field label="Unit" name="unit" maxLength={80} defaultValue={previous?.unit ?? ""} />
    <StatusSelect name="resultStatus" label="Result status" current={previous?.resultStatus} />
    {reportedAt}
  </>,
  versionBody: (data) => ({
    // Sent as typed so the service keeps the exact decimal.
    numericResult: optional(data, "numericResult"), qualitativeResult: optional(data, "qualitativeResult"),
    unit: optional(data, "unit"), resultStatus: value(data, "resultStatus"), reportedAt: instantValue(data, "reportedAt"),
  }),
  showVersion: (version) => <>
    <p>
      {version.numericResult !== null && <span className="mr-3 font-semibold">{version.numericResult} {version.unit}</span>}
      {version.qualitativeResult !== null && <ResultValue text={version.qualitativeResult} />}
      {version.numericResult === null && version.qualitativeResult === null && <em>No result value entered</em>}
    </p>
    <p>Status: {version.resultStatus}</p>
  </>,
};

const serologies: RecordKind<Serology, SerologyResult> = {
  title: "Viral serology", path: "/viral-serologies", versions: "results",
  permission: "laboratory.serology.read", createPermission: "laboratory.serology.create",
  correctPermission: "laboratory.serology.correct",
  recordId: (record) => record.serologyId,
  describe: (record) => `${record.testMarker} · ${formatInstant(record.collectedAt)} · ${record.laboratoryName}`,
  registerFields: <>
    <div className="grid gap-1 text-sm font-medium">
      <label htmlFor="serology-marker">Test marker</label>
      <select id="serology-marker" name="testMarker" className={control} required>
        <option>HBsAg</option><option>anti-HCV</option><option>HIV</option>
      </select>
    </div>
    {collectedFields}
  </>,
  registerBody: (data) => ({
    testMarker: value(data, "testMarker"), collectedAt: instantValue(data, "collectedAt"),
    laboratoryName: value(data, "laboratoryName"),
  }),
  versionFields: (previous) => <>
    <Field label="Result as reported (UNKNOWN is not NEGATIVE)" name="result" maxLength={2000} list="serology-values"
      defaultValue={previous?.result ?? ""} required />
    <datalist id="serology-values"><option value="UNKNOWN" /><option value="NEGATIVE" /></datalist>
    {reportedAt}
  </>,
  versionBody: (data) => ({ result: value(data, "result"), reportedAt: instantValue(data, "reportedAt") }),
  showVersion: (version) => <p><ResultValue text={version.result} /></p>,
};

function SusceptibilityFields({ previous }: { previous: Susceptibility[] }) {
  const [rows, setRows] = useState(() => previous.map((entry, key) => ({ key, ...entry })));
  const next = () => Math.max(-1, ...rows.map(({ key }) => key)) + 1;
  return (
    <fieldset className="col-span-full grid gap-3">
      <legend className="text-sm font-semibold">Susceptibility for this report version</legend>
      {rows.map((row) => <div key={row.key} className="grid items-end gap-3 sm:grid-cols-4">
        <input type="hidden" name="susceptibilityRow" value={row.key} />
        <Field label="Antimicrobial" name={`antimicrobial-${row.key}`} maxLength={200} defaultValue={row.antimicrobialName} required />
        <div className="grid gap-1 text-sm font-medium">
          <label htmlFor={`interpretation-${row.key}`}>Interpretation</label>
          <select id={`interpretation-${row.key}`} name={`interpretation-${row.key}`} className={control}
            defaultValue={row.interpretation} required>
            <option value="" disabled>Choose S, I or R</option>
            <option>S</option><option>I</option><option>R</option>
          </select>
        </div>
        <Field label="MIC value" name={`mic-${row.key}`} type="number" step="any" defaultValue={row.micValue ?? ""} />
        <Button type="button" variant="ghost" size="sm" onClick={() => setRows(rows.filter(({ key }) => key !== row.key))}>
          Remove antimicrobial
        </Button>
      </div>)}
      <Button type="button" variant="outline" size="sm" className="justify-self-start"
        onClick={() => setRows([...rows, { key: next(), antimicrobialName: "", interpretation: "", micValue: null }])}>
        Add antimicrobial
      </Button>
    </fieldset>
  );
}

function SusceptibilityList({ load }: { load: () => Promise<Susceptibility[]>; key?: string }) {
  const [entries, setEntries] = useState<Susceptibility[] | null>(null);
  const [error, setError] = useState("");
  if (!entries) return <div>
    <Button type="button" variant="ghost" size="sm" onClick={() => {
      setError("");
      load().then(setEntries, (problem: Error) => setError(problem.message));
    }}>Show susceptibility</Button>
    {error && <p role="alert">{error}</p>}
  </div>;
  if (!entries.length) return <p>No susceptibility entries in this version.</p>;
  return <ul>{entries.map((entry, index) => <li key={index}>
    {entry.antimicrobialName}: <strong>{entry.interpretation}</strong>
    {entry.micValue !== null && ` · MIC ${entry.micValue}`}
  </li>)}</ul>;
}

function cultureKind({ api, staff }: StaffSectionProps, sessions: { sessionId: string; startedAt: string | null }[]):
  RecordKind<Culture, CultureReport> {
  const detail = (record: Culture, version: CultureReport) =>
    api.request<ReportDetail>(`/lab-cultures/${record.cultureId}/reports/${version.versionId}`);
  return {
    title: "Culture reports", path: "/lab-cultures", versions: "reports",
    permission: "laboratory.culture.read", createPermission: "laboratory.culture.create",
    correctPermission: "laboratory.culture.correct",
    recordId: (record) => record.cultureId,
    describe: (record) => `${record.specimen} · ${formatInstant(record.collectedAt)} · ${record.laboratoryName}${record.sessionId ? " · linked to a treatment sheet" : ""}`,
    registerFields: <>
      <Field label="Specimen" name="specimen" maxLength={200} required />
      {collectedFields}
      {staff.permissions.includes("treatment.read") && <div className="grid gap-1 text-sm font-medium">
        <label htmlFor="culture-session">Treatment sheet (optional)</label>
        <select id="culture-session" name="sessionId" className={control} defaultValue="">
          <option value="">Not linked</option>
          {sessions.map((session) => <option key={session.sessionId} value={session.sessionId}>
            {session.startedAt ? formatInstant(session.startedAt) : "Unstarted"} ({session.sessionId.slice(0, 8)})
          </option>)}
        </select>
      </div>}
    </>,
    registerBody: (data) => ({
      sessionId: optional(data, "sessionId"), specimen: value(data, "specimen"),
      collectedAt: instantValue(data, "collectedAt"), laboratoryName: value(data, "laboratoryName"),
    }),
    versionFields: (previous) => <>
      <StatusSelect name="reportStatus" label="Report status" current={previous?.reportStatus} />
      <Field label="Culture result" name="cultureResult" maxLength={2000} defaultValue={previous?.cultureResult ?? ""} required />
      <Field label="Organism" name="organism" maxLength={200} defaultValue={previous?.organism ?? ""} />
      <Field label="Reported at" name="reportedAt" type="datetime-local" required
        defaultValue={previous ? local(previous.reportedAt) : ""} />
      <SusceptibilityFields previous={previous?.susceptibilities ?? []} />
    </>,
    versionBody: (data) => ({
      reportStatus: value(data, "reportStatus"), cultureResult: value(data, "cultureResult"),
      organism: optional(data, "organism"), reportedAt: instantValue(data, "reportedAt"),
      susceptibilities: data.getAll("susceptibilityRow").map((row) => ({
        antimicrobialName: value(data, `antimicrobial-${row}`), interpretation: value(data, `interpretation-${row}`),
        micValue: optional(data, `mic-${row}`),
      })),
    }),
    showVersion: (version, record) => <>
      <p><ResultValue text={version.cultureResult} /></p>
      <p>Organism: {version.organism ?? "Not recorded"} &middot; Status: {version.reportStatus}</p>
      <SusceptibilityList key={version.versionId} load={async () => (await detail(record, version)).susceptibilities} />
    </>,
    completeVersion: async (version, record) => ({
      ...version, susceptibilities: (await detail(record, version)).susceptibilities,
    }),
  };
}

const tabs = [["investigations", "Investigations"], ["serology", "Viral serology"], ["cultures", "Cultures"]] as const;

export default function LaboratorySection(props: StaffSectionProps) {
  return <>
    <PatientContext {...props} />
    {props.patient && <PatientLaboratory key={props.patient.patientId} {...props} patient={props.patient} />}
  </>;
}

function PatientLaboratory(props: PatientViewProps) {
  const [tab, setTab] = useState<typeof tabs[number][0]>("investigations");
  const [sessions, setSessions] = useState<{ sessionId: string; startedAt: string | null }[]>([]);
  const { api, staff, patient } = props;

  useEffect(() => {
    if (!staff.permissions.includes("treatment.read")) return;
    // The optional link is unavailable if sheets cannot be listed; cultures still work without it.
    api.request<typeof sessions>(`/treatment-sheets?patientId=${patient.patientId}&limit=100`).then(setSessions, () => {});
  }, []);

  return <>
    <div className="flex flex-wrap gap-2" role="group" aria-label="Laboratory record types">
      {tabs.map(([id, label]) => <Button key={id} variant={tab === id ? "default" : "outline"} aria-pressed={tab === id}
        onClick={() => setTab(id)}>{label}</Button>)}
    </div>
    {tab === "investigations" && <div key="i" className="grid gap-4"><VersionedRecords {...props} kind={investigations} /></div>}
    {tab === "serology" && <div key="s" className="grid gap-4"><VersionedRecords {...props} kind={serologies} /></div>}
    {tab === "cultures" && <div key="c" className="grid gap-4"><VersionedRecords {...props} kind={cultureKind(props, sessions)} /></div>}
  </>;
}
