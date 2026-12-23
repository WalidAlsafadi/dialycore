import { useEffect, useState } from "react";
import { Button } from "../../../components/ui/button";
import { StaffApiError } from "../../../services/staffApi";
import { Field, formatInstant, grid, staffName, TaskStatus, useTask, value, type PatientViewProps } from "../shared";
import { Card, Disclosure } from "./common";

type Contact = {
  contactName: string; relationship: string; phoneNumber: string; updatedByUserId: string; updatedAt: string;
};

export function EmergencyContact({ api, staff, patient }: PatientViewProps) {
  const path = `/patients/${patient.patientId}/emergency-contact`;
  // undefined: not loaded; null: the patient has none.
  const [contact, setContact] = useState<Contact | null | undefined>(undefined);
  const task = useTask();
  const canWrite = staff.permissions.includes("patient.clinical.write");

  async function load() {
    try {
      setContact(await api.request<Contact>(path));
    } catch (problem) {
      if (!(problem instanceof StaffApiError) || problem.status !== 404) throw problem;
      setContact(null);
    }
  }

  useEffect(() => { void task.run(load); }, []);

  return (
    <Card title="Emergency contact">
      <TaskStatus task={task} />
      {contact === null && <p role="status" className="text-sm">No emergency contact is recorded.</p>}
      {contact && <div className="text-sm">
        <p className="font-medium">{contact.contactName} &middot; {contact.relationship}</p>
        <p>{contact.phoneNumber}</p>
        <p className="text-muted-foreground">Last saved {formatInstant(contact.updatedAt)} by {staffName(staff, contact.updatedByUserId)}</p>
      </div>}
      {canWrite && contact !== undefined && <Disclosure label={contact ? "Edit contact" : "Add contact"}>
        <form key={contact?.updatedAt ?? "new"} className="grid gap-3" onSubmit={(event) => task.submit(event, async (data) => {
          const body = {
            contactName: value(data, "contactName"), relationship: value(data, "relationship"),
            phoneNumber: value(data, "phoneNumber"),
          };
          try {
            if (contact) await api.request(path, "PUT", body);
            else await api.create(path, body);
          } finally {
            await load();
          }
        })}>
          <div className={grid}>
            <Field label="Contact name" name="contactName" maxLength={160} defaultValue={contact?.contactName} required />
            <Field label="Relationship" name="relationship" maxLength={80} defaultValue={contact?.relationship} required />
            <Field label="Phone number" name="phoneNumber" type="tel" maxLength={40} defaultValue={contact?.phoneNumber} required />
          </div>
          <Button className="justify-self-start" disabled={task.busy}>Save contact</Button>
        </form>
      </Disclosure>}
    </Card>
  );
}
