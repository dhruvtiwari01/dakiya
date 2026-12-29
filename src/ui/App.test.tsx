import { afterEach, describe, expect, it, vi } from "vitest";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import App from "./App";
import { resetSampleApi } from "../sampleApi";

function renderApp(path = "/") {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

afterEach(() => {
  cleanup();
  sessionStorage.clear();
  localStorage.clear();
  vi.unstubAllGlobals();
});

describe("Dakiya console usability", () => {
  it("shows the product landing page and sample data option without an API key", () => {
    renderApp();
    expect(
      screen.getByRole("heading", { name: /your events deserve/i }),
    ).toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: /try the live demo/i }),
    ).toBeInTheDocument();
    expect(
      screen.getAllByRole("button", { name: /explore with sample data/i }),
    ).toHaveLength(2);
    expect(document.getElementById("features")).toBeInTheDocument();
    expect(document.getElementById("how")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Product" })).toHaveAttribute(
      "href",
      "#features",
    );
    expect(screen.getByRole("link", { name: "How it works" })).toHaveAttribute(
      "href",
      "#how",
    );
  });

  it("renders the login form with practical API key help", () => {
    renderApp("/login");
    expect(
      screen.getByRole("heading", { name: /sign in to your\s*workspace/i }),
    ).toBeInTheDocument();
    expect(
      screen.getByText(/an api key is the private credential/i),
    ).toBeInTheDocument();
    expect(screen.getAllByText(/try the live demo/i).length).toBeGreaterThan(0);
    expect(
      screen.getByText(/by pasting one from your dakiya server/i),
    ).toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: /explore with sample data/i }),
    ).toBeInTheDocument();
    expect(screen.getByLabelText(/api key/i)).toHaveAttribute(
      "type",
      "password",
    );
  });

  it("enters the sample workspace without making a network request", async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal("fetch", fetchMock);
    renderApp();
    fireEvent.click(
      screen.getAllByRole("button", { name: /explore with sample data/i })[0],
    );
    expect(
      await screen.findByRole("heading", { name: /good morning, dhruv/i }),
    ).toBeInTheDocument();
    expect(
      screen.getByText("Sample data: nothing is sent anywhere"),
    ).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("redirects unauthenticated app links to login and explains why", () => {
    renderApp("/deliveries?status=DEAD");
    expect(
      screen.getByRole("heading", { name: /sign in to your\s*workspace/i }),
    ).toBeInTheDocument();
    expect(screen.getByText("Sign in to continue")).toBeInTheDocument();
  });

  it("defaults to the light theme even when the system prefers dark", async () => {
    vi.stubGlobal("matchMedia", () => ({
      matches: true,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    }));
    renderApp();
    await waitFor(() =>
      expect(document.documentElement.dataset.theme).toBe("light"),
    );
    expect(document.documentElement.style.colorScheme).toBe("light");
    expect(localStorage.getItem("dakiya.theme")).toBe("light");
  });

  it("renders every application route using isolated sample data", async () => {
    const routes = [
      ["/overview", /good morning, dhruv/i],
      ["/endpoints", /^endpoints$/i],
      ["/endpoints/sample-endpoint-1", /acme production/i],
      ["/send", /^send an event$/i],
      ["/deliveries", /^deliveries$/i],
      ["/deliveries/sample-delivery-dead", /delivery details/i],
      ["/dead-letters", /^dead letters$/i],
      ["/quarantine", /^quarantine$/i],
      ["/dry-run", /^dry run$/i],
      ["/failures", /failure insights/i],
      ["/inbox", /^request bin$/i],
      ["/settings", /^settings$/i],
    ] as const;

    for (const [path, heading] of routes) {
      sessionStorage.setItem("dakiya.sampleMode", "true");
      sessionStorage.setItem("dakiya.apiKey", "dk_sample_browser_only");
      resetSampleApi();
      const view = renderApp(path);
      expect(
        await screen.findByRole("heading", { name: heading }),
      ).toBeInTheDocument();
      expect(
        screen.getByText("Sample data: nothing is sent anywhere"),
      ).toBeInTheDocument();
      view.unmount();
      sessionStorage.clear();
      cleanup();
    }
  });

  it("shows the requested server connection help when the API cannot be reached", async () => {
    sessionStorage.setItem("dakiya.apiKey", "dk_test_unreachable");
    vi.stubGlobal(
      "fetch",
      vi.fn().mockRejectedValue(new TypeError("network failed")),
    );
    renderApp("/overview");
    expect(
      await screen.findByText(
        /can't reach the dakiya server at http:\/\/localhost:8080/i,
      ),
    ).toBeInTheDocument();
    expect(
      screen.getAllByRole("button", { name: /explore with sample data/i })
        .length,
    ).toBeGreaterThan(0);
  });

  it("shows a clear message when an API key is rejected", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue({
        ok: false,
        status: 401,
        statusText: "Unauthorized",
      }),
    );
    renderApp("/login");
    fireEvent.change(screen.getByLabelText(/api key/i), {
      target: { value: "bad-key" },
    });
    fireEvent.click(screen.getByRole("button", { name: /continue securely/i }));
    expect(
      await screen.findByText(/that api key wasn't accepted/i),
    ).toBeInTheDocument();
  });
});
