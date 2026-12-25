import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { periodPattern, RoomSelect, type Room } from "./Rooms";
import { periodLabel,
  control, Field, formatInstant, grid, optional, panel, staffName, TaskStatus, useTask, value,
  type PatientViewProps,
} from "./shared";

type AppointmentStatus = "SCHEDULED" | "ATTENDED" | "MISSED" | "CANCELLED" | "RESCHEDULED";
type Occurrence = {
  occurrenceId: string; slotId: string | null; roomId: string; appointmentDate: string; period: string;
  status: AppointmentStatus;
};
type Recurrence = {
  scheduleId: string; version: number; effectiveFrom: string; effectiveUntil: string | null; status: string;
};
type Slot = { slotId: string; roomId: string; dayOfWeek: number; period: string; plannedDurationHours: number };
type ScheduleView = { schedule: Recurrence; slots: Slot[] };
type ScheduleException = {
  exceptionId: string; replacementOccurrenceId: string | null; exceptionType: string; reason: string;
  recordedByUserId: string; recordedAt: string;
};

const statusLabels: Record<AppointmentStatus, string> = {
  SCHEDULED: "Scheduled", ATTENDED: "Attended", MISSED: "Missed", CANCELLED: "Cancelled", RESCHEDULED: "Rescheduled",
};
const statusStyles: Record<AppointmentStatus, string> = {
  SCHEDULED: "border-primary text-primary", ATTENDED: "border-green-700 text-green-700",
  MISSED: "border-destructive text-destructive", CANCELLED: "border-muted-foreground text-muted-foreground",
  RESCHEDULED: "border-amber-700 text-amber-700",
};
const exceptionLabels: Record<string, string> = {
  EXPLICIT_RESCHEDULE: "Rescheduled", CANCELLATION: "Cancelled", RECURRENCE_REVISION: "Recurring schedule changed",
};
const weekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];
const PAGE = 100;

/** Weekday of an ISO date, 1 = Monday, independent of the browser time zone. */
const weekday = (date: string) => ((new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7) + 1;

export function PatientSchedule({ api, staff, patient, rooms }: PatientViewProps & { rooms: Room[] }) {
  const [occurrences, setOccurrences] = useState<Occurrence[] | null>(null);
  const [more, setMore] = useState(false);
  const [versions, setVersions] = useState<Recurrence[] | null>(null);
  const [view, setView] = useState<ScheduleView | null>(null);
  const [selectedId, setSelectedId] = useState("");
  const [exceptions, setExceptions] = useState<ScheduleException[]>([]);
  const [slotKeys, setSlotKeys] = useState([0]);
  const task = useTask();
  const has = (permission: string) => staff.permissions.includes(permission);
  const current = versions?.find(({ effectiveUntil }) => effectiveUntil === null);
  const selected = occurrences?.find(({ occurrenceId }) => occurrenceId === selectedId);
  const roomName = (id: string) => rooms.find(({ roomId }) => roomId === id)?.roomName ?? `room ${id.slice(0, 8)}`;
  const describe = (entry: Occurrence) =>
    `${weekdays[weekday(entry.appointmentDate) - 1]} ${entry.appointmentDate} · ${periodLabel(entry.period)} · ${roomName(entry.roomId)}`;

  async function loadOccurrences(offset = 0) {
    const page = await api.request<Occurrence[]>(
      `/schedule-occurrences?patientId=${patient.patientId}&limit=${PAGE}&offset=${offset}`);
    setOccurrences((loaded) => offset ? [...loaded ?? [], ...page] : page);
    setMore(page.length === PAGE);
  }

  async function loadVersions() {
    const found = await api.request<Recurrence[]>(`/recurring-schedules?patientId=${patient.patientId}&limit=${PAGE}`);
    setVersions(found);
    const open = found.find(({ effectiveUntil }) => effectiveUntil === null);
    setView(open ? await api.request<ScheduleView>(`/recurring-schedules/${open.scheduleId}`) : null);
  }

  async function open(occurrenceId: string) {
    setSelectedId(occurrenceId);
    setExceptions([]);
    setExceptions(await api.request<ScheduleException[]>(`/schedule-exceptions?occurrenceId=${occurrenceId}`));
  }

  async function refresh() {
    await loadVersions();
    await loadOccurrences();
  }

  useEffect(() => { void task.run(refresh); }, []);

  return <>
    <TaskStatus task={task} />
    <section className={panel} aria-labelledby="recurring-heading">
      <h2 id="recurring-heading" className="text-2xl font-semibold leading-none tracking-tight">Recurring schedule</h2>
      {versions?.length === 0 && <p role="status" className="mt-2 text-sm">No recurring schedule is recorded.</p>}
      {!!versions?.length && <ul className="mt-2 divide-y">
        {versions.map((version) => <li key={version.scheduleId}>
          <Button variant="ghost" disabled={task.busy} aria-pressed={view?.schedule.scheduleId === version.scheduleId}
            className="h-auto min-h-10 whitespace-normal text-left" onClick={() => void task.run(async () => {
              setView(await api.request<ScheduleView>(`/recurring-schedules/${version.scheduleId}`));
            })}>
            Version {version.version} &middot; from {version.effectiveFrom}
            {version.effectiveUntil ? ` until ${version.effectiveUntil} (superseded)` : " (current)"}
          </Button>
        </li>)}
      </ul>}
      {view && <div className="mt-3">
        <h3 className="text-sm font-semibold">Weekly slots in version {view.schedule.version}</h3>
        <ul className="divide-y text-sm">
          {view.slots.map((slot) => <li key={slot.slotId} className="py-2">
            {weekdays[slot.dayOfWeek - 1]} &middot; {periodLabel(slot.period)} &middot; {roomName(slot.roomId)} &middot; {slot.plannedDurationHours} h planned
          </li>)}
        </ul>
        {has("scheduling.book") && (
          <form className="mt-3 flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, async (data) => {
            await api.create("/schedule-occurrences", {
              slotId: value(data, "slotId"), appointmentDate: value(data, "appointmentDate"),
            });
            await loadOccurrences();
          })}>
            <div className="grid gap-1 text-sm font-medium">
              <label htmlFor="slot-booking">Slot</label>
              <select id="slot-booking" name="slotId" className={control} required>
                {view.slots.map((slot) => <option key={slot.slotId} value={slot.slotId}>
                  {weekdays[slot.dayOfWeek - 1]} {periodLabel(slot.period)}
                </option>)}
              </select>
            </div>
            <Field label="Occurrence date" name="appointmentDate" type="date" required />
            <Button disabled={task.busy}>Create dated occurrence</Button>
            <p className="w-full text-xs text-muted-foreground">Occurrences are created one date at a time; none are generated automatically.</p>
          </form>
        )}
      </div>}
    </section>

    {has("scheduling.book") && rooms.length > 0 && (
      <form className={`${panel} grid gap-3`} onSubmit={(event) => task.submit(event, async (data) => {
        await api.create("/recurring-schedules", {
          patientId: patient.patientId, replacesScheduleId: current?.scheduleId ?? null,
          effectiveFrom: value(data, "effectiveFrom"), reason: optional(data, "reason"),
          slots: slotKeys.map((key) => ({
            roomId: value(data, `room-${key}`), dayOfWeek: Number(value(data, `day-${key}`)),
            period: value(data, `period-${key}`), plannedDurationHours: Number(value(data, `hours-${key}`)),
          })),
        });
        await refresh();
      })}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">{current ? "Replace the recurring schedule" : "Create recurring schedule"}</h2>
        {current && <p className="text-sm">
          Version {current.version} stays in history. Scheduled occurrences on or after the new start date are
          rescheduled or cancelled to match; past outcomes are not changed.
        </p>}
        <div className={grid}>
          <Field label="Effective from" name="effectiveFrom" type="date" required />
          {current && <Field label="Reason for replacement" name="reason" maxLength={500} required />}
        </div>
        {slotKeys.map((key, index) => <fieldset key={key} className="grid gap-3 rounded-lg border p-3 sm:grid-cols-4">
          <legend className="px-1 text-sm font-semibold">Slot {index + 1}</legend>
          <div className="grid gap-1 text-sm font-medium">
            <label htmlFor={`day-${key}`}>Weekday</label>
            <select id={`day-${key}`} name={`day-${key}`} className={control} required>
              {weekdays.map((day, number) => <option key={day} value={number + 1}>{day}</option>)}
            </select>
          </div>
          <RoomSelect id={`room-${key}`} name={`room-${key}`} rooms={rooms} />
          <Field label="Period code" name={`period-${key}`} pattern={periodPattern} maxLength={40} required />
          <Field label="Planned hours" name={`hours-${key}`} type="number" min="0.01" step="any" required />
          {slotKeys.length > 1 && <Button type="button" variant="ghost" size="sm" className="justify-self-start"
            onClick={() => setSlotKeys(slotKeys.filter((other) => other !== key))}>Remove slot {index + 1}</Button>}
        </fieldset>)}
        <div className="flex flex-wrap gap-3">
          <Button type="button" variant="outline" onClick={() => setSlotKeys([...slotKeys, Math.max(...slotKeys) + 1])}>
            Add weekday slot
          </Button>
          <Button disabled={task.busy}>{current ? "Save new version" : "Create schedule"}</Button>
        </div>
      </form>
    )}

    <section className={panel} aria-labelledby="appointments-heading">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="appointments-heading" className="text-2xl font-semibold leading-none tracking-tight">Appointment history</h2>
        <Button variant="outline" disabled={task.busy} onClick={() => void task.run(refresh)}>Reload</Button>
      </div>
      <p className="text-sm text-muted-foreground">Attendance is separate from treatment completion.</p>
      {occurrences?.length === 0 && <p role="status" className="mt-2 text-sm">No appointments are recorded.</p>}
      {!!occurrences?.length && <ul className="mt-2 divide-y">
        {occurrences.map((entry) => <li key={entry.occurrenceId}>
          <Button variant="ghost" disabled={task.busy} aria-pressed={entry.occurrenceId === selectedId}
            className="h-auto min-h-10 w-full justify-start gap-3 whitespace-normal text-left"
            onClick={() => void task.run(() => open(entry.occurrenceId))}>
            <span className={`shrink-0 rounded-full border px-2 py-0.5 text-xs ${statusStyles[entry.status]}`}>
              {statusLabels[entry.status]}
            </span>
            <span>{describe(entry)}{entry.slotId ? "" : " · one-off"}</span>
          </Button>
        </li>)}
      </ul>}
      {more && <Button variant="outline" disabled={task.busy} className="mt-2"
        onClick={() => void task.run(() => loadOccurrences(occurrences?.length ?? 0))}>Load later appointments</Button>}
    </section>

    {selected && (
      <section key={selected.occurrenceId} className={`${panel} grid gap-3`} aria-labelledby="appointment-detail">
        <h2 id="appointment-detail" className="text-2xl font-semibold leading-none tracking-tight">
          {statusLabels[selected.status]}: {describe(selected)}
        </h2>
        {exceptions.map((record) => {
          const replacement = occurrences?.find(({ occurrenceId }) => occurrenceId === record.replacementOccurrenceId);
          return <p key={record.exceptionId} className="text-sm">
            {exceptionLabels[record.exceptionType] ?? record.exceptionType}: {record.reason}. Recorded {formatInstant(record.recordedAt)} by {staffName(staff, record.recordedByUserId)}.
            {record.replacementOccurrenceId && ` Replacement: ${replacement ? describe(replacement) : record.replacementOccurrenceId.slice(0, 8)}.`}
          </p>;
        })}
        {selected.status === "SCHEDULED" && has("scheduling.outcomes") && <p className="text-sm text-muted-foreground">
          If a treatment sheet is linked to this appointment, starting the treatment records attendance by itself.
          Do not record Attended here for it.
        </p>}
        {selected.status === "SCHEDULED" && has("scheduling.outcomes") && (
          <form className="flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, async (data) => {
            try {
              await api.create(`/schedule-occurrences/${selected.occurrenceId}/status`, {
                status: value(data, "status"), reason: optional(data, "reason"),
              }, "PATCH");
            } finally {
              // A linked treatment start may have recorded attendance in the meantime.
              await loadOccurrences();
              await open(selected.occurrenceId);
            }
          })}>
            <div className="grid gap-1 text-sm font-medium">
              <label htmlFor="appointment-outcome">Outcome</label>
              <select id="appointment-outcome" name="status" className={control} required defaultValue="">
                <option value="" disabled>Choose an outcome</option>
                <option value="ATTENDED">Attended</option><option value="MISSED">Missed</option>
                <option value="CANCELLED">Cancelled</option>
              </select>
            </div>
            <Field label="Reason (required to cancel)" name="reason" maxLength={500} />
            <Button disabled={task.busy}>Record outcome</Button>
          </form>
        )}
        {(selected.status === "SCHEDULED" || selected.status === "MISSED") && exceptions.length === 0 &&
          has("scheduling.book") && rooms.length > 0 && (
          <form className="grid gap-3" onSubmit={(event) => task.submit(event, async (data) => {
            await api.create("/schedule-exceptions", {
              occurrenceId: selected.occurrenceId, roomId: value(data, "roomId"),
              appointmentDate: value(data, "appointmentDate"), period: value(data, "period"),
              reason: value(data, "reason"),
            });
            await loadOccurrences();
            await open(selected.occurrenceId);
          })}>
            <h3 className="text-sm font-semibold">Reschedule explicitly</h3>
            {selected.status === "MISSED" && <p className="text-sm">
              This appointment stays Missed. A linked replacement appointment is added.
            </p>}
            <div className={grid}>
              <RoomSelect id="reschedule-room" rooms={rooms} />
              <Field label="New date" name="appointmentDate" type="date" required />
              <Field label="New period code" name="period" pattern={periodPattern} maxLength={40} required />
              <Field label="Reason for rescheduling" name="reason" maxLength={500} required />
            </div>
            <Button className="justify-self-start" variant="outline" disabled={task.busy}>Reschedule appointment</Button>
          </form>
        )}
      </section>
    )}

    {has("scheduling.book") && rooms.length > 0 && (
      <form className={`${panel} grid gap-3`} onSubmit={(event) => task.submit(event, async (data) => {
        await api.create("/schedule-occurrences", {
          patientId: patient.patientId, roomId: value(data, "roomId"),
          appointmentDate: value(data, "appointmentDate"), period: value(data, "period"),
        });
        await loadOccurrences();
      })}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Book a one-off appointment</h2>
        <div className={grid}>
          <RoomSelect id="adhoc-room" rooms={rooms} />
          <Field label="Appointment date" name="appointmentDate" type="date" required />
          <Field label="Appointment period code" name="period" pattern={periodPattern} maxLength={40} required />
        </div>
        <Button className="justify-self-start" disabled={task.busy}>Book appointment</Button>
      </form>
    )}
  </>;
}
