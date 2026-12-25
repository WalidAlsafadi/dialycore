import { useState, type ReactNode } from "react";
import { Button } from "../../../components/ui/button";
import { Textarea } from "../../../components/ui/textarea";
import type { StaffApi } from "../../../services/staffApi";
import { panel, TaskStatus, useTask } from "../shared";

const PAGE = 100;

/** A patient list read page by page. `items` stays null until the first page arrives. */
export function usePaged<T>(api: StaffApi, path: string) {
  const [items, setItems] = useState<T[] | null>(null);
  const [more, setMore] = useState(false);
  const task = useTask();

  async function load(offset = 0) {
    const page = await api.request<T[]>(`${path}${path.includes("?") ? "&" : "?"}limit=${PAGE}&offset=${offset}`);
    setItems((current) => offset ? [...current ?? [], ...page] : page);
    setMore(page.length === PAGE);
  }

  return { items, more, load, task, loadMore: () => void task.run(() => load(items?.length ?? 0)) };
}

export function Card({ title, note, children }: { title: string; note?: ReactNode; children: ReactNode }) {
  return (
    <section className={`${panel} grid gap-3`} aria-label={title}>
      <div>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">{title}</h2>
        {note && <p className="text-sm text-muted-foreground">{note}</p>}
      </div>
      {children}
    </section>
  );
}

/** Loading, error, empty and "load more" states shared by the clinical histories. */
export function Records<T>({ list, empty, children }: {
  list: ReturnType<typeof usePaged<T>>; empty: string; children: (items: T[]) => ReactNode;
}) {
  return <>
    <TaskStatus task={list.task} />
    {list.items?.length === 0 && <p role="status" className="text-sm">{empty}</p>}
    {!!list.items?.length && children(list.items)}
    {list.more && <Button variant="outline" size="sm" className="justify-self-start" disabled={list.task.busy}
      onClick={list.loadMore}>Load more</Button>}
  </>;
}

/** Keeps a form folded away until it is needed. */
export function Disclosure({ label, children }: { label: string; children: ReactNode }) {
  return (
    <details className="rounded-lg border p-3">
      <summary className="cursor-pointer text-sm font-semibold">{label}</summary>
      <div className="mt-3">{children}</div>
    </details>
  );
}

export function TextArea({ label, name, required, maxLength }: {
  label: string; name: string; required?: boolean; maxLength: number;
}) {
  return <label className="grid gap-1 text-sm font-medium">{label}
    <Textarea name={name} required={required} maxLength={maxLength} />
  </label>;
}

export function Confirmation({ message, busy, onConfirm, onCancel }: {
  message: ReactNode; busy: boolean; onConfirm: () => void; onCancel: () => void;
}) {
  return (
    <div role="alertdialog" aria-label="Confirm change" className="grid gap-2 rounded-lg border border-primary p-3 text-sm">
      <p>{message}</p>
      <div className="flex flex-wrap gap-3">
        <Button type="button" size="sm" disabled={busy} onClick={onConfirm}>Confirm</Button>
        <Button type="button" size="sm" variant="outline" disabled={busy} onClick={onCancel}>Cancel</Button>
      </div>
    </div>
  );
}

export const today = () => new Date().toLocaleDateString("en-CA");
