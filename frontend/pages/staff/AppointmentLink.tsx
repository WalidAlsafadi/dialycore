import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { StaffApiError, type StaffApi, type Staff } from "../../services/staffApi";
import { Card, Confirmation } from "./clinical/common";
import { periodLabel, control, formatInstant, TaskStatus, useTask, value } from "./shared";
import type { Sheet } from "./TreatmentSheetEditor";

type Occurrence = { occurrenceId: string; appointmentDate: string; period: string; status: string; roomId: string };
type Delivery = { status: string; reason: string | null; attempts: number; updatedAt: string };

const appointmentLabels: Record<string, string> = {
  SCHEDULED: "Scheduled", ATTENDED: "Attended", MISSED: "Missed", CANCELLED: "Cancelled", RESCHEDULED: "Rescheduled",
};
const deliveryLabels: Record<string, { title: string; meaning: string; style: string }> = {
  PENDING: {
    title: "Pending", style: "border-amber-700 text-amber-700",
    meaning: "Scheduling has not confirmed attendance yet. Delivery is retried automatically.",
  },
  DELIVERED: {
    title: "Delivered", style: "border-green-700 text-green-700",
    meaning: "Scheduling confirmed attendance for this appointment.",
  },
  CONFLICT: {
    title: "Conflict", style: "border-destructive text-destructive",
    meaning: "Scheduling refused the confirmation; the appointment was not changed. Review it under Scheduling.",
  },
  FAILED: {
    title: "Failed", style: "border-destructive text-destructive",
    meaning: "Delivery stopped after its retries and will not be attempted again from this application.",
  },
};
const POLL_MS = 5000;
const POLLS = 12;

export function AppointmentLink({ api, staff, sheet, busy, onLink }: {
  api: StaffApi; staff: Staff; sheet: Sheet; busy: boolean; onLink: (occurrenceId: string) => Promise<void>;
}) {
  const [linked, setLinked] = useState<Occurrence | null>(null);
  const [delivery, setDelivery] = useState<Delivery | null | undefined>(undefined);
  const [choices, setChoices] = useState<Occurrence[] | null>(null);
  const [rooms, setRooms] = useState<Record<string, string>>({});
  const [chosen, setChosen] = useState("");
  const [polls, setPolls] = useState(0);
  const task = useTask();
  const has = (permission: string) => staff.permissions.includes(permission);
  const linkedId = sheet.scheduleOccurrenceId;
  const canSee = has("scheduling.read");
  const canLink = !linkedId && sheet.state === "DRAFT" && !sheet.signedAt && has("treatment.write") && canSee;
  const started = sheet.state !== "DRAFT";

  const describe = (entry: Occurrence) =>
    `${entry.appointmentDate} · ${periodLabel(entry.period)} · ${rooms[entry.roomId] ?? `room ${entry.roomId.slice(0, 8)}`}`;

  async function refresh() {
    // Delivery first: if it is delivered, the appointment read afterwards already shows the result.
    if (linkedId && started) {
      try {
        setDelivery(await api.request<Delivery>(`/treatment-sheets/${sheet.sessionId}/attendance-delivery`));
      } catch (problem) {
        if (!(problem instanceof StaffApiError) || problem.status !== 404) throw problem;
        setDelivery(null);
      }
    }
    if (!canSee) return;
    if (linkedId) setLinked(await api.request<Occurrence>(`/schedule-occurrences/${linkedId}`));
  }

  async function load() {
    if (canSee && (linkedId || canLink)) {
      const found = await api.request<{ roomId: string; roomName: string }[]>("/schedule-rooms?limit=100");
      setRooms(Object.fromEntries(found.map((room) => [room.roomId, room.roomName])));
    }
    if (canLink) {
      const all: Occurrence[] = [];
      for (let offset = 0; offset === all.length && offset < 1000; offset += 100) {
        all.push(...await api.request<Occurrence[]>(
          `/schedule-occurrences?patientId=${sheet.patientId}&limit=100&offset=${offset}`));
      }
      setChoices(all.filter(({ status }) => status === "SCHEDULED"));
    }
    await refresh();
  }

  useEffect(() => { void task.run(load); }, [linkedId, sheet.state]);

  useEffect(() => {
    if (delivery?.status !== "PENDING" || polls >= POLLS) return;
    const timer = setTimeout(() => void refresh().catch(() => {}).finally(() => setPolls((count) => count + 1)), POLL_MS);
    return () => clearTimeout(timer);
  }, [delivery?.status, polls]);

  // A treatment without an appointment needs no panel once it can no longer be linked.
  if (!linkedId && !canLink) return null;

  return (
    <Card title="Appointment and attendance">
      <TaskStatus task={task} />
      {linkedId ? <>
        <dl className="grid gap-2 text-sm sm:grid-cols-3">
          <div><dt className="text-muted-foreground">Linked appointment</dt>
            <dd>{linked ? describe(linked) : canSee ? "Loading…" : "Linked (details need scheduling access)"}</dd></div>
          <div><dt className="text-muted-foreground">Appointment status</dt>
            <dd>{linked ? appointmentLabels[linked.status] ?? linked.status : "Not available"}</dd></div>
          <div><dt className="text-muted-foreground">Treatment status</dt>
            <dd>{sheet.signedAt ? "Signed" : sheet.state.replaceAll("_", " ").toLowerCase()}</dd></div>
        </dl>
        {!started && linked && linked.status !== "SCHEDULED" && <p role="alert" className="text-sm text-destructive">
          This appointment is no longer scheduled, so this sheet cannot be started against it, and the link cannot be
          changed. Create a new treatment sheet.
        </p>}
        {!started && linked?.status === "SCHEDULED" && <p className="text-sm">Attendance is recorded automatically when the treatment starts.</p>}
        {started && delivery === null && <p role="status" className="text-sm">No attendance delivery is recorded.</p>}
        {started && delivery && <div role="status"
          className={`rounded-lg border p-3 text-sm ${deliveryLabels[delivery.status]?.style ?? ""}`}>
          <p><strong>Attendance delivery: {deliveryLabels[delivery.status]?.title ?? delivery.status}.</strong>{" "}
            {deliveryLabels[delivery.status]?.meaning}</p>
          <p>Attempts: {delivery.attempts} · last change {formatInstant(delivery.updatedAt)}
            {delivery.reason && ` · reason: ${delivery.reason}`}</p>
        </div>}
        <Button variant="outline" size="sm" className="justify-self-start" disabled={task.busy}
          onClick={() => { setPolls(0); void task.run(refresh); }}>Check again</Button>
      </> : <>
        {choices?.length === 0 && <p role="status" className="text-sm">This patient has no scheduled appointment to link.</p>}
        {!!choices?.length && <form className="flex flex-wrap items-end gap-3" onSubmit={(event) => {
          event.preventDefault();
          setChosen(value(new FormData(event.currentTarget), "occurrenceId"));
        }}>
          <label className="grid gap-1 text-sm font-medium">Scheduled appointment
            <select name="occurrenceId" className={control} required defaultValue="" onChange={() => setChosen("")}>
              <option value="" disabled>Choose an appointment</option>
              {choices.map((entry) => <option key={entry.occurrenceId} value={entry.occurrenceId}>{describe(entry)}</option>)}
            </select>
          </label>
          <Button variant="outline" disabled={busy || task.busy}>Link appointment</Button>
          <p className="w-full text-xs text-muted-foreground">
            Link before starting the treatment. Save other changes to the sheet first. A linked treatment also needs an
            acknowledged prescription version to start.
          </p>
        </form>}
        {chosen && <Confirmation busy={busy} onCancel={() => setChosen("")}
          message={`Link ${describe(choices!.find(({ occurrenceId }) => occurrenceId === chosen)!)} to this sheet? The link cannot be changed afterwards.`}
          onConfirm={() => { setChosen(""); void onLink(chosen); }} />}
      </>}
    </Card>
  );
}
