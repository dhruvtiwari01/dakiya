import { afterEach, describe, expect, it } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import App from "./App";

afterEach(() => {
  cleanup();
  sessionStorage.clear();
});

describe("Dakiya console shell", () => {
  it("shows the product landing page when no API key is present", () => {
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <App />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    expect(
      screen.getByRole("heading", { name: /your events deserve/i }),
    ).toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: /try the live demo/i }),
    ).toBeInTheDocument();
  });

  it("routes an unauthenticated login URL to the key form", () => {
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={["/login"]}>
          <App />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    expect(
      screen.getByRole("heading", { name: /sign in to yourworkspace/i }),
    ).toBeInTheDocument();
    expect(screen.getByLabelText(/api key/i)).toHaveAttribute(
      "type",
      "password",
    );
  });
});
