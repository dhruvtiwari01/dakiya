import type { Delivery, Endpoint, Summary } from "./api";

type Attempt = {
  id: string;
  attemptNumber: number;
  statusCode?: number;
  latencyMs: number;
  errorType?: string;
  startedAt: string;
  finishedAt: string;
};
type InboxRequest = {
  id: string;
  headers: Record<string, string>;
  body: string;
  receivedAt: string;
};
const endpointId = "sample-endpoint-1";
const deadId = "sample-delivery-dead";
const eventId = "sample-event-quarantined";
const now = () => new Date().toISOString();
const day = (offset: number) => {
  const date = new Date();
  date.setDate(date.getDate() + offset);
  return date.toISOString().slice(0, 10);
};

let endpoints: Array<Endpoint & { signingSecret: string }>;
let deliveries: Delivery[];
let attempts: Record<string, Attempt[]>;
let quarantined: Array<{
  id: string;
  eventType: string;
  reason: string;
  quarantinedAt: string;
}>;
let inboxRequests: InboxRequest[];
let secrets: Record<
  string,
  Array<{ id: string; createdAt: string; expiresAt?: string; status: string }>
>;

export function resetSampleApi() {
  endpoints = [
    {
      id: endpointId,
      url: "https://api.acme.example/webhooks/dakiya",
      description: "Acme production",
      enabled: true,
      rateLimitCapacity: 60,
      rateLimitPerSecond: 10,
      signingSecret: "whsec_sample_acme_8Qz3",
    },
    {
      id: "sample-endpoint-2",
      url: "https://billing.northstar.example/hooks",
      description: "Northstar billing",
      enabled: true,
      rateLimitCapacity: 30,
      rateLimitPerSecond: 5,
      signingSecret: "whsec_sample_northstar_3Km1",
    },
  ];
  deliveries = [
    {
      id: "sample-delivery-success",
      eventId: "sample-event-order-created",
      endpointId,
      endpointUrl: endpoints[0].url,
      eventType: "order.created",
      status: "SUCCEEDED",
      attemptCount: 1,
      createdAt: new Date(Date.now() - 8 * 60_000).toISOString(),
      lastStatusCode: 200,
    },
    {
      id: deadId,
      eventId: "sample-event-invoice-paid",
      endpointId: "sample-endpoint-2",
      endpointUrl: endpoints[1].url,
      eventType: "invoice.paid",
      status: "DEAD",
      attemptCount: 4,
      createdAt: new Date(Date.now() - 34 * 60_000).toISOString(),
      lastStatusCode: 503,
    },
    {
      id: "sample-delivery-retrying",
      eventId: "sample-event-shipment-sent",
      endpointId,
      endpointUrl: endpoints[0].url,
      eventType: "shipment.sent",
      status: "RETRY_WAIT",
      attemptCount: 2,
      createdAt: new Date(Date.now() - 3 * 60_000).toISOString(),
      nextAttemptAt: new Date(Date.now() + 45_000).toISOString(),
      lastStatusCode: 502,
    },
    {
      id: "sample-delivery-quarantine",
      eventId,
      endpointId,
      endpointUrl: endpoints[0].url,
      eventType: "customer.updated",
      status: "PAUSED",
      attemptCount: 1,
      createdAt: new Date(Date.now() - 90 * 60_000).toISOString(),
      lastStatusCode: 422,
    },
  ];
  attempts = {
    "sample-delivery-success": [
      {
        id: "sample-attempt-ok",
        attemptNumber: 1,
        statusCode: 200,
        latencyMs: 84,
        startedAt: now(),
        finishedAt: now(),
      },
    ],
    [deadId]: [
      {
        id: "sample-attempt-1",
        attemptNumber: 1,
        statusCode: 503,
        latencyMs: 191,
        errorType: "HTTP_5XX",
        startedAt: now(),
        finishedAt: now(),
      },
      {
        id: "sample-attempt-2",
        attemptNumber: 2,
        statusCode: 503,
        latencyMs: 214,
        errorType: "HTTP_5XX",
        startedAt: now(),
        finishedAt: now(),
      },
      {
        id: "sample-attempt-3",
        attemptNumber: 3,
        statusCode: 503,
        latencyMs: 208,
        errorType: "HTTP_5XX",
        startedAt: now(),
        finishedAt: now(),
      },
      {
        id: "sample-attempt-4",
        attemptNumber: 4,
        statusCode: 503,
        latencyMs: 231,
        errorType: "HTTP_5XX",
        startedAt: now(),
        finishedAt: now(),
      },
    ],
    "sample-delivery-retrying": [
      {
        id: "sample-attempt-r1",
        attemptNumber: 1,
        statusCode: 502,
        latencyMs: 165,
        errorType: "HTTP_5XX",
        startedAt: now(),
        finishedAt: now(),
      },
      {
        id: "sample-attempt-r2",
        attemptNumber: 2,
        statusCode: 502,
        latencyMs: 176,
        errorType: "HTTP_5XX",
        startedAt: now(),
        finishedAt: now(),
      },
    ],
  };
  quarantined = [
    {
      id: eventId,
      eventType: "customer.updated",
      reason: "HTTP 422 from two endpoints",
      quarantinedAt: new Date(Date.now() - 82 * 60_000).toISOString(),
    },
  ];
  inboxRequests = [
    {
      id: "sample-inbox-1",
      headers: {
        "content-type": "application/json",
        "dakiya-event-id": "sample-event-order-created",
        "dakiya-signature": "v1=sample-signature",
      },
      body: JSON.stringify({
        orderId: "ord_1042",
        total: 128.5,
        currency: "USD",
      }),
      receivedAt: new Date(Date.now() - 8 * 60_000).toISOString(),
    },
  ];
  secrets = {
    [endpointId]: [
      {
        id: "sample-secret-1",
        createdAt: new Date(Date.now() - 25 * 3_600_000).toISOString(),
        expiresAt: new Date(Date.now() + 23 * 3_600_000).toISOString(),
        status: "ACTIVE",
      },
    ],
    "sample-endpoint-2": [
      {
        id: "sample-secret-2",
        createdAt: new Date(Date.now() - 4 * 86_400_000).toISOString(),
        status: "ACTIVE",
      },
    ],
  };
}
let activeSampleSession: string | null | undefined;
export function activateSampleApi(session: string | null) {
  if (activeSampleSession !== session) {
    activeSampleSession = session;
    resetSampleApi();
  }
}
resetSampleApi();

function summary(): Summary {
  return {
    successRate: 92.4,
    p95DeliveryLatencyMs: 228,
    completedDeliveryCount: 27,
    pendingCount: deliveries.filter((d) =>
      ["PENDING", "PROCESSING", "RETRY_WAIT"].includes(d.status),
    ).length,
    queueLagMs: 45_000,
    recentFailures: deliveries
      .filter((d) => d.status === "DEAD")
      .map((d) => ({
        deliveryId: d.id,
        eventType: d.eventType,
        endpointId: d.endpointId,
        statusCode: d.lastStatusCode,
        errorType: "HTTP_5XX",
        failureCategory: "HTTP_5XX",
        occurredAt: d.createdAt,
      })),
    activity: Array.from({ length: 7 }, (_, i) => ({
      day: day(i - 6),
      succeeded: 12 + (i % 4) * 3,
      failed: i === 3 ? 3 : i % 2,
    })),
  };
}
function jsonBody(init: RequestInit) {
  if (typeof init.body !== "string") return {};
  try {
    return JSON.parse(init.body) as Record<string, unknown>;
  } catch {
    return {};
  }
}
function newId(prefix: string) {
  return `${prefix}-${crypto.randomUUID()}`;
}
function routeNotFound(path: string): never {
  throw new Error(`Sample mode does not have a route for ${path}.`);
}

export async function sampleApi<T>(
  path: string,
  init: RequestInit = {},
): Promise<T> {
  const url = new URL(path, "http://sample.local");
  const pathname = url.pathname;
  const method = (init.method ?? "GET").toUpperCase();
  const body = jsonBody(init);
  let result: unknown;

  if (pathname === "/api/demo-tenants" && method === "POST") {
    result = {
      id: "sample-tenant",
      name: "Sample workspace",
      apiKey: "dk_sample_browser_only",
      expiresAt: new Date(Date.now() + 24 * 3_600_000).toISOString(),
      inboxUrl: "Sample inbox (browser only)",
    };
  } else if (pathname === "/api/summary") {
    result = summary();
  } else if (pathname === "/api/endpoints" && method === "GET") {
    result = endpoints;
  } else if (pathname === "/api/endpoints" && method === "POST") {
    const endpoint = {
      id: newId("sample-endpoint"),
      url: String(body.url ?? "https://receiver.example/hooks"),
      description: String(body.description ?? ""),
      enabled: true,
      rateLimitCapacity: 60,
      rateLimitPerSecond: 10,
      signingSecret: `whsec_sample_${crypto.randomUUID().slice(0, 12)}`,
    };
    endpoints.unshift(endpoint);
    secrets[endpoint.id] = [
      { id: newId("sample-secret"), createdAt: now(), status: "ACTIVE" },
    ];
    result = endpoint;
  } else if (/^\/api\/endpoints\/[^/]+\/health$/.test(pathname)) {
    result = { state: "CLOSED", concurrencyLimit: 4, consecutiveFailures: 0 };
  } else if (/^\/api\/endpoints\/[^/]+\/secrets$/.test(pathname)) {
    result = secrets[pathname.split("/")[3]] ?? [];
  } else if (
    /^\/api\/endpoints\/[^/]+\/secrets\/rotate$/.test(pathname) &&
    method === "POST"
  ) {
    const id = pathname.split("/")[3];
    const list = secrets[id] ?? (secrets[id] = []);
    for (const item of list)
      if (item.status === "ACTIVE") {
        item.status = "ACTIVE";
        item.expiresAt = new Date(Date.now() + 24 * 3_600_000).toISOString();
      }
    const signingSecret = `whsec_sample_${crypto.randomUUID().replaceAll("-", "")}`;
    list.unshift({
      id: newId("sample-secret"),
      createdAt: now(),
      status: "ACTIVE",
    });
    result = { signingSecret };
  } else if (
    /^\/api\/endpoints\/[^/]+\/secrets\/[^/]+\/retire$/.test(pathname) &&
    method === "POST"
  ) {
    const parts = pathname.split("/");
    const list = secrets[parts[3]] ?? [];
    const item = list.find((secret) => secret.id === parts[5]);
    if (item) item.status = "RETIRED";
    result = undefined;
  } else if (/^\/api\/endpoints\/[^/]+\/deliveries$/.test(pathname)) {
    result = {
      content: deliveries.filter(
        (d) => d.endpointId === pathname.split("/")[3],
      ),
      totalElements: deliveries.length,
    };
  } else if (pathname === "/api/events" && method === "POST") {
    const event = newId("sample-event");
    for (const endpoint of endpoints.filter((e) => e.enabled)) {
      const delivery: Delivery = {
        id: newId("sample-delivery"),
        eventId: event,
        endpointId: endpoint.id,
        endpointUrl: endpoint.url,
        eventType: String(body.eventType ?? "sample.created"),
        status: "SUCCEEDED",
        attemptCount: 1,
        createdAt: now(),
        lastStatusCode: 200,
      };
      deliveries.unshift(delivery);
      attempts[delivery.id] = [
        {
          id: newId("sample-attempt"),
          attemptNumber: 1,
          statusCode: 200,
          latencyMs: 71,
          startedAt: now(),
          finishedAt: now(),
        },
      ];
      inboxRequests.unshift({
        id: newId("sample-inbox"),
        headers: {
          "content-type": "application/json",
          "dakiya-event-id": event,
          "dakiya-signature": "v1=sample-signature",
        },
        body: JSON.stringify(body.payload ?? {}),
        receivedAt: now(),
      });
    }
    result = { eventId: event, duplicate: false };
  } else if (
    pathname.startsWith("/api/events/") &&
    pathname.endsWith("/deliveries")
  ) {
    const id = pathname.split("/")[3];
    const content = deliveries.filter((d) => d.eventId === id);
    result = { content, totalElements: content.length };
  } else if (pathname === "/api/deliveries/dead-letters") {
    const content = deliveries.filter((d) => d.status === "DEAD");
    result = { content, totalElements: content.length };
  } else if (pathname === "/api/deliveries/replay" && method === "POST") {
    const dead = deliveries
      .filter((d) => d.status === "DEAD")
      .slice(0, Number(body.limit ?? 50));
    for (const original of dead)
      deliveries.unshift({
        ...original,
        id: newId("sample-delivery"),
        status: "RETRY_WAIT",
        attemptCount: 0,
        createdAt: now(),
      });
    result = { queued: dead.length };
  } else if (
    /^\/api\/deliveries\/[^/]+\/replay$/.test(pathname) &&
    method === "POST"
  ) {
    const original = deliveries.find((d) => d.id === pathname.split("/")[3]);
    if (original)
      deliveries.unshift({
        ...original,
        id: newId("sample-delivery"),
        status: "RETRY_WAIT",
        attemptCount: 0,
        createdAt: now(),
      });
    result = { deliveryId: deliveries[0]?.id ?? newId("sample-delivery") };
  } else if (/^\/api\/deliveries\/[^/]+$/.test(pathname)) {
    const delivery = deliveries.find((d) => d.id === pathname.split("/")[3]);
    result = {
      delivery: delivery ?? deliveries[0],
      attempts: attempts[delivery?.id ?? deliveries[0].id] ?? [],
    };
  } else if (
    pathname === "/api/deliveries" ||
    pathname.startsWith("/api/events/") ||
    (pathname.startsWith("/api/endpoints/") && url.searchParams.has("status"))
  ) {
    const status = url.searchParams.get("status");
    const content = deliveries.filter((d) => !status || d.status === status);
    result = { content, totalElements: content.length };
  } else if (pathname === "/api/events/quarantined") {
    result = quarantined;
  } else if (
    /^\/api\/events\/quarantined\/[^/]+\/(release|discard)$/.test(pathname) &&
    method === "POST"
  ) {
    const parts = pathname.split("/");
    const id = parts[4];
    const kind = parts[5];
    const before = deliveries.filter(
      (d) => d.eventId === id && d.status === "PAUSED",
    ).length;
    deliveries = deliveries.map((d) =>
      d.eventId !== id || d.status !== "PAUSED"
        ? d
        : {
            ...d,
            status: kind === "release" ? "PENDING" : "CANCELLED",
            attemptCount: kind === "release" ? 0 : d.attemptCount,
          },
    );
    quarantined = quarantined.filter((event) => event.id !== id);
    result = { deliveriesChanged: before };
  } else if (pathname === "/api/dry-runs" && method === "POST") {
    const selected = body.eventIds as string[] | undefined;
    const events = selected?.length
      ? selected
      : deliveries.slice(0, 3).map((d) => d.eventId);
    result = {
      id: newId("sample-dry-run"),
      dryRunSecret: `dry_sample_${crypto.randomUUID()}`,
      results: events
        .slice(0, 50)
        .map((id) => ({ eventId: id, statusCode: 200, latencyMs: 45 })),
    };
  } else if (/^\/api\/endpoints\/[^/]+\/failure-breakdown$/.test(pathname)) {
    result = {
      categories: [
        { category: "HTTP_5XX", count: 4 },
        { category: "TIMEOUT", count: 1 },
      ],
      mostCommonCategory: "HTTP_5XX",
      suggestedFix: "Check receiver health and review its server logs.",
    };
  } else if (pathname === "/api/inbox/url") {
    result = { url: "Sample data only — nothing is sent anywhere" };
  } else if (pathname === "/api/inbox") {
    result = inboxRequests;
  } else if (
    /^\/api\/inbox\/[^/]+\/verify$/.test(pathname) &&
    method === "POST"
  ) {
    result = {
      valid: true,
      message: "Signature matches the selected sample endpoint.",
    };
  } else {
    routeNotFound(path);
  }
  return result as T;
}
