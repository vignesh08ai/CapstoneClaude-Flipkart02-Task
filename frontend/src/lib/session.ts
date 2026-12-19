import { ApiError, apiGet, apiSend, type RequestOptions, type WriteMethod } from "./api";

/**
 * Guest session client (decision D-17: there are no accounts).
 *
 * The session itself is an HttpOnly cookie that scripts cannot read; the browser attaches it. What
 * this module keeps in memory is only the CSRF token, which the server requires in the
 * X-CSRF-Token header on every request that changes data. It is deliberately not saved to
 * localStorage: after a reload it is fetched again, and a stolen copy would be useless without the cookie.
 *
 * Browser only. The cached token is module-level state; on the server one process handles many
 * visitors, so using this there would hand one visitor's token to another.
 */

export interface SessionState {
  active: boolean;
  csrfToken?: string;
  expiresAt?: string;
}

let csrfToken: string | undefined;
let starting: Promise<string> | undefined;

function assertBrowser(): void {
  if (typeof window === "undefined") {
    throw new Error(
      "The session helpers keep per-visitor state and may only run in the browser, never during server rendering.",
    );
  }
}

/** Forgets the cached token. Used by tests and after the session ends. */
export function resetSessionCache(): void {
  csrfToken = undefined;
  starting = undefined;
}

/** Asks whether a session exists. Never creates one. */
export async function getSession(options?: RequestOptions): Promise<SessionState> {
  assertBrowser();
  const state = await apiGet<SessionState>("/api/v1/session", undefined, options);
  csrfToken = state.active ? state.csrfToken : undefined;
  return state;
}

/**
 * Makes sure a session exists and returns its CSRF token. Starts one only when needed, so visitors
 * who just browse never create a session. Calls made at the same moment share one request.
 */
export async function ensureSession(options?: RequestOptions): Promise<string> {
  assertBrowser();
  if (csrfToken) return csrfToken;
  starting ??= apiSend<SessionState>("POST", "/api/v1/session", undefined, options)
    .then((state) => {
      if (!state.csrfToken) throw new Error("The server did not return a CSRF token");
      csrfToken = state.csrfToken;
      return state.csrfToken;
    })
    .finally(() => {
      starting = undefined;
    });
  return starting;
}

/** Whether a failed request means the cached session or token is stale and one retry may help. */
function isStaleSession(error: unknown): boolean {
  return error instanceof ApiError && (error.code === "SESSION_REQUIRED" || error.code === "CSRF_INVALID");
}

/**
 * A change request that carries the session's CSRF token. If the session expired or the token is
 * stale it starts a fresh session and tries once more, but never more than once.
 */
export async function sendWithSession<T = void>(
  method: WriteMethod,
  path: string,
  body?: unknown,
  options: Omit<RequestOptions, "base"> & { idempotencyKey?: string } = {},
): Promise<T> {
  assertBrowser();
  const attempt = async () => apiSend<T>(method, path, body, { ...options, csrfToken: await ensureSession() });
  try {
    return await attempt();
  } catch (error) {
    if (!isStaleSession(error)) throw error;
    resetSessionCache();
    return attempt();
  }
}

/** Ends the session and forgets this browser. The cart for it is deleted by the server. */
export async function endSession(): Promise<void> {
  assertBrowser();
  if (!csrfToken) {
    const state = await getSession();
    if (!state.active) return;
  }
  await apiSend("DELETE", "/api/v1/session", undefined, { csrfToken });
  resetSessionCache();
}
