export type Staff = {
  staffId: string;
  sessionId: string;
  displayName: string;
  roles: string[];
  permissions: string[];
  /** A temporary password must be replaced before any permission applies. */
  passwordChangeRequired?: boolean;
};

type Tokens = { accessToken: string; refreshToken: string; staff: Staff };

const statusMessages: Record<number, string> = {
  400: "The request was not valid. Check the entered values.",
  401: "Sign in again to continue.",
  403: "Your staff permissions do not allow this action.",
  404: "The record was not found.",
  409: "The record changed or cannot make this transition. Reload it and review before retrying.",
  422: "A clinical prerequisite was not met, so nothing was saved.",
  429: "Too many failed sign-ins. Wait five minutes and try again.",
  500: "A service failed to answer. Nothing was confirmed; reload to check before retrying.",
  502: "The DialyCore gateway could not be reached. Reload to check whether the change was saved.",
  503: "A required service is unavailable. Nothing was confirmed; try again.",
  504: "A service did not answer in time. Reload to check whether the change was saved.",
};

export class StaffApiError extends Error {
  constructor(public readonly status: number, detail = "") {
    super(detail || statusMessages[status] || "The request could not be completed.");
  }
}

/** A version 4 UUID. crypto.randomUUID exists only on HTTPS and localhost; getRandomValues works everywhere. */
function newIdempotencyKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

export class StaffApi {
  private tokens: Tokens | null = null;
  private renewing: Promise<Tokens> | null = null;
  private readonly pendingKeys = new Map<string, string>();

  /** Called when the device session can no longer be renewed. */
  onSessionExpired: () => void = () => {};

  /** Called after the user signs this session out from inside a section. */
  onSignedOut: () => void = () => {};

  /** Called when the signed-in profile changes without a new sign-in. */
  onStaffChanged: (staff: Staff) => void = () => {};

  async login(username: string, password: string): Promise<Staff> {
    this.tokens = await this.send<Tokens>("/identity/login", {
      method: "POST", body: JSON.stringify({ username, password, deviceLabel: "DialyCore browser" }),
    });
    return this.tokens.staff;
  }

  /** Replaces the password. The service revokes every other session and returns new tokens. */
  async changePassword(currentPassword: string, newPassword: string): Promise<Staff> {
    this.tokens = await this.request<Tokens>("/identity/password", "POST",
      { currentPassword, newPassword, deviceLabel: "DialyCore browser" });
    return this.tokens.staff;
  }

  async logout() {
    const session = this.tokens?.staff.sessionId;
    try {
      if (session) await this.request<void>(`/identity/sessions/${session}/revoke`, "POST");
    } finally {
      // The browser forgets the session even when the server cannot confirm the revocation.
      this.tokens = null;
      this.pendingKeys.clear();
    }
  }

  async request<T>(path: string, method = "GET", body?: unknown, extraHeaders?: Record<string, string>): Promise<T> {
    const options = { method, body: body === undefined ? undefined : JSON.stringify(body), headers: extraHeaders };
    const current = this.tokens;
    try {
      return await this.send<T>(path, options, current?.accessToken);
    } catch (error) {
      if (!(error instanceof StaffApiError) || error.status !== 401 || !current || !this.tokens) throw error;
      let updated: Tokens;
      try {
        updated = current === this.tokens ? await this.renew(current.refreshToken) : this.tokens;
      } catch (renewal) {
        if (renewal instanceof StaffApiError && renewal.status === 401) {
          this.tokens = null;
          this.pendingKeys.clear();
          this.onSessionExpired();
        }
        throw renewal;
      }
      return this.send<T>(path, options, updated.accessToken);
    }
  }

  /**
   * POST (or PATCH) with an Idempotency-Key. The key is reused while the outcome of an identical submission
   * is unknown (network failure or 5xx), so retrying cannot record it twice.
   */
  async create<T>(path: string, body: unknown, method = "POST"): Promise<T> {
    const submission = `${method} ${path} ${JSON.stringify(body)}`;
    const key = this.pendingKeys.get(submission) ?? newIdempotencyKey();
    this.pendingKeys.set(submission, key);
    try {
      const created = await this.request<T>(path, method, body, { "Idempotency-Key": key });
      this.pendingKeys.delete(submission);
      return created;
    } catch (error) {
      if (error instanceof StaffApiError && error.status >= 400 && error.status < 500) {
        this.pendingKeys.delete(submission);
      }
      throw error;
    }
  }

  private async renew(refreshToken: string): Promise<Tokens> {
    this.renewing ??= this.send<Tokens>("/identity/refresh", {
      method: "POST", body: JSON.stringify({ refreshToken }),
    }).then((tokens) => (this.tokens = tokens)).finally(() => { this.renewing = null; });
    return this.renewing;
  }

  private async send<T>(path: string, options: RequestInit, accessToken?: string): Promise<T> {
    const headers = new Headers(options.headers);
    headers.set("Accept", "application/json");
    if (options.body) headers.set("Content-Type", "application/json");
    if (accessToken) headers.set("Authorization", `Bearer ${accessToken}`);
    let response: Response;
    try {
      response = await fetch(`/api${path}`, { ...options, headers, cache: "no-store" });
    } catch {
      throw new StaffApiError(0, "The DialyCore gateway could not be reached.");
    }
    if (!response.ok) {
      const problem = await response.json().catch(() => null);
      // A bare status title such as "Conflict" says less than our own wording.
      const detail = typeof problem?.detail === "string" ? problem.detail : "";
      throw new StaffApiError(response.status, detail);
    }
    return response.status === 204 ? undefined as T : response.json();
  }
}
