import { useEffect, useState } from "react";
import type { StaffApi, Staff } from "../../services/staffApi";

/**
 * A read that a summary screen can do without. The result is undefined while loading, and null when the account has
 * no permission for it or the service did not answer, so an unavailable value is never shown as an empty one.
 */
export function useRelated<T>(api: StaffApi, staff: Staff, permission: string, path: string) {
  const [result, setResult] = useState<T | null | undefined>(undefined);
  const allowed = staff.permissions.includes(permission);
  useEffect(() => {
    if (!allowed) { setResult(null); return; }
    let current = true;
    setResult(undefined);
    api.request<T>(path).then((found) => { if (current) setResult(found); }, () => { if (current) setResult(null); });
    return () => { current = false; };
  }, [path, allowed]);
  return result;
}

export const unavailable = (result: unknown) => result === undefined ? "Loading\u2026" : "Not available";

export type Condition = { id: string; conditionName: string; diagnosisDate: string | null; status: string };
export type Access = {
  accessId: string; accessType: string; site: string; side: string; isPrimary: boolean;
  establishedDate: string; endedDate: string | null;
};
export type Order = {
  orderId: string; drugNameSnapshot: string; strengthValueSnapshot: number; strengthUnitSnapshot: string;
  prescribedDose: number; doseUnit: string; frequency: string; courseStatus: string;
};
