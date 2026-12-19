/** Error body returned by every backend endpoint (see ApiError in the backend). */
export interface ApiErrorBody {
  code: string;
  message: string;
  correlationId?: string;
  timestamp?: string;
  fieldErrors?: { field: string; message: string }[];
  /** Structured facts for a few business refusals, for example the stock left per cart line. */
  details?: unknown;
}

/** The server answered with an error status. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly correlationId?: string;
  readonly fieldErrors: { field: string; message: string }[];
  readonly details?: unknown;

  constructor(status: number, body: ApiErrorBody) {
    super(body.message);
    this.name = "ApiError";
    this.status = status;
    this.code = body.code;
    this.correlationId = body.correlationId;
    this.fieldErrors = body.fieldErrors ?? [];
    this.details = body.details;
  }
}

/** The server could not be reached at all (offline, DNS, refused connection, aborted). */
export class NetworkError extends Error {
  constructor(cause: unknown) {
    super("The server could not be reached", { cause });
    this.name = "NetworkError";
  }
}

export type QueryValue = string | number | boolean | undefined | null | readonly (string | number)[];

/**
 * In the browser requests go to the same origin and the Next.js proxy forwards `/api/*` to the
 * backend (see src/proxy.ts). On the server there is no origin, so call the backend directly.
 */
export function apiBaseUrl(): string {
  if (typeof window === "undefined") {
    return process.env.BACKEND_URL ?? "http://localhost:8080";
  }
  return "";
}

export function buildUrl(path: string, params?: Record<string, QueryValue>, base = apiBaseUrl()): string {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(params ?? {})) {
    if (value === undefined || value === null || value === "") continue;
    if (Array.isArray(value)) {
      // repeated parameters, e.g. category=a&category=b
      for (const item of value) query.append(key, String(item));
    } else {
      query.append(key, String(value));
    }
  }
  const qs = query.toString();
  return `${base}${path}${qs ? `?${qs}` : ""}`;
}

async function parseError(response: Response): Promise<ApiError> {
  try {
    const body = (await response.json()) as Partial<ApiErrorBody>;
    if (body && typeof body.code === "string" && typeof body.message === "string") {
      return new ApiError(response.status, body as ApiErrorBody);
    }
  } catch {
    // not JSON, fall through
  }
  return new ApiError(response.status, {
    code: "HTTP_ERROR",
    message: `Request failed with status ${response.status}`,
  });
}

export interface RequestOptions {
  signal?: AbortSignal;
  /** Fetch cache mode. Server pages that show live stock and prices pass "no-store". */
  cache?: RequestCache;
  /** Next.js data cache: keep a successful answer for this many seconds (the home page, decision D-44). Ignored by browsers. */
  revalidate?: number;
  /** Overrides the base URL (used by tests). */
  base?: string;
}

export type WriteMethod = "POST" | "PUT" | "PATCH" | "DELETE";

export interface WriteOptions extends RequestOptions {
  /** Sent as X-CSRF-Token. Required by every session-protected endpoint that changes data. */
  csrfToken?: string;
  /** Sent as Idempotency-Key. Required where a retry must not repeat the action (placing an order). */
  idempotencyKey?: string;
}

interface Call extends WriteOptions {
  method: "GET" | WriteMethod;
  path: string;
  params?: Record<string, QueryValue>;
  body?: unknown;
}

/**
 * The one place a request is made: builds the headers, turns a network failure into
 * {@link NetworkError}, an error status into {@link ApiError}, and a 204 into `undefined`.
 */
async function request<T>(call: Call): Promise<T> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (call.body !== undefined) headers["Content-Type"] = "application/json";
  if (call.csrfToken) headers["X-CSRF-Token"] = call.csrfToken;
  if (call.idempotencyKey) headers["Idempotency-Key"] = call.idempotencyKey;

  let response: Response;
  try {
    response = await fetch(buildUrl(call.path, call.params, call.base), {
      method: call.method,
      headers,
      body: call.body === undefined ? undefined : JSON.stringify(call.body),
      // The session cookie is HttpOnly and same-origin; the browser attaches it, scripts never see it.
      credentials: "same-origin",
      signal: call.signal,
      cache: call.cache,
      ...(call.revalidate === undefined ? {} : { next: { revalidate: call.revalidate } }),
    } as RequestInit);
  } catch (e) {
    throw new NetworkError(e);
  }
  if (!response.ok) {
    throw await parseError(response);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export function apiGet<T>(
  path: string,
  params?: Record<string, QueryValue>,
  options: RequestOptions = {},
): Promise<T> {
  return request<T>({ method: "GET", path, params, ...options });
}

/** POST, PUT, PATCH or DELETE with an optional JSON body. A 204 response gives `undefined`. */
export function apiSend<T = void>(
  method: WriteMethod,
  path: string,
  body?: unknown,
  options: WriteOptions = {},
): Promise<T> {
  return request<T>({ method, path, body, ...options });
}
