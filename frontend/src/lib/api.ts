/** Error body returned by every backend endpoint (see ApiError in the backend). */
export interface ApiErrorBody {
  code: string;
  message: string;
  correlationId?: string;
  timestamp?: string;
  fieldErrors?: { field: string; message: string }[];
}

/** The server answered with an error status. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly correlationId?: string;
  readonly fieldErrors: { field: string; message: string }[];

  constructor(status: number, body: ApiErrorBody) {
    super(body.message);
    this.name = "ApiError";
    this.status = status;
    this.code = body.code;
    this.correlationId = body.correlationId;
    this.fieldErrors = body.fieldErrors ?? [];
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
 * In the browser requests go to the same origin and Next proxies `/api/*` to the backend
 * (see next.config.ts). On the server there is no origin, so call the backend directly.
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

/** POST, PUT, PATCH or DELETE with an optional JSON body. A 204 response gives `undefined`. */
export async function apiSend<T = void>(
  method: WriteMethod,
  path: string,
  body?: unknown,
  options: WriteOptions = {},
): Promise<T> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (options.csrfToken) headers["X-CSRF-Token"] = options.csrfToken;
  if (options.idempotencyKey) headers["Idempotency-Key"] = options.idempotencyKey;

  let response: Response;
  try {
    response = await fetch(buildUrl(path, undefined, options.base), {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      // The session cookie is HttpOnly and same-origin; the browser attaches it, scripts never see it.
      credentials: "same-origin",
      signal: options.signal,
    });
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

export async function apiGet<T>(
  path: string,
  params?: Record<string, QueryValue>,
  options: RequestOptions = {},
): Promise<T> {
  let response: Response;
  try {
    response = await fetch(buildUrl(path, params, options.base), {
      headers: { Accept: "application/json" },
      signal: options.signal,
    });
  } catch (e) {
    throw new NetworkError(e);
  }
  if (!response.ok) {
    throw await parseError(response);
  }
  return (await response.json()) as T;
}
