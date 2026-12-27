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

const apiBase =
  (import.meta.env.VITE_API_BASE_URL as string | undefined)?.replace(
    /\/$/,
    "",
  ) ?? "";
export function getApiKey() {
  return sessionStorage.getItem("dakiya.apiKey") ?? "";
}
export function saveApiKey(key: string) {
  sessionStorage.setItem("dakiya.apiKey", key);
}
export function clearApiKey() {
  sessionStorage.removeItem("dakiya.apiKey");
}
export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (getApiKey()) headers.set("Authorization", `Bearer ${getApiKey()}`);
  if (init.body && !(init.body instanceof FormData))
    headers.set("Content-Type", "application/json");
  const response = await fetch(`${apiBase}${path}`, { ...init, headers });
  if (!response.ok) {
    const detail = await response.text().catch(() => "");
    throw new Error(detail || `${response.status} ${response.statusText}`);
  }
  if (response.status === 204) return undefined as T;
  return response.json() as Promise<T>;
}
export function body(value: unknown) {
  return JSON.stringify(value);
}
