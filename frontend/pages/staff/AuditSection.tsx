import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { Card } from "./clinical/common";
import { PageHeader, Field, formatInstant, staffName, TaskStatus, useTask, value, type StaffSectionProps } from "./shared";

type Entry = {
  eventId: string; sourceService: string; category: string; action: string; outcome: string;
  actorUserId: string | null; actorName: string | null; patientId: string | null; entityType: string; occurredAt: string;
};
type Page = { events: Entry[]; more: boolean };

const PAGE = 50;

export default function AuditSection({ api, staff }: StaffSectionProps) {
  const [events, setEvents] = useState<Entry[] | null>(null);
  const [more, setMore] = useState(false);
  const [filter, setFilter] = useState("");
  const task = useTask();

  async function load(query: string, offset = 0) {
    const page = await api.request<Page>(`/audit/events?limit=${PAGE}&offset=${offset}${query}`);
    setEvents((current) => offset ? [...current ?? [], ...page.events] : page.events);
    setMore(page.more);
    setFilter(query);
  }

  useEffect(() => { void task.run(() => load("")); }, []);

  return <>
    <PageHeader title="Audit history" subtitle="Who did what, and when." />
    <TaskStatus task={task} />
    <Card title="Central audit events"
      note="Covers treatment changes and sensitive treatment reads, reports, and searches of this history. Other services keep their own local records. Each search is itself recorded.">
      <form className="grid gap-3 sm:grid-cols-3" onSubmit={(event) => task.submit(event, (data) => {
        const query = new URLSearchParams();
        for (const name of ["action", "patientId"]) if (value(data, name)) query.set(name, value(data, name));
        return load(query.size ? `&${query}` : "");
      })}>
        <Field label="Action (for example SHEET_SIGNED)" name="action" pattern="[A-Z_]{1,80}" />
        <Field label="Patient reference" name="patientId" pattern="[0-9a-fA-F-]{36}" />
        <Button className="self-end justify-self-start" disabled={task.busy}>Search history</Button>
      </form>
      {events?.length === 0 && <p role="status" className="text-sm">No events match.</p>}
      {!!events?.length && <div className="overflow-x-auto">
        <table className="w-full text-left text-sm">
          <thead><tr className="border-b">{["When", "Action", "Source", "Staff", "Patient", "Outcome"].map((name) =>
            <th key={name} scope="col" className="h-10 sm:h-12 px-2 sm:px-4 text-left align-middle font-medium text-muted-foreground text-xs sm:text-sm">{name}</th>)}</tr></thead>
          <tbody>{events.map((entry) => <tr key={entry.eventId} className="border-b transition-colors hover:bg-muted/50">
            <td className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{formatInstant(entry.occurredAt)}</td>
            <td className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{entry.action}</td>
            <td className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{entry.sourceService}</td>
            <td className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{entry.actorName ?? staffName(staff, entry.actorUserId)}</td>
            <td className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{entry.patientId?.slice(0, 8) ?? "\u2014"}</td>
            <td className="p-2 sm:p-4 align-middle text-xs sm:text-sm">{entry.outcome}</td>
          </tr>)}</tbody>
        </table>
      </div>}
      {more && <Button variant="outline" size="sm" className="justify-self-start" disabled={task.busy}
        onClick={() => void task.run(() => load(filter, events?.length ?? 0))}>Load older events</Button>}
    </Card>
  </>;
}
