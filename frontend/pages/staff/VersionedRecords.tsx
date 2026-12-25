import { useEffect, useState, type ReactNode } from "react";
import { Button } from "../../components/ui/button";
import {
  Field, formatInstant, grid, panel, staffName, TaskStatus, useTask, value, type PatientViewProps,
} from "./shared";

export type Version = {
  versionId: string; versionNumber: number; reportedAt: string; correctionReason: string | null;
  recordedByUserId: string; createdAt: string;
};

export type RecordKind<R, V extends Version> = {
  title: string;
  /** Collection path, for example `/lab-investigations`. */
  path: string;
  /** Child collection holding the immutable versions. */
  versions: "results" | "reports";
  permission: string;
  createPermission: string;
  correctPermission: string;
  recordId: (record: R) => string;
  describe: (record: R) => ReactNode;
  registerFields: ReactNode;
  registerBody: (data: FormData) => Record<string, unknown>;
  /** Inputs for one version; `previous` prefills a correction. */
  versionFields: (previous: V | null) => ReactNode;
  versionBody: (data: FormData) => Record<string, unknown>;
  showVersion: (version: V, record: R) => ReactNode;
  /** Loads anything a correction must carry over that the history list omits. */
  completeVersion?: (version: V, record: R) => Promise<V>;
};

export function instantValue(data: FormData, name: string) {
  return new Date(value(data, name)).toISOString();
}

const PAGE = 100;

export function VersionedRecords<R, V extends Version>({ api, staff, patient, kind }: PatientViewProps & { kind: RecordKind<R, V> }) {
  const [records, setRecords] = useState<R[] | null>(null);
  const [selected, setSelected] = useState<R | null>(null);
  const [versions, setVersions] = useState<V[] | null>(null);
  const [correcting, setCorrecting] = useState<V | null>(null);
  const task = useTask();
  const has = (permission: string) => staff.permissions.includes(permission);

  async function load() {
    setRecords(await api.request<R[]>(`${kind.path}?patientId=${patient.patientId}&limit=${PAGE}`));
  }

  async function open(record: R) {
    setSelected(record);
    setVersions(null);
    setCorrecting(null);
    const found = await api.request<V[]>(`${kind.path}/${kind.recordId(record)}/${kind.versions}?limit=${PAGE}`);
    setVersions([...found].sort((a, b) => b.versionNumber - a.versionNumber));
  }

  useEffect(() => { if (has(kind.permission)) void task.run(load); }, []);

  if (!has(kind.permission)) {
    return <p className={panel}>Viewing {kind.title.toLowerCase()} requires the {kind.permission} permission.</p>;
  }

  const base = selected ? `${kind.path}/${kind.recordId(selected)}/${kind.versions}` : "";
  const latest = versions?.[0];

  return <>
    <TaskStatus task={task} />
    <section className={panel}>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-2xl font-semibold leading-none tracking-tight">{kind.title}</h2>
        <Button variant="outline" disabled={task.busy} onClick={() => void task.run(load)}>Reload</Button>
      </div>
      {records?.length === 0 && <p role="status" className="mt-2 text-sm">Nothing is recorded for this patient.</p>}
      {!!records?.length && <ul className="mt-2 divide-y">
        {records.map((record) => <li key={kind.recordId(record)}>
          <Button variant="ghost" disabled={task.busy} className="h-auto min-h-10 whitespace-normal text-left"
            aria-pressed={!!selected && kind.recordId(selected) === kind.recordId(record)}
            onClick={() => void task.run(() => open(record))}>
            {kind.describe(record)}
          </Button>
        </li>)}
      </ul>}
    </section>

    {has(kind.createPermission) && <form className={`${panel} grid gap-3`} onSubmit={(event) => {
      const form = event.currentTarget;
      task.submit(event, async (data) => {
        const created = await api.create<R>(kind.path, { patientId: patient.patientId, ...kind.registerBody(data) });
        form.reset();
        await load();
        await open(created);
      });
    }}>
      <h3 className="font-semibold">Register {kind.title.toLowerCase()}</h3>
      <div className={grid}>{kind.registerFields}</div>
      <Button className="justify-self-start" disabled={task.busy}>Register</Button>
    </form>}

    {selected && versions && (
      <section className={`${panel} grid gap-3`}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Version history: {kind.describe(selected)}</h2>
        {versions.length === 0 && <p role="status" className="text-sm">No result has been recorded yet.</p>}
        <ol className="divide-y">
          {versions.map((version) => <li key={version.versionId} className="grid gap-2 py-3 text-sm">
            <p className="font-semibold">
              Version {version.versionNumber}{version === latest ? " (current)" : " (replaced, retained unchanged)"}
            </p>
            {kind.showVersion(version, selected)}
            {version.correctionReason && <p>Correction reason: {version.correctionReason}</p>}
            <p className="text-muted-foreground">
              Reported {formatInstant(version.reportedAt)} &middot; recorded {formatInstant(version.createdAt)} by {staffName(staff, version.recordedByUserId)}
            </p>
          </li>)}
        </ol>
        {latest && !correcting && has(kind.correctPermission) && <Button variant="outline" className="justify-self-start"
          disabled={task.busy} onClick={() => void task.run(async () => {
            setCorrecting(kind.completeVersion ? await kind.completeVersion(latest, selected) : latest);
          })}>Correct the current version</Button>}
        {(versions.length === 0 ? has(kind.createPermission) : !!correcting) && (
          <form key={correcting?.versionId ?? "initial"} className="grid gap-3 rounded-lg border p-3"
            onSubmit={(event) => task.submit(event, async (data) => {
              try {
                if (correcting) {
                  await api.create(`${base}/${correcting.versionId}/corrections`, {
                    [kind.versions === "results" ? "result" : "report"]: kind.versionBody(data),
                    correctionReason: value(data, "correctionReason"),
                  });
                } else {
                  await api.create(base, kind.versionBody(data));
                }
              } catch (problem) {
                // Show the version another user added; the typed values stay with their error.
                const found = await api.request<V[]>(`${base}?limit=${PAGE}`);
                setVersions([...found].sort((a, b) => b.versionNumber - a.versionNumber));
                throw problem;
              }
              await open(selected);
            })}>
            <h3 className="font-semibold">
              {correcting ? `Correction of version ${correcting.versionNumber}` : "Record the first result"}
            </h3>
            <div className={grid}>
              {kind.versionFields(correcting)}
              {correcting && <Field label="Correction reason" name="correctionReason" maxLength={2000} required />}
            </div>
            <div className="flex gap-3">
              <Button disabled={task.busy}>{correcting ? "Save as new version" : "Record result"}</Button>
              {correcting && <Button type="button" variant="outline" onClick={() => setCorrecting(null)}>Cancel</Button>}
            </div>
          </form>
        )}
      </section>
    )}
  </>;
}
