import { useState } from "react";
import { Button } from "../../components/ui/button";
import { periodLabel,
  control, Field, formatInstant, grid, panel, staffName, TaskStatus, useTask, value, type StaffSectionProps,
} from "./shared";

export type Room = { roomId: string; roomName: string; machineCapacity: number; isActive: boolean };
type CapacityOverride = {
  overrideId: string; effectiveDate: string; period: string; availableMachines: number; reason: string;
  createdByUserId: string; createdAt: string; capacityConflict: boolean;
};

export const periodPattern = "[A-Za-z0-9][A-Za-z0-9_\\-]{0,39}";

export function Rooms({ api, staff, rooms, reload }: Pick<StaffSectionProps, "api" | "staff"> & {
  rooms: Room[] | null; reload: () => Promise<void>;
}) {
  const [overrides, setOverrides] = useState<{ title: string; entries: CapacityOverride[] } | null>(null);
  const task = useTask();
  const canManage = staff.permissions.includes("scheduling.resources");

  async function showOverrides(roomId: string, date: string) {
    const entries = await api.request<CapacityOverride[]>(`/schedule-rooms/${roomId}/capacity-overrides?date=${date}`);
    const name = rooms?.find((room) => room.roomId === roomId)?.roomName ?? "room";
    setOverrides({ title: `${name} on ${date}`, entries });
  }

  return <>
    <section className={panel} aria-labelledby="rooms-heading">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="rooms-heading" className="text-2xl font-semibold leading-none tracking-tight">Rooms and machine capacity</h2>
        <Button variant="outline" disabled={task.busy} onClick={() => void task.run(reload)}>Reload rooms</Button>
      </div>
      <TaskStatus task={task} />
      {rooms?.length === 0 && <p role="status" className="mt-3 text-sm">No rooms are recorded.</p>}
      {!!rooms?.length && <ul className="mt-3 divide-y">
        {rooms.map((room) => <li key={room.roomId} className="py-2 text-sm">
          {room.roomName} &middot; {room.machineCapacity} machines{room.isActive ? "" : " · Inactive"}
        </li>)}
      </ul>}
      {!!rooms?.length && (
        <form className="mt-4 flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, (data) =>
          showOverrides(value(data, "roomId"), value(data, "date")))}>
          <RoomSelect id="override-lookup-room" rooms={rooms} />
          <Field label="Date" name="date" type="date" required />
          <Button variant="outline" disabled={task.busy}>Show capacity changes</Button>
        </form>
      )}
      {overrides && <div className="mt-3 text-sm">
        <h3 className="font-semibold">Capacity changes: {overrides.title}</h3>
        {overrides.entries.length === 0 && <p>None recorded; the room's machine count applies.</p>}
        <ul className="divide-y">
          {overrides.entries.map((entry) => <li key={entry.overrideId} className="py-2">
            {periodLabel(entry.period)}: {entry.availableMachines} available &middot; {entry.reason} &middot; {formatInstant(entry.createdAt)} by {staffName(staff, entry.createdByUserId)}
            {entry.capacityConflict && <strong className="block text-destructive">
              Existing bookings exceed this capacity. None were cancelled.
            </strong>}
          </li>)}
        </ul>
      </div>}
    </section>

    {canManage && <>
      <form className={`${panel} grid gap-3`} onSubmit={(event) => {
        const form = event.currentTarget;
        task.submit(event, async (data) => {
          await api.create("/schedule-rooms", {
            roomName: value(data, "roomName"), machineCapacity: Number(value(data, "machineCapacity")),
          });
          form.reset();
          await reload();
        });
      }}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Add room</h2>
        <div className={grid}>
          <Field label="Room name" name="roomName" maxLength={120} required />
          <Field label="Machine capacity" name="machineCapacity" type="number" min={1} required />
        </div>
        <Button className="justify-self-start" disabled={task.busy}>Add room</Button>
      </form>
      {!!rooms?.length && <form className={`${panel} grid gap-3`} onSubmit={(event) => task.submit(event, async (data) => {
        const roomId = value(data, "roomId");
        const date = value(data, "effectiveDate");
        await api.create(`/schedule-rooms/${roomId}/capacity-overrides`, {
          effectiveDate: date, period: value(data, "period"),
          availableMachines: Number(value(data, "availableMachines")), reason: value(data, "reason"),
        });
        await showOverrides(roomId, date);
      })}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Change capacity for one date and period</h2>
        <div className={grid}>
          <RoomSelect id="override-room" rooms={rooms} />
          <Field label="Effective date" name="effectiveDate" type="date" required />
          <Field label="Period code" name="period" pattern={periodPattern} maxLength={40} required />
          <Field label="Available machines" name="availableMachines" type="number" min={0} required />
          <Field label="Reason for change" name="reason" maxLength={500} required />
        </div>
        <Button className="justify-self-start" disabled={task.busy}>Record capacity change</Button>
      </form>}
    </>}
  </>;
}

export function RoomSelect({ id, rooms, name = "roomId", required = true }: {
  id: string; rooms: Room[]; name?: string; required?: boolean; key?: string;
}) {
  return (
    <div className="grid gap-1 text-sm font-medium">
      <label htmlFor={id}>Room</label>
      <select id={id} name={name} className={control} required={required}>
        <option value="">Choose a room</option>
        {rooms.filter(({ isActive }) => isActive).map((room) =>
          <option key={room.roomId} value={room.roomId}>{room.roomName} ({room.machineCapacity})</option>)}
      </select>
    </div>
  );
}
