import { Button } from "../../components/ui/button";
import type { StaffApi, Staff } from "../../services/staffApi";
import { Field, TaskStatus, useTask, value } from "./shared";

export default function PasswordForm({ api, onChanged }: { api: StaffApi; onChanged: (staff: Staff) => void }) {
  const task = useTask();
  return (
    <form className="grid gap-3 sm:max-w-md" aria-label="Change password" onSubmit={(event) => {
      const form = event.currentTarget;
      task.submit(event, async (data) => {
        if (value(data, "newPassword") !== value(data, "repeatPassword")) throw new Error("The new passwords differ.");
        onChanged(await api.changePassword(value(data, "currentPassword"), value(data, "newPassword")));
        form.reset();
      });
    }}>
      <Field label="Current password" name="currentPassword" type="password" autoComplete="current-password" required />
      <Field label="New password" name="newPassword" type="password" autoComplete="new-password" minLength={12}
        maxLength={72} required />
      <Field label="Repeat the new password" name="repeatPassword" type="password" autoComplete="new-password"
        minLength={12} maxLength={72} required />
      <p className="text-sm text-muted-foreground">
        At least 12 characters, without your username. Changing it signs out your other sessions.
      </p>
      <TaskStatus task={task} />
      <Button className="justify-self-start" disabled={task.busy}>Change password</Button>
    </form>
  );
}
