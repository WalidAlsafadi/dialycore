import { useEffect, useState } from "react";
import { ChevronLeft, ChevronRight, Users } from "lucide-react";
import { Button } from "../../components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "../../components/ui/card";
import { Input } from "../../components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/table";
import { periodLabel } from "./PatientOverview";
import type { Room } from "./Rooms";
import { TaskStatus, useTask, type Patient, type StaffSectionProps } from "./shared";

type Booking = { occurrenceId: string; patientId: string; roomId: string; period: string; status: string };

const colors = [
  "bg-blue-100 text-blue-800", "bg-emerald-100 text-emerald-800", "bg-amber-100 text-amber-800",
  "bg-violet-100 text-violet-800",
];
const statusStyles: Record<string, string> = {
  SCHEDULED: "text-muted-foreground", ATTENDED: "text-green-700", MISSED: "text-red-700",
  CANCELLED: "text-gray-500", RESCHEDULED: "text-amber-700",
};
const genders: Record<string, string> = { FEMALE: "F", MALE: "M", OTHER: "O", UNKNOWN: "-" };

const shift = (date: string, days: number) => {
  const next = new Date(`${date}T12:00:00`);
  next.setDate(next.getDate() + days);
  return next.toLocaleDateString("en-CA");
};

/** One day of the unit by room and period, in the layout of the original weekly schedule. */
export function DayBoard({ api, staff, rooms, onPatient }: Pick<StaffSectionProps, "api" | "staff" | "onPatient"> & {
  rooms: Room[];
}) {
  const [date, setDate] = useState(() => new Date().toLocaleDateString("en-CA"));
  const [bookings, setBookings] = useState<Booking[] | null>(null);
  const [patients, setPatients] = useState<Record<string, Patient>>({});
  const task = useTask();
  const canReadPatients = staff.permissions.includes("patient.read");

  useEffect(() => {
    if (!canReadPatients) return;
    void task.run(async () => {
      const known: Record<string, Patient> = {};
      for (let offset = 0; offset < 1000; offset += 100) {
        const page = await api.request<Patient[]>(`/patients?limit=100&offset=${offset}`);
        page.forEach((patient) => { known[patient.patientId] = patient; });
        if (page.length < 100) break;
      }
      setPatients(known);
    });
  }, []);

  useEffect(() => {
    let current = true;
    setBookings(null);
    void task.run(async () => {
      const found = await api.request<Booking[]>(`/schedule-day?date=${date}`);
      if (current) setBookings(found);
    });
    return () => { current = false; };
  }, [date]);

  const periods = [...new Set(bookings?.map((entry) => entry.period))].sort();
  const used = rooms.filter((room) => bookings?.some((entry) => entry.roomId === room.roomId))
    .sort((a, b) => a.roomName.localeCompare(b.roomName));
  const weekday = new Date(`${date}T12:00:00`).toLocaleDateString("en", { weekday: "long" });

  return <div className="space-y-4">
    <div className="flex flex-wrap items-end gap-2">
      <Button variant="outline" size="icon" aria-label="Previous day" onClick={() => setDate(shift(date, -1))}>
        <ChevronLeft className="h-4 w-4" />
      </Button>
      <label className="grid gap-1 text-sm font-semibold">Select day
        <Input type="date" value={date} onChange={(event) => event.target.value && setDate(event.target.value)} />
      </label>
      <Button variant="outline" size="icon" aria-label="Next day" onClick={() => setDate(shift(date, 1))}>
        <ChevronRight className="h-4 w-4" />
      </Button>
      <span className="pb-2 text-sm text-muted-foreground">{weekday}</span>
    </div>
    <TaskStatus task={task} />
    {bookings?.length === 0 && <Card><CardContent className="p-6 text-center text-sm text-muted-foreground">
      No appointments are booked on this day.
    </CardContent></Card>}
    {!!bookings?.length && <Card>
      <CardContent className="p-4 sm:p-5 flex flex-wrap items-center gap-6">
        <div className="flex items-center gap-3">
          <div className="h-10 w-10 rounded-lg bg-primary/10 flex items-center justify-center">
            <Users className="h-5 w-5 text-primary" aria-hidden="true" />
          </div>
          <div>
            <p className="text-2xl font-bold text-primary leading-none">{bookings.length}</p>
            <p className="text-xs text-muted-foreground mt-0.5">Appointments on {weekday}</p>
          </div>
        </div>
        {periods.map((period, index) => <p key={period} className={`rounded-full px-3 py-1 text-xs font-semibold ${colors[index % colors.length]}`}>
          {periodLabel(period)}: {bookings.filter((entry) => entry.period === period).length}
        </p>)}
      </CardContent>
    </Card>}
    <div className="grid grid-cols-1 xl:grid-cols-2 gap-4">
      {used.map((room) => <Card key={room.roomId}>
        <CardHeader><CardTitle className="text-lg sm:text-xl">{room.roomName}
          <span className="ml-2 text-sm font-normal text-muted-foreground">{room.machineCapacity} machines</span>
        </CardTitle></CardHeader>
        <CardContent className="space-y-4">
          {periods.map((period, index) => {
            const entries = bookings!.filter((entry) => entry.roomId === room.roomId && entry.period === period);
            if (!entries.length) return null;
            return <div key={period}>
              <p className={`rounded-md px-3 py-1 text-sm font-semibold ${colors[index % colors.length]}`}>
                {periodLabel(period)} ({entries.length})</p>
              <Table>
                <TableHeader><TableRow>
                  <TableHead>#</TableHead><TableHead>Patient</TableHead>
                  <TableHead className="hidden sm:table-cell">File No</TableHead>
                  <TableHead className="hidden md:table-cell">Gender</TableHead>
                  <TableHead>Status</TableHead><TableHead className="text-right">View</TableHead>
                </TableRow></TableHeader>
                <TableBody>{entries.map((entry, position) => {
                  const patient = patients[entry.patientId];
                  return <TableRow key={entry.occurrenceId}>
                    <TableCell>{position + 1}</TableCell>
                    <TableCell className="font-medium">{patient
                      ? `${patient.firstName} ${patient.lastName}` : "Name not available"}</TableCell>
                    <TableCell className="hidden sm:table-cell font-mono">{patient?.hospitalPatientNumber ?? "-"}</TableCell>
                    <TableCell className="hidden md:table-cell">{genders[patient?.gender ?? ""] ?? "-"}</TableCell>
                    <TableCell className={`text-xs font-semibold ${statusStyles[entry.status] ?? ""}`}>
                      {entry.status.charAt(0) + entry.status.slice(1).toLowerCase()}</TableCell>
                    <TableCell className="text-right">
                      <Button variant="outline" size="sm" disabled={!patient}
                        aria-label={`Open ${patient?.hospitalPatientNumber ?? "patient"}`}
                        onClick={() => { onPatient(patient); window.location.hash = "#/patients"; }}>View</Button>
                    </TableCell>
                  </TableRow>;
                })}</TableBody>
              </Table>
            </div>;
          })}
        </CardContent>
      </Card>)}
    </div>
  </div>;
}
