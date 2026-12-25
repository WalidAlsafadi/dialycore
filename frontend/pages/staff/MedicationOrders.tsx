import { useEffect, useState } from "react";
import { Button } from "../../components/ui/button";
import { variantLabel, type Variant } from "./MedicationCatalog";
import { Confirmation } from "./clinical/common";
import {
  control, Field, formatInstant, grid, optional, optionalNumber, panel, staffName, TaskStatus, useTask, value,
  type PatientViewProps,
} from "./shared";

type Course = {
  orderId: string; drugNameSnapshot: string; brandNameSnapshot: string | null; strengthValueSnapshot: number;
  strengthUnitSnapshot: string; dosageFormSnapshot: string; prescribedDose: number; doseUnit: string;
  unitsPerDose: number | null; administrationRoute: string; frequency: string; numberOfDoses: number | null;
  quantity: number | null; datePrescribed: string; durationDays: number | null; courseStatus: string;
  discontinuationReason: string | null; discontinuedByUserId: string | null; discontinuedAt: string | null;
  notes: string | null; prescribedByUserId: string;
};
type Substitution = {
  substitutionId: string; originalOrderId: string; replacementOrderId: string; reason: string;
  authorizedByUserId: string; authorizedAt: string;
};

const courseStatusLabels: Record<string, string> = { PRESCRIBED: "Prescribed", DISCONTINUED: "Discontinued" };

function courseLabel(course: Course) {
  return `${course.drugNameSnapshot} ${course.prescribedDose} ${course.doseUnit} · ${course.frequency} · ${course.datePrescribed}`;
}

export function MedicationOrders({ api, staff, patient }: PatientViewProps) {
  const [courses, setCourses] = useState<Course[] | null>(null);
  const [variants, setVariants] = useState<Variant[] | null>(null);
  const [selectedId, setSelectedId] = useState("");
  const [substitutions, setSubstitutions] = useState<Substitution[]>([]);
  const [stopping, setStopping] = useState<{ orderId: string; reason: string } | null>(null);
  const task = useTask();
  const canPrescribe = staff.roles.includes("PHYSICIAN") && staff.permissions.includes("orders.issue");
  const selected = courses?.find(({ orderId }) => orderId === selectedId);

  async function load() {
    setCourses(await api.request<Course[]>(`/medication-orders?patientId=${patient.patientId}&limit=100`));
  }

  async function open(orderId: string) {
    setSelectedId(orderId);
    setSubstitutions([]);
    setSubstitutions(await api.request<Substitution[]>(`/medication-orders/${orderId}/substitutions`));
  }

  useEffect(() => { void task.run(load); }, []);

  return <>
    <TaskStatus task={task} />
    <section className={panel} aria-labelledby="medication-orders">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="medication-orders" className="text-2xl font-semibold leading-none tracking-tight">Medication orders</h2>
        <Button variant="outline" disabled={task.busy} onClick={() => void task.run(load)}>Reload</Button>
      </div>
      <p className="text-sm text-muted-foreground">Orders are what was prescribed. Administration is recorded on the treatment sheet.</p>
      {courses?.length === 0 && <p role="status" className="mt-3 text-sm">No medication orders for this patient.</p>}
      {!!courses?.length && <ul className="mt-3 divide-y">
        {courses.map((course) => <li key={course.orderId}>
          <Button variant="ghost" disabled={task.busy} aria-pressed={course.orderId === selectedId}
            className="h-auto min-h-10 whitespace-normal text-left" onClick={() => void task.run(() => open(course.orderId))}>
            {courseLabel(course)} · {courseStatusLabels[course.courseStatus] ?? course.courseStatus}
          </Button>
        </li>)}
      </ul>}
    </section>

    {selected && (
      <section key={selected.orderId} className={`${panel} grid gap-3`} aria-labelledby="medication-order-detail">
        <h2 id="medication-order-detail" className="text-2xl font-semibold leading-none tracking-tight">
          {selected.drugNameSnapshot}{selected.brandNameSnapshot ? ` (${selected.brandNameSnapshot})` : ""}
        </h2>
        <dl className={grid}>
          {([
            ["Status", courseStatusLabels[selected.courseStatus] ?? selected.courseStatus],
            ["Product strength", `${selected.strengthValueSnapshot} ${selected.strengthUnitSnapshot} ${selected.dosageFormSnapshot}`],
            ["Prescribed dose", `${selected.prescribedDose} ${selected.doseUnit}`],
            ["Units per dose", selected.unitsPerDose], ["Route", selected.administrationRoute],
            ["Frequency", selected.frequency], ["Number of doses", selected.numberOfDoses],
            ["Quantity", selected.quantity], ["Date prescribed", selected.datePrescribed],
            ["Duration (days)", selected.durationDays], ["Notes", selected.notes],
            ["Prescribed by", staffName(staff, selected.prescribedByUserId)],
          ] as const).map(([label, entry]) => <div key={label}>
            <dt className="text-xs text-muted-foreground">{label}</dt>
            <dd className="whitespace-pre-wrap text-sm">{entry ?? "Not specified"}</dd>
          </div>)}
        </dl>
        {selected.discontinuedAt && <p className="text-sm">
          Discontinued {formatInstant(selected.discontinuedAt)} by {staffName(staff, selected.discontinuedByUserId)}: {selected.discontinuationReason}
        </p>}
        {substitutions.map((link) => {
          const replacement = courses?.find(({ orderId }) => orderId === link.replacementOrderId);
          return <p key={link.substitutionId} className="text-sm">
            Substituted by {replacement ? courseLabel(replacement) : `order ${link.replacementOrderId.slice(0, 8)}`}
            {" "}({link.reason}), authorized {formatInstant(link.authorizedAt)} by {staffName(staff, link.authorizedByUserId)}.
          </p>;
        })}
        {canPrescribe && selected.courseStatus === "PRESCRIBED" && (
          <form className="flex flex-wrap items-end gap-3" onSubmit={(event) => {
            event.preventDefault();
            setStopping({ orderId: selected.orderId, reason: value(new FormData(event.currentTarget), "reason") });
          }}>
            <Field label="Discontinuation reason" name="reason" maxLength={500} required />
            <Button variant="outline" disabled={task.busy}>Discontinue order</Button>
            {stopping?.orderId === selected.orderId && <div className="w-full"><Confirmation busy={task.busy}
              message={`Discontinue ${courseLabel(selected)}? A discontinued course cannot be restarted.`}
              onCancel={() => setStopping(null)}
              onConfirm={() => void task.run(async () => {
                try {
                  await api.request(`/medication-orders/${stopping.orderId}/discontinue`, "POST", { reason: stopping.reason });
                } finally {
                  setStopping(null);
                  await load();
                }
              })} /></div>}
          </form>
        )}
        {canPrescribe && (courses?.length ?? 0) > 1 && (
          <form className="flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, async (data) => {
            await api.create(`/medication-orders/${selected.orderId}/substitutions`, {
              replacementOrderId: value(data, "replacementOrderId"), reason: value(data, "reason"),
            });
            await open(selected.orderId);
          })}>
            <div className="grid gap-1 text-sm font-medium">
              <label htmlFor="replacement-order">Replacement order</label>
              <select id="replacement-order" name="replacementOrderId" className={control} required>
                <option value="">Choose an existing order</option>
                {courses?.filter(({ orderId }) => orderId !== selected.orderId).map((course) =>
                  <option key={course.orderId} value={course.orderId}>{courseLabel(course)}</option>)}
              </select>
            </div>
            <Field label="Substitution reason" name="reason" maxLength={500} required />
            <Button variant="outline" disabled={task.busy}>Authorize substitution</Button>
            <p className="w-full text-xs text-muted-foreground">Recording a substitution does not stop or start either order.</p>
          </form>
        )}
      </section>
    )}

    {canPrescribe && <section className={`${panel} grid gap-3`} aria-labelledby="new-medication-order">
      <h2 id="new-medication-order" className="text-2xl font-semibold leading-none tracking-tight">Prescribe a medication</h2>
      <form className="flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, async (data) => {
        setVariants(await api.request<Variant[]>(`/medications/variants?search=${encodeURIComponent(value(data, "search"))}&limit=100`));
      })}>
        <Field label="Find an active variant" name="search" maxLength={160} />
        <Button variant="outline" disabled={task.busy}>Find variants</Button>
      </form>
      {variants?.length === 0 && <p role="status" className="text-sm">
        No active variant matched. It must be submitted and activated in the catalog before it can be prescribed.
      </p>}
      {!!variants?.length && <form className="grid gap-3" onSubmit={(event) => {
        const form = event.currentTarget;
        task.submit(event, async (data) => {
          const created = await api.create<Course>("/medication-orders", {
            patientId: patient.patientId, variantId: value(data, "variantId"),
            prescribedDose: Number(value(data, "prescribedDose")), doseUnit: value(data, "doseUnit"),
            unitsPerDose: optionalNumber(data, "unitsPerDose"), administrationRoute: value(data, "administrationRoute"),
            frequency: value(data, "frequency"), numberOfDoses: optionalNumber(data, "numberOfDoses"),
            quantity: optionalNumber(data, "quantity"), datePrescribed: value(data, "datePrescribed"),
            durationDays: optionalNumber(data, "durationDays"), notes: optional(data, "notes"),
          });
          form.reset();
          await load();
          await open(created.orderId);
        });
      }}>
        <div className={grid}>
          <div className="grid gap-1 text-sm font-medium">
            <label htmlFor="order-variant">Variant</label>
            <select id="order-variant" name="variantId" className={control} required>
              <option value="">Choose a variant</option>
              {variants.map((variant) => <option key={variant.variantId} value={variant.variantId}>{variantLabel(variant)}</option>)}
            </select>
          </div>
          <Field label="Prescribed dose" name="prescribedDose" type="number" min="0.000001" step="any" required />
          <Field label="Dose unit" name="doseUnit" maxLength={40} required />
          <Field label="Units per dose" name="unitsPerDose" type="number" min="0.000001" step="any" />
          <Field label="Administration route" name="administrationRoute" maxLength={80} required />
          <Field label="Frequency" name="frequency" maxLength={160} required />
          <Field label="Number of doses" name="numberOfDoses" type="number" min={1} />
          <Field label="Quantity" name="quantity" type="number" min="0.000001" step="any" />
          <Field label="Date prescribed" name="datePrescribed" type="date" required />
          <Field label="Duration (days)" name="durationDays" type="number" min={1} />
          <Field label="Order notes" name="notes" maxLength={4000} />
        </div>
        <Button className="justify-self-start" disabled={task.busy}>Prescribe</Button>
      </form>}
    </section>}
  </>;
}
