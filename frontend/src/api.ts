export type Endpoint = {
  id: string;
  url: string;
  description?: string;
  enabled: boolean;
  rateLimitCapacity: number;
  rateLimitPerSecond: number;
};
export type Delivery = {
  id: string;
  eventId: string;
  endpointId: string;
  endpointUrl?: string;
  eventType: string;
  status: string;
  attemptCount: number;
  createdAt: string;
  nextAttemptAt?: string;
  lastStatusCode?: number;
};
export type Summary = {
  successRate: number;
  p95DeliveryLatencyMs: number;
  pendingCount: number;
  completedDeliveryCount: number;
  queueLagMs: number;
  recentFailures: Array<{
    deliveryId: string;
    eventType: string;
    endpointId: string;
    statusCode?: number;
    errorType?: string;
    failureCategory?: string;
    occurredAt?: string;
  }>;
  activity: Array<{ day: string; succeeded: number; failed: number }>;
};

const configuredApiBase = (
  import.meta.env.VITE_API_BASE_URL as string | undefined
)?.trim();
const apiBase = configuredApiBase?.replace(/\/$/, "") ?? "";
const sampleMarker = "dakiya.sampleMode";
const sampleKey = "dk_sample_browser_only";
const sampleSession = "dakiya.sampleSession";

export function isSampleMode() {
  return sessionStorage.getItem(sampleMarker) === "true";
}
export function enterSampleMode() {
  sessionStorage.setItem(sampleMarker, "true");
  sessionStorage.setItem(sampleSession, crypto.randomUUID());
  sessionStorage.setItem("dakiya.apiKey", sampleKey);
  window.dispatchEvent(new Event("dakiya-session-change"));
}
export function leaveSampleMode() {
  sessionStorage.removeItem(sampleMarker);
  sessionStorage.removeItem(sampleSession);
  sessionStorage.removeItem("dakiya.apiKey");
  sessionStorage.removeItem("dakiya.expiresAt");
  window.dispatchEvent(new Event("dakiya-session-change"));
}
export function getApiServerUrl() {
  return (
    apiBase ||
    (import.meta.env.DEV ? "http://localhost:8080" : window.location.origin)
  );
}
export function getApiKey() {
  return sessionStorage.getItem("dakiya.apiKey") ?? "";
}
export function saveApiKey(key: string) {
  sessionStorage.setItem("dakiya.apiKey", key);
}
export function clearApiKey() {
  sessionStorage.removeItem("dakiya.apiKey");
  sessionStorage.removeItem(sampleMarker);
}
export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  if (isSampleMode()) {
    const { sampleApi, activateSampleApi } = await import("./sampleApi");
    activateSampleApi(sessionStorage.getItem(sampleSession));
    return sampleApi<T>(path, init);
  }
  const headers = new Headers(init.headers);
  if (getApiKey()) headers.set("Authorization", `Bearer ${getApiKey()}`);
  if (init.body && !(init.body instanceof FormData))
    headers.set("Content-Type", "application/json");
  let response: Response;
  try {
    response = await fetch(`${apiBase}${path}`, { ...init, headers });
  } catch {
    throw new Error(
      `Can't reach the Dakiya server at ${getApiServerUrl()}. Start the backend, try again in a minute (it may be waking up), or explore with sample data.`,
    );
  }
  if (!response.ok) {
    if (response.status === 401 || response.status === 403) {
      throw new Error(
        "That API key wasn't accepted. Check the key and try again.",
      );
    }
    let detail = "";
    try {
      const payload = await response.json();
      detail = typeof payload.detail === "string" ? payload.detail : "";
    } catch {
      // Error responses can be empty; keep the UI message useful either way.
    }
    throw new Error(
      detail || `Dakiya couldn't complete that request (${response.status}).`,
    );
  }
  if (response.status === 204) return undefined as T;
  return response.json() as Promise<T>;
}
export function body(value: unknown) {
  return JSON.stringify(value);
}
