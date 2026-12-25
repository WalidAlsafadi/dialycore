import { useState } from "react";
import { Button } from "../../components/ui/button";
import { control, Field, grid, optional, panel, TaskStatus, useTask, value, type StaffSectionProps } from "./shared";

export type Medication = { medicationId: string; genericName: string; description: string | null; active: boolean };
export type Variant = {
  variantId: string; medicationId: string; genericName: string; brandName: string | null;
  strengthValue: number; strengthUnit: string; dosageForm: string; active: boolean;
};

export function variantLabel(variant: Variant) {
  const brand = variant.brandName ? ` (${variant.brandName})` : "";
  return `${variant.genericName}${brand} ${variant.strengthValue} ${variant.strengthUnit} ${variant.dosageForm}`;
}

export function MedicationCatalog({ api, staff }: Pick<StaffSectionProps, "api" | "staff">) {
  const [medications, setMedications] = useState<Medication[] | null>(null);
  const [variants, setVariants] = useState<Variant[]>([]);
  const [query, setQuery] = useState({ search: "", includeInactive: false });
  const task = useTask();
  const canSubmit = staff.permissions.includes("orders.catalog.submit");
  const canApprove = staff.permissions.includes("orders.catalog.approve");

  async function load(search: string, includeInactive: boolean) {
    const parameters = `search=${encodeURIComponent(search)}&includeInactive=${includeInactive}&limit=100`;
    setMedications(await api.request<Medication[]>(`/medications?${parameters}`));
    setVariants(await api.request<Variant[]>(`/medications/variants?${parameters}`));
    setQuery({ search, includeInactive });
  }

  function activate(path: string, active: boolean) {
    void task.run(async () => {
      await api.request(path, "POST", { active });
      await load(query.search, query.includeInactive);
    });
  }

  return <>
    <section className={panel} aria-labelledby="catalog-heading">
      <h2 id="catalog-heading" className="text-2xl font-semibold leading-none tracking-tight">Medication catalog</h2>
      <form className="mt-3 flex flex-wrap items-end gap-3" onSubmit={(event) => task.submit(event, (data) =>
        load(value(data, "search"), data.get("includeInactive") === "on"))}>
        <Field label="Search catalog" name="search" maxLength={160} />
        {(canSubmit || canApprove) && <label className="flex items-center gap-2 pb-3 text-sm">
          <input type="checkbox" name="includeInactive" /> Include entries awaiting activation
        </label>}
        <Button disabled={task.busy}>Search catalog</Button>
      </form>
      <TaskStatus task={task} />
      {medications?.length === 0 && variants.length === 0 && <p role="status" className="mt-3 text-sm">No catalog entries matched.</p>}
      {!!medications?.length && <>
        <h3 className="mt-4 text-sm font-semibold">Medications</h3>
        <ul className="divide-y">
          {medications.map((medication) => <li key={medication.medicationId} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
            <span>{medication.genericName}{medication.active ? "" : " · Inactive"}
              {medication.description && <span className="text-muted-foreground"> — {medication.description}</span>}
            </span>
            {canApprove && <Button size="sm" variant="outline" disabled={task.busy}
              onClick={() => activate(`/medications/${medication.medicationId}/activation`, !medication.active)}>
              {medication.active ? "Deactivate" : "Activate"}
            </Button>}
          </li>)}
        </ul>
      </>}
      {!!variants.length && <>
        <h3 className="mt-4 text-sm font-semibold">Variants (product strength, not a prescribed dose)</h3>
        <ul className="divide-y">
          {variants.map((variant) => <li key={variant.variantId} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
            <span>{variantLabel(variant)}{variant.active ? "" : " · Inactive"}</span>
            {canApprove && <Button size="sm" variant="outline" disabled={task.busy}
              onClick={() => activate(`/medications/variants/${variant.variantId}/activation`, !variant.active)}>
              {variant.active ? "Deactivate" : "Activate"}
            </Button>}
          </li>)}
        </ul>
      </>}
    </section>

    {canSubmit && <>
      <form className={`${panel} grid gap-3`} onSubmit={(event) => {
        const form = event.currentTarget;
        task.submit(event, async (data) => {
          const created = await api.create<Medication>("/medications", {
            genericName: value(data, "genericName"), description: optional(data, "description"),
          });
          form.reset();
          await load(created.genericName, true);
        });
      }}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Submit a medication</h2>
        <div className={grid}>
          <Field label="Generic name" name="genericName" maxLength={160} required />
          <Field label="Description" name="description" maxLength={1000} />
        </div>
        <Button className="justify-self-start" disabled={task.busy}>Submit medication</Button>
      </form>
      <form className={`${panel} grid gap-3`} onSubmit={(event) => {
        const form = event.currentTarget;
        task.submit(event, async (data) => {
          const created = await api.create<Variant>(`/medications/${value(data, "medicationId")}/variants`, {
            brandName: optional(data, "brandName"), strengthValue: Number(value(data, "strengthValue")),
            strengthUnit: value(data, "strengthUnit"), dosageForm: value(data, "dosageForm"),
          });
          form.reset();
          await load(created.genericName, true);
        });
      }}>
        <h2 className="text-2xl font-semibold leading-none tracking-tight">Submit a variant</h2>
        <div className={grid}>
          <div className="grid gap-1 text-sm font-medium">
            <label htmlFor="variant-medication">Medication (search the catalog first)</label>
            <select id="variant-medication" name="medicationId" className={control} required>
              <option value="">Choose a medication</option>
              {medications?.map((medication) => <option key={medication.medicationId} value={medication.medicationId}>
                {medication.genericName}{medication.active ? "" : " (inactive)"}
              </option>)}
            </select>
          </div>
          <Field label="Brand name" name="brandName" maxLength={160} />
          <Field label="Strength value" name="strengthValue" type="number" min="0.000001" step="any" required />
          <Field label="Strength unit" name="strengthUnit" maxLength={40} required />
          <Field label="Dosage form" name="dosageForm" maxLength={80} required />
        </div>
        <Button className="justify-self-start" disabled={task.busy}>Submit variant</Button>
      </form>
    </>}
  </>;
}
