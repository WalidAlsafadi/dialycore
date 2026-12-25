import { useEffect, useRef, useState } from "react";
import { FileText, Plus, Search } from "lucide-react";
import { Button } from "../../components/ui/button";
import { Card, CardContent } from "../../components/ui/card";
import { Dialog, DialogFooter, DialogHeader, DialogTitle } from "../../components/ui/dialog";
import { Input } from "../../components/ui/input";
import { Select } from "../../components/ui/select";
import { Spinner } from "../../components/ui/spinner";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/table";
import { StatusPill } from "./StatusPill";
import type { PatientStatus } from "./clinical/Lifecycle";
import { age, Field, PageHeader, TaskStatus, useTask, value, type Patient, type StaffSectionProps } from "./shared";

const PAGE = 25;
const genders: Record<string, string> = { FEMALE: "Female", MALE: "Male", OTHER: "Other", UNKNOWN: "Unknown" };

export function PatientList({ api, staff, onOpen, onCreated }: Pick<StaffSectionProps, "api" | "staff"> & {
  onOpen: (patientId: string) => Promise<void>; onCreated: (patient: Patient) => void;
}) {
  const [patients, setPatients] = useState<Patient[] | null>(null);
  const [statuses, setStatuses] = useState<Record<string, PatientStatus>>({});
  const [more, setMore] = useState(false);
  const [search, setSearch] = useState("");
  const [adding, setAdding] = useState(false);
  const task = useTask();
  const opening = useTask();
  const latest = useRef(0);
  const can = (permission: string) => staff.permissions.includes(permission);

  // The search text goes to the service; a slower, older answer is discarded.
  async function load(offset: number) {
    const request = ++latest.current;
    const found = await api.request<Patient[]>(
      `/patients?search=${encodeURIComponent(search.trim())}&limit=${PAGE}&offset=${offset}`);
    if (request !== latest.current) return;
    setPatients((loaded) => offset ? [...loaded ?? [], ...found] : found);
    setMore(found.length === PAGE);
    if (!can("patient.lifecycle.read") || !found.length) return;
    // One authorized request for the whole page of statuses.
    const page = await api.request<{ patientId: string; status: PatientStatus }[]>(
      `/patients/statuses?${found.map((entry) => `id=${entry.patientId}`).join("&")}`);
    setStatuses((known) => ({ ...known, ...Object.fromEntries(page.map((entry) => [entry.patientId, entry.status])) }));
  }

  useEffect(() => {
    if (!can("patient.read")) return;
    const timer = setTimeout(() => void task.run(() => load(0)), search ? 300 : 0);
    return () => clearTimeout(timer);
  }, [search]);

  return (
    <div className="space-y-8">
      <PageHeader title="Patients" subtitle="Manage patient registry and medical files.">
        {can("patient.create") && (
          <Button onClick={() => setAdding(true)} className="font-medium">
            <Plus className="mr-2 h-5 w-5" aria-hidden="true" /> Add Patient
          </Button>
        )}
      </PageHeader>
      {!can("patient.read") && <p>Your staff role has no patient access.</p>}
      {can("patient.read") && <>
        <div className="relative w-full max-w-md">
          <Search className="absolute left-3 top-3 h-5 w-5 text-muted-foreground" aria-hidden="true" />
          <Input aria-label="Search by name or patient number" placeholder="Search by name or patient number..."
            className="pl-10 h-11 rounded-lg" value={search} onChange={(event) => setSearch(event.target.value)} />
        </div>
        <TaskStatus task={task} />
        <TaskStatus task={opening} />
        <Card>
          <CardContent className="p-0">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>File No</TableHead>
                  <TableHead>Name</TableHead>
                  <TableHead className="hidden md:table-cell">ID Number</TableHead>
                  <TableHead className="hidden sm:table-cell">Age</TableHead>
                  <TableHead className="hidden lg:table-cell">Gender</TableHead>
                  <TableHead className="hidden lg:table-cell">DOB</TableHead>
                  <TableHead className="hidden md:table-cell">Blood Group</TableHead>
                  {can("patient.lifecycle.read") && <TableHead className="hidden sm:table-cell">Status</TableHead>}
                  <TableHead className="text-right">Actions</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {patients === null ? (
                  <TableRow><TableCell colSpan={9} className="h-24">
                    <div className="flex justify-center" role="status">
                      <Spinner className="text-primary" /><span className="sr-only">Loading patients</span>
                    </div>
                  </TableCell></TableRow>
                ) : !patients.length ? (
                  <TableRow><TableCell colSpan={9} className="text-center h-24">No patients found.</TableCell></TableRow>
                ) : patients.map((entry) => (
                  <TableRow key={entry.patientId}>
                    <TableCell className="font-mono">{entry.hospitalPatientNumber}</TableCell>
                    <TableCell className="font-medium">{entry.firstName} {entry.lastName}</TableCell>
                    <TableCell className="hidden md:table-cell">{entry.governmentId}</TableCell>
                    <TableCell className="hidden sm:table-cell">{age(entry.dateOfBirth)}</TableCell>
                    <TableCell className="hidden lg:table-cell">{genders[entry.gender ?? ""] ?? "-"}</TableCell>
                    <TableCell className="hidden lg:table-cell">{entry.dateOfBirth}</TableCell>
                    <TableCell className="hidden md:table-cell">
                      {entry.bloodGroup
                        ? <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-xs font-semibold ${entry.bloodGroup.includes("+")
                          ? "bg-blue-100 text-blue-800" : "bg-red-100 text-red-800"}`}>{entry.bloodGroup}</span>
                        : <span className="text-muted-foreground">-</span>}
                    </TableCell>
                    {can("patient.lifecycle.read") && <TableCell className="hidden sm:table-cell">
                      <StatusPill status={statuses[entry.patientId]} />
                    </TableCell>}
                    <TableCell className="text-right">
                      <Button variant="outline" size="sm" disabled={opening.busy}
                        aria-label={`Details of ${entry.hospitalPatientNumber}`}
                        onClick={() => void opening.run(() => onOpen(entry.patientId))}>
                        <FileText className="mr-1 sm:mr-2 h-4 w-4" aria-hidden="true" />
                        <span className="hidden sm:inline">Details</span>
                      </Button>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
        {more && <Button variant="outline" disabled={task.busy}
          onClick={() => void task.run(() => load(patients?.length ?? 0))}>Load more patients</Button>}
      </>}
      {can("patient.create") && (
        <Dialog open={adding} onOpenChange={setAdding} className="sm:max-w-2xl">
          <AddPatient api={api} onCancel={() => setAdding(false)} onCreated={(created) => {
            setAdding(false);
            onCreated(created);
          }} />
        </Dialog>
      )}
    </div>
  );
}

function AddPatient({ api, onCancel, onCreated }: {
  api: StaffSectionProps["api"]; onCancel: () => void; onCreated: (patient: Patient) => void;
}) {
  const task = useTask();
  return (
    <div className="space-y-4">
      <DialogHeader><DialogTitle>Add New Patient</DialogTitle></DialogHeader>
      <form className="space-y-4" onSubmit={(event) => task.submit(event, async (data) => {
        onCreated(await api.request<Patient>("/patients", "POST", {
          firstName: value(data, "firstName"), middleName: value(data, "middleName") || null,
          lastName: value(data, "lastName"), dateOfBirth: value(data, "dateOfBirth"),
          gender: value(data, "gender"), hospitalPatientNumber: value(data, "hospitalPatientNumber"),
          governmentId: value(data, "governmentId"), bloodGroup: value(data, "bloodGroup") || null,
        }));
      })}>
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <Field label="Hospital patient number" name="hospitalPatientNumber" placeholder="DC-000001" required />
          <Field label="Government ID" name="governmentId" placeholder="ZZ-00000001" required />
          <Field label="First name" name="firstName" required />
          <Field label="Middle name" name="middleName" />
          <Field label="Last name" name="lastName" required />
          <label className="grid gap-1 text-sm font-medium">Gender
            <Select name="gender" defaultValue="UNKNOWN">
              <option value="UNKNOWN">Unknown</option><option value="FEMALE">Female</option>
              <option value="MALE">Male</option><option value="OTHER">Other</option>
            </Select>
          </label>
          <Field label="Date of birth" name="dateOfBirth" type="date" required />
          <Field label="Blood group" name="bloodGroup" placeholder="e.g. O+" />
        </div>
        <TaskStatus task={task} />
        <DialogFooter>
          <Button type="button" variant="outline" onClick={onCancel}>Cancel</Button>
          <Button type="submit" disabled={task.busy}>Save Patient</Button>
        </DialogFooter>
      </form>
    </div>
  );
}
