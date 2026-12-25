import { periodLabel } from "./shared";
import { useEffect, useState } from "react";
import type { Room } from "./Rooms";
import type { PatientViewProps } from "./shared";

type Recurrence = { scheduleId: string; effectiveUntil: string | null };
type Slot = { slotId: string; roomId: string; dayOfWeek: number; period: string };

const days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
// The original colours for periods 1 to 3; other period codes stay neutral.
const colours: Record<string, string> = {
  "1": "bg-blue-100 text-blue-800 border-blue-200", "2": "bg-emerald-100 text-emerald-800 border-emerald-200",
  "3": "bg-amber-100 text-amber-800 border-amber-200",
};

/** The original header's day, period and room pills, from the patient's open recurring schedule. */
export function SchedulePills({ api, staff, patient }: PatientViewProps) {
  const [slots, setSlots] = useState<Slot[]>([]);
  const [rooms, setRooms] = useState<Room[]>([]);

  useEffect(() => {
    if (!staff.permissions.includes("scheduling.read")) return;
    let current = true;
    void (async () => {
      const versions = await api.request<Recurrence[]>(`/recurring-schedules?patientId=${patient.patientId}&limit=100`);
      const open = versions.find(({ effectiveUntil }) => effectiveUntil === null);
      if (!open) return;
      const view = await api.request<{ slots: Slot[] }>(`/recurring-schedules/${open.scheduleId}`);
      const known = await api.request<Room[]>("/schedule-rooms?limit=100");
      if (current) { setSlots(view.slots); setRooms(known); }
    })().catch(() => {}); // Without an answer the header shows no schedule; the Schedule tab reports why.
    return () => { current = false; };
  }, []);

  if (!slots.length) return null;
  const ordered = [...slots].sort((a, b) => a.dayOfWeek - b.dayOfWeek);
  const periods = [...new Set(ordered.map(({ period }) => period))];
  const roomNames = [...new Set(ordered.map(({ roomId }) => rooms.find((room) => room.roomId === roomId)?.roomName))];
  const pill = (period: string) => `inline-flex items-center px-2 py-0.5 rounded-full text-xs font-semibold border ${
    colours[period] ?? "bg-muted text-foreground border-border"}`;

  return (
    <div className="flex flex-wrap items-center gap-1.5 mt-2" aria-label="Recurring schedule">
      {ordered.map((slot) => <span key={slot.slotId} className={pill(slot.period)}>{days[slot.dayOfWeek - 1]}</span>)}
      {periods.map((period) => <span key={period} className={pill(period)}>{periodLabel(period)}</span>)}
      {roomNames.map((name) => name && <span key={name}
        className="inline-flex items-center px-2 py-0.5 rounded text-xs font-medium bg-muted text-foreground border border-border">
        {name}</span>)}
    </div>
  );
}
