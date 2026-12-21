export type Staff = {
  staffId: string;
  sessionId: string;
  displayName: string;
  permissions: string[];
};

type Tokens = { accessToken: string; refreshToken: string; staff: Staff };

class StaffApiError extends Error {
  constructor(public readonly status: number, detail: string) {
    super(detail || (status === 401 ? "Sign in again to continue." :
      status === 403 ? "Your staff permissions do not allow this action." :
      status === 503 ? "A required service is unavailable. Try again." : "The request could not be completed."));
  }
}

export class StaffApi {
  private tokens: Tokens | null = null;
  private renewing: Promise<Tokens> | null = null;

  async login(username: string, password: string): Promise<Staff> {
    this.tokens = await this.send<Tokens>("/identity/login", {
      method: "POST", body: JSON.stringify({ username, password, deviceLabel: "DialyCore browser" }),
    });
    return this.tokens.staff;
  }

  async logout() {
    const session = this.tokens?.staff.sessionId;
    if (session) await this.request<void>(`/identity/sessions/${session}/revoke`, "POST");
    this.tokens = null;
  }

  async request<T>(path: string, method = "GET", body?: unknown): Promise<T> {
    const options = { method, body: body === undefined ? undefined : JSON.stringify(body) };
    const current = this.tokens;
    try {
      return await this.send<T>(path, options, current?.accessToken);
    } catch (error) {
      if (!(error instanceof StaffApiError) || error.status !== 401 || !current || !this.tokens) throw error;
      const updated = current === this.tokens ? await this.renew(current.refreshToken) : this.tokens;
      return this.send<T>(path, options, updated.accessToken);
    }
  }

  private async renew(refreshToken: string): Promise<Tokens> {
    this.renewing ??= this.send<Tokens>("/identity/refresh", {
      method: "POST", body: JSON.stringify({ refreshToken }),
    }).then((tokens) => (this.tokens = tokens)).finally(() => { this.renewing = null; });
    return this.renewing;
  }

  private async send<T>(path: string, options: RequestInit, accessToken?: string): Promise<T> {
    const headers = new Headers({ Accept: "application/json" });
    if (options.body) headers.set("Content-Type", "application/json");
    if (accessToken) headers.set("Authorization", `Bearer ${accessToken}`);
    const response = await fetch(`/api${path}`, { ...options, headers, cache: "no-store" });
    if (!response.ok) {
      const problem = await response.json().catch(() => null);
      throw new StaffApiError(response.status, typeof problem?.detail === "string" ? problem.detail : "");
    }
    return response.status === 204 ? undefined as T : response.json();
  }
}
