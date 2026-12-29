import { useEffect, useMemo, useState } from "react";
import {
  Link,
  NavLink,
  Navigate,
  Route,
  Routes,
  useLocation,
  useNavigate,
  useParams,
} from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { motion } from "framer-motion";
import {
  Activity,
  ArrowDownToLine,
  ArrowLeft,
  ArrowRight,
  Bell,
  Check,
  ChevronDown,
  CircleHelp,
  Clock3,
  Copy,
  ExternalLink,
  FileClock,
  FlaskConical,
  Gauge,
  Globe2,
  Inbox,
  KeyRound,
  LayoutDashboard,
  LogOut,
  Menu,
  MoreHorizontal,
  Plus,
  Radio,
  RefreshCw,
  Search,
  Send,
  Settings2,
  ShieldAlert,
  ShieldCheck,
  Sparkles,
  Sun,
  Terminal,
  Trash2,
  Webhook,
  X,
} from "lucide-react";
import {
  Area,
  AreaChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import {
  api,
  body,
  clearApiKey,
  Delivery,
  enterSampleMode,
  Endpoint,
  getApiKey,
  getApiServerUrl,
  isSampleMode,
  leaveSampleMode,
  saveApiKey,
  Summary,
} from "../api";

type Demo = {
  id: string;
  name: string;
  apiKey: string;
  expiresAt: string;
  inboxUrl: string;
};
const nav = [
  {
    label: "Workspace",
    links: [
      { to: "/overview", name: "Overview", icon: LayoutDashboard },
      { to: "/endpoints", name: "Endpoints", icon: Webhook },
      { to: "/send", name: "Send event", icon: Send },
    ],
  },
  {
    label: "Observability",
    links: [
      { to: "/deliveries", name: "Deliveries", icon: Radio },
      { to: "/dead-letters", name: "Dead letters", icon: ShieldAlert },
      { to: "/quarantine", name: "Quarantine", icon: ShieldCheck },
      { to: "/failures", name: "Failure insights", icon: Activity },
    ],
  },
  {
    label: "Developer tools",
    links: [
      { to: "/dry-run", name: "Dry run", icon: FlaskConical },
      { to: "/inbox", name: "Request bin", icon: Inbox },
      { to: "/settings", name: "Settings", icon: Settings2 },
    ],
  },
];
const demoExpiry = "dakiya.expiresAt";

export default function App() {
  const [key, setKey] = useState(getApiKey());
  const [expiresAt, setExpiresAt] = useState(
    sessionStorage.getItem(demoExpiry) ?? "",
  );
  const [theme, setTheme] = useState(
    localStorage.getItem("dakiya.theme") ?? "light",
  );
  const [mobileOpen, setMobileOpen] = useState(false);
  const location = useLocation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const connection = useQuery({
    queryKey: ["connection-status"],
    queryFn: () => api<Summary>("/api/summary"),
    enabled: Boolean(key),
    retry: false,
    refetchInterval: 30_000,
  });
  useEffect(() => {
    const applyTheme = (choice: string) => {
      const systemDark =
        window.matchMedia?.("(prefers-color-scheme: dark)").matches ?? false;
      const effective =
        choice === "system" ? (systemDark ? "dark" : "light") : choice;
      document.documentElement.dataset.theme = effective;
      document.documentElement.style.colorScheme = effective;
    };
    localStorage.setItem("dakiya.theme", theme);
    applyTheme(theme);
    const onSystemThemeChange = () => {
      if (theme === "system") applyTheme(theme);
    };
    window
      .matchMedia?.("(prefers-color-scheme: dark)")
      .addEventListener("change", onSystemThemeChange);
    return () =>
      window
        .matchMedia?.("(prefers-color-scheme: dark)")
        .removeEventListener("change", onSystemThemeChange);
  }, [theme]);
  useEffect(() => {
    const syncTheme = (event: Event) =>
      setTheme((event as CustomEvent<string>).detail);
    const syncSession = () => setKey(getApiKey());
    window.addEventListener("dakiya-theme-change", syncTheme);
    window.addEventListener("dakiya-session-change", syncSession);
    return () => {
      window.removeEventListener("dakiya-theme-change", syncTheme);
      window.removeEventListener("dakiya-session-change", syncSession);
    };
  }, []);
  const startSample = () => {
    enterSampleMode();
    setKey(getApiKey());
    setExpiresAt("");
    queryClient.clear();
    navigate("/overview");
  };
  const logout = () => {
    leaveSampleMode();
    clearApiKey();
    sessionStorage.removeItem(demoExpiry);
    setKey("");
    setExpiresAt("");
    queryClient.clear();
  };
  const title = useMemo(
    () =>
      nav
        .flatMap((s) => s.links)
        .find((l) => location.pathname.startsWith(l.to))?.name ?? "Workspace",
    [location.pathname],
  );
  if (!key)
    return (
      <Routes>
        <Route
          path="/"
          element={
            <Landing
              onCreated={(demo) => {
                setKey(demo.apiKey);
                setExpiresAt(demo.expiresAt);
              }}
              onSample={startSample}
            />
          }
        />
        <Route
          path="/login"
          element={
            <Login
              onKey={(k) => {
                saveApiKey(k);
                setKey(k);
              }}
              onExpiry={(d) => {
                sessionStorage.setItem(demoExpiry, d);
                setExpiresAt(d);
              }}
              onSample={startSample}
            />
          }
        />
        <Route path="*" element={<ProtectedRedirect />} />
      </Routes>
    );
  return (
    <div className="shell">
      {mobileOpen && (
        <button
          className="mobile-scrim"
          aria-label="Close navigation"
          onClick={() => setMobileOpen(false)}
        />
      )}
      <aside className={`sidebar ${mobileOpen ? "sidebar-open" : ""}`}>
        <Link to="/overview" className="brand">
          <span className="brand-mark">
            <Webhook size={19} />
          </span>
          <span>
            dakiya<span className="brand-period">.</span>
          </span>
          <span className="brand-tag">BETA</span>
        </Link>
        <div className="workspace-switch">
          <span className="workspace-avatar">D</span>
          <span className="workspace-meta">
            <b>Workspace</b>
            <small>API key access</small>
          </span>
          <ChevronDown size={15} />
        </div>
        {nav.map((section) => (
          <section className="nav-section" key={section.label}>
            <p className="nav-caption">{section.label}</p>
            {section.links.map(({ to, name, icon: Icon }) => (
              <NavLink
                onClick={() => setMobileOpen(false)}
                key={to}
                to={to}
                className={({ isActive }) =>
                  `nav-link ${isActive ? "nav-active" : ""}`
                }
              >
                <Icon size={17} strokeWidth={1.8} />
                <span>{name}</span>
              </NavLink>
            ))}
          </section>
        ))}
        <div className="sidebar-bottom">
          <div className="help-card">
            <div className="help-icon">
              <CircleHelp size={16} />
            </div>
            <b>Need a hand?</b>
            <p>Explore the docs or talk to our team.</p>
            <a
              href="https://github.com/dhruvtiwari01/dakiya"
              target="_blank"
              rel="noreferrer"
            >
              Visit documentation <ArrowRight size={13} />
            </a>
          </div>
          <div className="profile-row">
            <span className="profile-avatar">DT</span>
            <span className="profile-name">
              <b>Dhruv Tiwari</b>
              <small>Developer</small>
            </span>
            <button
              className="icon-button"
              aria-label="Sign out"
              onClick={logout}
            >
              <LogOut size={16} />
            </button>
          </div>
        </div>
      </aside>
      <main className="main-area">
        <header className="topbar">
          <button
            className="icon-button mobile-menu"
            aria-label="Open navigation"
            onClick={() => setMobileOpen(true)}
          >
            <Menu size={19} />
          </button>
          <div className="breadcrumbs">
            <span>Workspace</span>
            <span className="crumb-slash">/</span>
            <b>{title}</b>
          </div>
          <div className="top-actions">
            <span
              className={`connection-pill ${connection.error ? "connection-offline" : ""}`}
              title={connection.error ? getApiServerUrl() : undefined}
            >
              <i />{" "}
              {isSampleMode()
                ? "Sample mode"
                : connection.error
                  ? "Server unavailable"
                  : connection.isLoading
                    ? "Checking server"
                    : "Server connected"}
            </span>
            <ThemeMenu value={theme} onChange={setTheme} />
            <button
              className="icon-button"
              aria-label="View failed deliveries"
              onClick={() => navigate("/deliveries?status=DEAD")}
            >
              <Bell size={17} />
            </button>
            <span className="top-avatar">D</span>
          </div>
        </header>
        {isSampleMode() && (
          <div className="sample-banner" role="status">
            <Sparkles size={16} /> <b>Sample data: nothing is sent anywhere</b>
            <button onClick={logout}>Leave sample mode</button>
          </div>
        )}
        {connection.error && !isSampleMode() && (
          <div className="connection-message" role="alert">
            {connection.error instanceof Error
              ? connection.error.message
              : `Can't reach the Dakiya server at ${getApiServerUrl()}. Start the backend, try again in a minute (it may be waking up), or explore with sample data.`}
            <button className="button button-small" onClick={startSample}>
              Explore with sample data
            </button>
          </div>
        )}
        {expiresAt && (
          <div className="demo-banner">
            <Sparkles size={15} /> Workspace expires{" "}
            {new Date(expiresAt).toLocaleString()}{" "}
            <button onClick={logout}>
              Create another <ArrowRight size={13} />
            </button>
          </div>
        )}
        <div className="page-wrap">
          <Routes>
            <Route path="/overview" element={<Overview />} />
            <Route path="/endpoints" element={<Endpoints />} />
            <Route path="/endpoints/:id" element={<EndpointDetail />} />
            <Route path="/send" element={<SendEvent />} />
            <Route path="/deliveries" element={<Deliveries />} />
            <Route path="/deliveries/:id" element={<DeliveryDetail />} />
            <Route path="/dead-letters" element={<DeadLetters />} />
            <Route path="/quarantine" element={<Quarantine />} />
            <Route path="/dry-run" element={<DryRun />} />
            <Route path="/failures" element={<FailureInsights />} />
            <Route path="/inbox" element={<RequestBin />} />
            <Route path="/settings" element={<Settings />} />
            <Route path="*" element={<Navigate to="/overview" replace />} />
          </Routes>
        </div>
        <footer className="footer">
          <span>DAKIYA WEBHOOK INFRASTRUCTURE</span>
          <span>
            Build something dependable <span className="footer-heart">♥</span>
          </span>
          <span>
            v0.8.0 ·{" "}
            <a
              href="https://status.dakiya.dev"
              target="_blank"
              rel="noreferrer"
            >
              Status
            </a>
          </span>
        </footer>
      </main>
    </div>
  );
}

function ProtectedRedirect() {
  const location = useLocation();
  return (
    <Navigate
      to="/login"
      replace
      state={{ from: location, message: "Sign in to continue" }}
    />
  );
}

function ThemeMenu({
  value,
  onChange,
}: {
  value: string;
  onChange: (theme: string) => void;
}) {
  return (
    <label className="theme-menu-label">
      <Sun size={16} aria-hidden="true" />
      <select
        aria-label="Theme"
        className="theme-menu"
        value={value}
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="light">Light</option>
        <option value="dark">Dark</option>
        <option value="system">System</option>
      </select>
    </label>
  );
}

function Landing({
  onCreated,
  onSample,
}: {
  onCreated: (demo: Demo) => void;
  onSample: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const navigate = useNavigate();
  return (
    <div className="landing">
      <nav className="landing-nav">
        <Link className="brand" to="/">
          <span className="brand-mark">
            <Webhook size={19} />
          </span>
          <span>
            dakiya<span className="brand-period">.</span>
          </span>
        </Link>
        <a href="#features">Product</a>
        <a href="#how">How it works</a>
        <Link to="/login">Sign in</Link>
        <a
          className="docs-link"
          href="https://github.com/dhruvtiwari01/dakiya"
          target="_blank"
          rel="noreferrer"
        >
          Docs <ExternalLink size={13} />
        </a>
        <button
          className="button button-small"
          disabled={busy}
          onClick={async () => {
            setBusy(true);
            try {
              const result = await api<Demo>("/api/demo-tenants", {
                method: "POST",
              });
              saveApiKey(result.apiKey);
              sessionStorage.setItem(demoExpiry, result.expiresAt);
              onCreated(result);
              navigate("/overview");
            } catch (e) {
              navigate("/login", {
                state: {
                  message:
                    e instanceof Error
                      ? e.message
                      : "The live demo is unavailable.",
                },
              });
            } finally {
              setBusy(false);
            }
          }}
        >
          {busy ? "Preparing…" : "Open demo"} <ArrowRight size={14} />
        </button>
      </nav>
      <section className="hero">
        <div className="hero-grid" />
        <div className="hero-content">
          <div className="eyebrow">
            <span className="eyebrow-dot" /> WEBHOOKS, DELIVERED WITH CARE
          </div>
          <h1>
            Your events deserve
            <br />a <span>better delivery.</span>
          </h1>
          <p className="hero-copy">
            Reliable webhook infrastructure that gives your team visibility,
            control, and confidence at every step.
          </p>
          <div className="hero-buttons">
            <button
              className="button"
              disabled={busy}
              onClick={async () => {
                setBusy(true);
                try {
                  const result = await api<Demo>("/api/demo-tenants", {
                    method: "POST",
                  });
                  saveApiKey(result.apiKey);
                  sessionStorage.setItem(demoExpiry, result.expiresAt);
                  onCreated(result);
                  navigate("/overview");
                } catch (e) {
                  navigate("/login", {
                    state: {
                      message:
                        e instanceof Error
                          ? e.message
                          : "The live demo is unavailable.",
                    },
                  });
                } finally {
                  setBusy(false);
                }
              }}
            >
              Try the live demo <ArrowRight size={16} />
            </button>
            <button className="button button-ghost" onClick={onSample}>
              <Sparkles size={16} /> Explore with sample data
            </button>
            <a className="button button-ghost" href="#how">
              <span className="play-icon">▶</span> See how it works
            </a>
          </div>
          <div className="hero-proof">
            <span>
              Built for teams who care about <b>reliability</b>
            </span>
            <span className="proof-divider" />
            <span className="proof-status">
              <i /> SAMPLE DELIVERY FLOW
            </span>
          </div>
        </div>
        <div className="hero-terminal">
          <div className="terminal-head">
            <span>
              <i />
              <i />
              <i />
            </span>
            <small>example delivery</small>
            <span className="terminal-live">EXAMPLE</span>
          </div>
          <div className="terminal-body">
            <div>
              <span className="terminal-line">01</span>{" "}
              <span className="syntax-purple">event</span>
              <span className="syntax-white">.</span>
              <span className="syntax-cyan">created</span>
              <span className="syntax-dim">(</span>
            </div>
            <div>
              <span className="terminal-line">02</span> &nbsp;
              <span className="syntax-green">id</span>
              <span className="syntax-dim">:</span>{" "}
              <span className="syntax-yellow">evt_29x8kq</span>
            </div>
            <div>
              <span className="terminal-line">03</span> &nbsp;
              <span className="syntax-green">type</span>
              <span className="syntax-dim">:</span>{" "}
              <span className="syntax-yellow">"order.shipped"</span>
            </div>
            <div>
              <span className="terminal-line">04</span> &nbsp;
              <span className="syntax-green">attempt</span>
              <span className="syntax-dim">:</span>{" "}
              <span className="syntax-yellow">1</span>
            </div>
            <div>
              <span className="terminal-line">05</span> &nbsp;
              <span className="syntax-green">status</span>
              <span className="syntax-dim">:</span>{" "}
              <span className="syntax-success">200 OK</span>
            </div>
            <div>
              <span className="terminal-line">06</span>{" "}
              <span className="syntax-dim">)</span>
            </div>
          </div>
          <div className="terminal-foot">
            <span>
              <i /> delivery completed
            </span>
            <span>
              HMAC VERIFIED <ShieldCheck size={12} />
            </span>
          </div>
          <div className="terminal-float">
            <span className="float-icon">
              <Check size={14} />
            </span>
            <span>
              <b>Endpoint healthy</b>
              <small>Receiver in this workspace</small>
            </span>
            <span className="float-pulse" />
          </div>
        </div>
      </section>
      <section className="landing-stats">
        <div>
          <b>Full</b>
          <small>delivery visibility</small>
        </div>
        <div>
          <b>
            Tracked<span> events</span>
          </b>
          <small>with delivery history</small>
        </div>
        <div>
          <b>Clear</b>
          <small>operational visibility</small>
        </div>
        <div className="stats-quote">
          <span>“</span>
          <p>Follow every delivery from event to endpoint.</p>
          <small>— every engineering team, probably</small>
        </div>
      </section>
      <section id="features" className="landing-features">
        <div className="section-heading">
          <div>
            <div className="eyebrow">BUILT FOR THE REAL WORLD</div>
            <h2>
              Everything you need.
              <br />
              <span>Nothing you don’t.</span>
            </h2>
          </div>
          <p>
            From the first event to the final retry, Dakiya makes the invisible
            parts of your infrastructure feel effortless.
          </p>
        </div>
        <div className="feature-grid">
          <Feature
            icon={<Activity />}
            title="Know what’s happening"
            text="A live pulse on every event, endpoint, and retry. Follow an event from receipt to receiver response."
            color="lime"
          />
          <Feature
            icon={<ShieldCheck />}
            title="Deliver with confidence"
            text="Automatic retries, smart backoff, and circuit breakers keep your integrations resilient."
            color="cyan"
          />
          <Feature
            icon={<Terminal />}
            title="Built for developers"
            text="Simple APIs, signed payloads, and a request bin that makes debugging a breeze."
            color="coral"
          />
        </div>
      </section>
      <section id="how" className="how-section">
        <div className="eyebrow">THREE STEPS. ZERO MYSTERY.</div>
        <h2>
          Events in.
          <br />
          <span>Answers out.</span>
        </h2>
        <div className="how-steps">
          <div>
            <span>01</span>
            <Webhook />
            <b>Connect your endpoint</b>
            <p>
              Tell Dakiya where your events need to go. We’ll take it from
              there.
            </p>
          </div>
          <div>
            <span>02</span>
            <Send />
            <b>Send an event</b>
            <p>
              Use one API call to publish. See the request, response, and every
              attempt.
            </p>
          </div>
          <div>
            <span>03</span>
            <Activity />
            <b>Watch it arrive</b>
            <p>
              Follow delivery in real time and replay anything that needs
              another try.
            </p>
          </div>
        </div>
        <button
          className="button"
          onClick={async () => {
            try {
              const r = await api<Demo>("/api/demo-tenants", {
                method: "POST",
              });
              saveApiKey(r.apiKey);
              sessionStorage.setItem(demoExpiry, r.expiresAt);
              onCreated(r);
              navigate("/overview");
            } catch (error) {
              navigate("/login", {
                state: {
                  message:
                    error instanceof Error
                      ? error.message
                      : "The live demo is unavailable.",
                },
              });
            }
          }}
        >
          Explore the dashboard <ArrowRight size={15} />
        </button>
        <button className="button button-ghost" onClick={onSample}>
          <Sparkles size={15} /> Explore with sample data
        </button>
      </section>
      <footer className="landing-footer">
        <Link className="brand" to="/">
          <span className="brand-mark">
            <Webhook size={18} />
          </span>
          <span>
            dakiya<span className="brand-period">.</span>
          </span>
        </Link>
        <span>Thoughtful delivery infrastructure.</span>
        <span>© 2026 Dakiya</span>
      </footer>
    </div>
  );
}

function Feature({
  icon,
  title,
  text,
  color,
}: {
  icon: React.ReactNode;
  title: string;
  text: string;
  color: string;
}) {
  return (
    <article className={`feature-card feature-${color}`}>
      <div className="feature-icon">{icon}</div>
      <h3>{title}</h3>
      <p>{text}</p>
      <ArrowRight size={16} className="feature-arrow" />
    </article>
  );
}
function Login({
  onKey,
  onExpiry,
  onSample,
}: {
  onKey: (key: string) => void;
  onExpiry: (date: string) => void;
  onSample: () => void;
}) {
  const [value, setValue] = useState("");
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const navigate = useNavigate();
  const location = useLocation();
  const loginState = location.state as {
    from?: { pathname?: string; search?: string; hash?: string };
    message?: string;
  } | null;
  const returnTo = loginState?.from;
  const returnPath = returnTo
    ? `${returnTo.pathname ?? "/overview"}${returnTo.search ?? ""}${returnTo.hash ?? ""}`
    : "/overview";
  return (
    <main className="login-page">
      <Link className="brand" to="/">
        <span className="brand-mark">
          <Webhook size={19} />
        </span>
        <span>
          dakiya<span className="brand-period">.</span>
        </span>
      </Link>
      <section className="login-card">
        <div className="login-symbol">
          <KeyRound />
        </div>
        <div className="eyebrow">WELCOME BACK</div>
        <h1>
          Sign in to your
          <br />
          <span>workspace.</span>
        </h1>
        <p>
          An API key is the private credential that lets this browser access
          your Dakiya workspace.
        </p>
        <ol className="login-help-steps">
          <li>
            <b>Try the live demo</b> to create a temporary key, or choose sample
            data to explore without a server.
          </li>
          <li>
            <b>Use your own key</b> by pasting one from your Dakiya server
            below.
          </li>
        </ol>
        {loginState?.message && (
          <div className="notice notice-muted">{loginState.message}</div>
        )}
        <label className="field-label">API key</label>
        <input
          aria-label="API key"
          className="input"
          type="password"
          placeholder="dk_live_••••••••••••"
          value={value}
          onChange={(e) => setValue(e.target.value)}
          autoComplete="off"
        />
        {error && <div className="form-error">{error}</div>}
        <button
          className="button full-button"
          disabled={!value || pending}
          onClick={async () => {
            setPending(true);
            setError("");
            try {
              const r = await api<Summary>("/api/summary", {
                headers: { Authorization: `Bearer ${value}` },
              });
              void r;
              onKey(value);
              navigate(returnPath);
            } catch (e) {
              setError(
                e instanceof Error
                  ? e.message
                  : "Could not authenticate this key",
              );
            } finally {
              setPending(false);
            }
          }}
        >
          {pending ? "Checking key…" : "Continue securely"}{" "}
          <ArrowRight size={15} />
        </button>
        <div className="login-divider">
          <span />
          or try it out
          <span />
        </div>
        <button
          className="button button-ghost full-button"
          onClick={async () => {
            setPending(true);
            setError("");
            try {
              const d = await api<Demo>("/api/demo-tenants", {
                method: "POST",
              });
              saveApiKey(d.apiKey);
              onKey(d.apiKey);
              onExpiry(d.expiresAt);
              navigate(returnPath);
            } catch (e) {
              setError(
                e instanceof Error ? e.message : "Demo could not be created",
              );
            } finally {
              setPending(false);
            }
          }}
        >
          <Sparkles size={15} /> Create a sandbox workspace
        </button>
        <button className="button button-ghost full-button" onClick={onSample}>
          <Sparkles size={15} /> Explore with sample data
        </button>
        <p className="login-foot">
          Your API key is stored only in this browser session. Sample data stays
          in memory and never contacts a server.
        </p>
      </section>
      <Link className="back-home" to="/">
        ← Back to home
      </Link>
    </main>
  );
}
function Page({
  eyebrow,
  title,
  subtitle,
  action,
  children,
}: {
  eyebrow: string;
  title: React.ReactNode;
  subtitle: string;
  action?: React.ReactNode;
  children: React.ReactNode;
}) {
  return (
    <motion.div
      initial={{ opacity: 0, y: 7 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.22 }}
      className="page"
    >
      <div className="page-heading">
        <div>
          <div className="eyebrow">{eyebrow}</div>
          <h1>{title}</h1>
          <p>{subtitle}</p>
        </div>
        {action}
      </div>
      {children}
    </motion.div>
  );
}
function Status({ value }: { value?: string }) {
  const status = (value ?? "PENDING").toUpperCase();
  return (
    <span className={`status status-${status.toLowerCase().replace("_", "-")}`}>
      <i />
      {status.replace("_", " ")}
    </span>
  );
}
function Loading() {
  return (
    <div className="loading-card">
      <span className="spinner" />
      Loading workspace data…
    </div>
  );
}
function ErrorState({ error }: { error: unknown }) {
  const navigate = useNavigate();
  return (
    <div className="empty-state error-state">
      <span>
        <ShieldAlert size={20} />
      </span>
      <b>We couldn’t load this view</b>
      <p>
        {error instanceof Error
          ? error.message
          : "Please try again in a moment."}
      </p>
      {error instanceof Error &&
        error.message.startsWith("Can't reach the Dakiya server") && (
          <button
            className="button button-small"
            onClick={() => {
              enterSampleMode();
              navigate("/overview", { replace: true });
              window.dispatchEvent(new Event("dakiya-session-change"));
            }}
          >
            Explore with sample data
          </button>
        )}
    </div>
  );
}
function Empty({
  icon,
  title,
  text,
  action,
}: {
  icon: React.ReactNode;
  title: string;
  text: string;
  action?: React.ReactNode;
}) {
  return (
    <div className="empty-state">
      <span>{icon}</span>
      <b>{title}</b>
      <p>{text}</p>
      {action}
    </div>
  );
}
function Card({
  title,
  hint,
  action,
  children,
  className = "",
}: {
  title: string;
  hint?: string;
  action?: React.ReactNode;
  children: React.ReactNode;
  className?: string;
}) {
  return (
    <section className={`card ${className}`}>
      <div className="card-head">
        <div>
          <h2>{title}</h2>
          {hint && <p>{hint}</p>}
        </div>
        {action}
      </div>
      {children}
    </section>
  );
}
function Overview() {
  const q = useQuery({
    queryKey: ["summary"],
    queryFn: () => api<Summary>("/api/summary"),
    refetchInterval: 15_000,
  });
  const e = useQuery({
    queryKey: ["endpoints"],
    queryFn: () => api<Endpoint[]>("/api/endpoints"),
  });
  if (q.isLoading || e.isLoading)
    return (
      <Page
        eyebrow="WORKSPACE / LIVE"
        title="Overview"
        subtitle="Your delivery system, at a glance."
      >
        <Loading />
      </Page>
    );
  if (q.error)
    return (
      <Page
        eyebrow="WORKSPACE / LIVE"
        title="Overview"
        subtitle="Your delivery system, at a glance."
      >
        <ErrorState error={q.error} />
      </Page>
    );
  const summary = q.data!;
  const endpoints = e.data ?? [];
  return (
    <Page
      eyebrow="MONDAY, OCTOBER 21, 2024 · LIVE OVERVIEW"
      title={
        <>
          Good morning, Dhruv <span className="heading-wave">✳</span>
        </>
      }
      subtitle="Here’s what’s happening with your webhook deliveries today."
      action={
        <Link to="/send" className="button">
          <Plus size={15} /> Send an event
        </Link>
      }
    >
      <div className="metric-grid">
        <Metric
          label="Delivery success"
          value={
            summary.completedDeliveryCount
              ? `${summary.successRate.toFixed(1)}%`
              : "—"
          }
          trend={
            summary.completedDeliveryCount
              ? "Across completed deliveries"
              : "No completed deliveries yet"
          }
          icon={<Activity />}
          color="lime"
        />
        <Metric
          label="Pending deliveries"
          value={summary.pendingCount.toLocaleString()}
          trend="Waiting in your queue"
          icon={<Clock3 />}
          color="cyan"
        />
        <Metric
          label="P95 latency"
          value={
            summary.completedDeliveryCount
              ? `${summary.p95DeliveryLatencyMs.toFixed(0)} ms`
              : "—"
          }
          trend={
            summary.completedDeliveryCount
              ? "Receiver response time"
              : "No attempt samples yet"
          }
          icon={<Gauge />}
          color="purple"
        />
        <Metric
          label="Queue lag"
          value={formatMs(summary.queueLagMs)}
          trend="Oldest ready delivery"
          icon={<RefreshCw />}
          color="coral"
        />
      </div>
      <div className="overview-grid">
        <Card
          title="Delivery activity"
          hint="Successful and failed attempts over the last 7 days"
          action={
            <span className="select-chip" aria-label="Activity time range">
              Last 7 days <ChevronDown size={13} />
            </span>
          }
        >
          <div className="chart-legend">
            <span>
              <i className="legend-lime" /> Successful
            </span>
            <span>
              <i className="legend-coral" /> Failed
            </span>
            <b>
              {summary.activity.reduce(
                (total, day) => total + day.succeeded + day.failed,
                0,
              )}{" "}
              <small>recent deliveries</small>
            </b>
          </div>
          <div className="chart-wrap">
            <ResponsiveContainer width="100%" height="100%">
              <AreaChart
                data={summary.activity.map((day) => ({
                  day: new Date(`${day.day}T12:00:00`).toLocaleDateString(
                    undefined,
                    { weekday: "short" },
                  ),
                  ok: day.succeeded,
                  fail: day.failed,
                }))}
                margin={{ top: 12, right: 3, bottom: 0, left: -28 }}
              >
                <defs>
                  <linearGradient id="successFill" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor="#c5f467" stopOpacity={0.18} />
                    <stop offset="100%" stopColor="#c5f467" stopOpacity={0} />
                  </linearGradient>
                </defs>
                <CartesianGrid
                  strokeDasharray="3 6"
                  stroke="var(--line)"
                  vertical={false}
                />
                <XAxis
                  dataKey="day"
                  axisLine={false}
                  tickLine={false}
                  tick={{ fill: "var(--muted)", fontSize: 11 }}
                />
                <YAxis
                  axisLine={false}
                  tickLine={false}
                  tick={{ fill: "var(--muted)", fontSize: 11 }}
                />
                <Tooltip
                  contentStyle={{
                    background: "var(--panel)",
                    border: "1px solid var(--line)",
                    borderRadius: 12,
                    color: "var(--text)",
                  }}
                />
                <Area
                  dataKey="ok"
                  name="Successful"
                  stroke="#c5f467"
                  strokeWidth={2}
                  fill="url(#successFill)"
                />
                <Area
                  dataKey="fail"
                  name="Failed"
                  stroke="#ff806b"
                  strokeWidth={2}
                  fill="transparent"
                />
              </AreaChart>
            </ResponsiveContainer>
          </div>
        </Card>
        <Card
          title="Endpoint health"
          hint="Your connected destinations"
          action={
            <Link className="text-link" to="/endpoints">
              View all <ArrowRight size={13} />
            </Link>
          }
        >
          <div className="health-list">
            {endpoints.slice(0, 4).map((endpoint) => (
              <EndpointHealthRow key={endpoint.id} endpoint={endpoint} />
            ))}
            {endpoints.length === 0 && (
              <Empty
                icon={<Webhook />}
                title="No endpoints yet"
                text="Add a destination to start delivering."
                action={
                  <Link className="button button-small" to="/endpoints">
                    Add endpoint
                  </Link>
                }
              />
            )}
          </div>
        </Card>
      </div>
      <div className="overview-grid overview-lower">
        <Card
          title="Recent failures"
          hint="Events that need your attention"
          action={
            <Link className="text-link" to="/deliveries?status=DEAD">
              All failures <ArrowRight size={13} />
            </Link>
          }
        >
          <FailuresTable items={summary.recentFailures} />
        </Card>
        <Card title="Quick actions" hint="Common tasks, one click away">
          <div className="quick-list">
            <QuickAction
              to="/endpoints"
              icon={<Plus />}
              title="Add an endpoint"
              text="Connect a new destination"
            />
            <QuickAction
              to="/send"
              icon={<Send />}
              title="Send a test event"
              text="Verify your integration"
            />
            <QuickAction
              to="/inbox"
              icon={<Inbox />}
              title="Open request bin"
              text="Inspect received requests"
            />
            <QuickAction
              to="/dry-run"
              icon={<FlaskConical />}
              title="Run a dry run"
              text="Test safely before delivery"
            />
          </div>
        </Card>
      </div>
    </Page>
  );
}
function Metric({
  label,
  value,
  trend,
  icon,
  color,
}: {
  label: string;
  value: string;
  trend: string;
  icon: React.ReactNode;
  color: string;
}) {
  return (
    <div className="metric-card">
      <div className="metric-top">
        <span>{label}</span>
        <span className={`metric-icon icon-${color}`}>{icon}</span>
      </div>
      <b>{value}</b>
      <small>
        <span className="metric-dot" /> {trend}
      </small>
    </div>
  );
}
function formatMs(value: number) {
  return value < 1000
    ? `${Math.round(value)} ms`
    : `${(value / 1000).toFixed(1)} s`;
}
function QuickAction({
  to,
  icon,
  title,
  text,
}: {
  to: string;
  icon: React.ReactNode;
  title: string;
  text: string;
}) {
  return (
    <Link to={to} className="quick-action">
      <span className="quick-icon">{icon}</span>
      <span>
        <b>{title}</b>
        <small>{text}</small>
      </span>
      <ArrowRight size={14} />
    </Link>
  );
}
function EndpointHealthRow({ endpoint }: { endpoint: Endpoint }) {
  const q = useQuery({
    queryKey: ["health", endpoint.id],
    queryFn: () =>
      api<{ state: string; concurrencyLimit: number }>(
        `/api/endpoints/${endpoint.id}/health`,
      ),
  });
  return (
    <Link to={`/endpoints/${endpoint.id}`} className="health-row">
      <span className="endpoint-symbol">
        <Globe2 size={15} />
      </span>
      <span className="health-name">
        <b>{endpoint.description || new URL(endpoint.url).host}</b>
        <small>{new URL(endpoint.url).host}</small>
      </span>
      <span
        className={`health-state ${q.data?.state === "OPEN" ? "health-warn" : ""}`}
      >
        <i />
        {q.data?.state ?? "…"}
      </span>
      <span className="health-uptime">
        {q.data?.concurrencyLimit ?? "–"} slots
      </span>
      <ArrowRight size={14} />
    </Link>
  );
}
function FailuresTable({ items }: { items: Summary["recentFailures"] }) {
  return items.length === 0 ? (
    <Empty
      icon={<Check />}
      title="All caught up"
      text="No recent failed deliveries."
    />
  ) : (
    <div className="table-scroll">
      <table>
        <thead>
          <tr>
            <th>EVENT</th>
            <th>ERROR</th>
            <th>WHEN</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {items.slice(0, 5).map((item) => (
            <tr key={item.deliveryId}>
              <td>
                <Link
                  to={`/deliveries/${item.deliveryId}`}
                  className="mono-link"
                >
                  {item.eventType}
                </Link>
              </td>
              <td>
                <Status
                  value={item.failureCategory ?? item.errorType ?? "FAILED"}
                />
              </td>
              <td>{timeAgo(item.occurredAt)}</td>
              <td>
                <Link
                  to={`/deliveries/${item.deliveryId}`}
                  className="row-open"
                  aria-label="Open delivery"
                >
                  <ArrowRight size={14} />
                </Link>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
function timeAgo(value?: string) {
  if (!value) return "—";
  const diff = Math.max(0, Date.now() - new Date(value).getTime());
  if (diff < 60_000) return "just now";
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)}m ago`;
  return `${Math.floor(diff / 3_600_000)}h ago`;
}
function Endpoints() {
  const q = useQuery({
    queryKey: ["endpoints"],
    queryFn: () => api<Endpoint[]>("/api/endpoints"),
  });
  const [open, setOpen] = useState(false);
  const [url, setUrl] = useState("");
  const [description, setDescription] = useState("");
  const [secret, setSecret] = useState("");
  const qc = useQueryClient();
  const create = useMutation({
    mutationFn: () =>
      api<Endpoint & { signingSecret: string }>("/api/endpoints", {
        method: "POST",
        body: body({ url, description }),
      }),
    onSuccess: (r) => {
      setSecret(r.signingSecret);
      setOpen(false);
      setUrl("");
      setDescription("");
      qc.invalidateQueries({ queryKey: ["endpoints"] });
    },
  });
  return (
    <Page
      eyebrow="WORKSPACE / DESTINATIONS"
      title="Endpoints"
      subtitle="Manage the places your events are delivered to."
      action={
        <button className="button" onClick={() => setOpen(true)}>
          <Plus size={15} /> Add endpoint
        </button>
      }
    >
      {q.isLoading ? (
        <Loading />
      ) : q.error ? (
        <ErrorState error={q.error} />
      ) : (
        <Card
          title="Your endpoints"
          hint={`${q.data?.length ?? 0} connected destinations`}
        >
          <div className="endpoint-grid">
            {q.data?.map((ep) => (
              <EndpointCard key={ep.id} endpoint={ep} />
            ))}
          </div>
          {!q.data?.length && (
            <Empty
              icon={<Webhook />}
              title="No endpoints connected"
              text="Add your first destination to start delivering events."
              action={
                <button
                  className="button button-small"
                  onClick={() => setOpen(true)}
                >
                  Add an endpoint
                </button>
              }
            />
          )}
        </Card>
      )}
      <Modal
        open={open}
        onOpenChange={setOpen}
        title="Connect an endpoint"
        description="Choose where Dakiya should deliver your webhook events."
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            create.mutate();
          }}
          className="form-stack"
        >
          <label className="field-label">
            Endpoint URL
            <input
              className="input"
              type="url"
              required
              placeholder="https://api.example.com/webhooks"
              value={url}
              onChange={(e) => setUrl(e.target.value)}
            />
          </label>
          <label className="field-label">
            Name <span className="optional-label">optional</span>
            <input
              className="input"
              placeholder="Production API"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
            />
          </label>
          {create.error && (
            <div className="form-error">{create.error.message}</div>
          )}
          <button className="button full-button" disabled={create.isPending}>
            {create.isPending ? "Connecting…" : "Create endpoint"}{" "}
            <ArrowRight size={15} />
          </button>
        </form>
      </Modal>
      {secret && <SecretReveal value={secret} onClose={() => setSecret("")} />}
    </Page>
  );
}
function EndpointCard({ endpoint }: { endpoint: Endpoint }) {
  const navigate = useNavigate();
  const q = useQuery({
    queryKey: ["health", endpoint.id],
    queryFn: () =>
      api<{
        state: string;
        concurrencyLimit: number;
        consecutiveFailures: number;
      }>(`/api/endpoints/${endpoint.id}/health`),
  });
  return (
    <Link to={`/endpoints/${endpoint.id}`} className="endpoint-card">
      <div className="endpoint-card-top">
        <span className="endpoint-symbol">
          <Globe2 size={17} />
        </span>
        <Status
          value={endpoint.enabled ? (q.data?.state ?? "HEALTHY") : "PAUSED"}
        />
        <button
          className="icon-button"
          aria-label="More endpoint options"
          onClick={(e) => {
            e.preventDefault();
            e.stopPropagation();
            navigate(`/endpoints/${endpoint.id}`);
          }}
        >
          <MoreHorizontal size={17} />
        </button>
      </div>
      <h3>{endpoint.description || new URL(endpoint.url).host}</h3>
      <p className="truncate">{endpoint.url}</p>
      <div className="endpoint-card-bottom">
        <span>
          <i className="health-green" />{" "}
          {q.data?.state === "OPEN" ? "Circuit open" : "Connected"}
        </span>
        <span>{q.data?.concurrencyLimit ?? "–"} concurrency</span>
      </div>
    </Link>
  );
}
function EndpointDetail() {
  const { id = "" } = useParams();
  const qc = useQueryClient();
  const ep = useQuery({
    queryKey: ["endpoint", id],
    queryFn: async () =>
      (await api<Endpoint[]>("/api/endpoints")).find((x) => x.id === id),
  });
  const health = useQuery({
    queryKey: ["health", id],
    queryFn: () =>
      api<{
        state: string;
        concurrencyLimit: number;
        consecutiveFailures: number;
        openedUntil?: string;
      }>(`/api/endpoints/${id}/health`),
  });
  const secrets = useQuery({
    queryKey: ["secrets", id],
    queryFn: () =>
      api<
        Array<{
          id: string;
          createdAt: string;
          expiresAt?: string;
          status: string;
        }>
      >(`/api/endpoints/${id}/secrets`),
  });
  const [newSecret, setNewSecret] = useState("");
  const rotate = useMutation({
    mutationFn: () =>
      api<{ signingSecret: string }>(`/api/endpoints/${id}/secrets/rotate`, {
        method: "POST",
      }),
    onSuccess: (r) => {
      setNewSecret(r.signingSecret);
      qc.invalidateQueries({ queryKey: ["secrets", id] });
    },
  });
  const retire = useMutation({
    mutationFn: (sid: string) =>
      api<void>(`/api/endpoints/${id}/secrets/${sid}/retire`, {
        method: "POST",
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["secrets", id] }),
  });
  const deliveries = useQuery({
    queryKey: ["endpoint-deliveries", id],
    queryFn: () =>
      api<{ content: Delivery[] }>(`/api/endpoints/${id}/deliveries?size=6`),
  });
  if (ep.isLoading || health.isLoading)
    return (
      <Page
        eyebrow="WORKSPACE / ENDPOINT"
        title="Endpoint details"
        subtitle="Health and recent delivery activity."
      >
        <Loading />
      </Page>
    );
  if (ep.error || !ep.data)
    return (
      <Page
        eyebrow="WORKSPACE / ENDPOINT"
        title="Endpoint not found"
        subtitle="This endpoint may have been removed or is outside this workspace."
      >
        <Link to="/endpoints" className="button button-ghost">
          <ArrowLeft size={15} /> Back to endpoints
        </Link>
      </Page>
    );
  return (
    <Page
      eyebrow="WORKSPACE / ENDPOINT"
      title={ep.data.description || new URL(ep.data.url).host}
      subtitle={ep.data.url}
      action={
        <button className="button button-ghost" onClick={() => rotate.mutate()}>
          <RefreshCw size={14} /> Rotate secret
        </button>
      }
    >
      <div className="detail-stats">
        <Metric
          label="Circuit breaker"
          value={health.data?.state ?? "—"}
          trend="Endpoint protection state"
          icon={<ShieldCheck />}
          color="lime"
        />
        <Metric
          label="Adaptive concurrency"
          value={`${health.data?.concurrencyLimit ?? 0} slots`}
          trend="Shared across workers"
          icon={<Gauge />}
          color="cyan"
        />
        <Metric
          label="Recent failures"
          value={`${health.data?.consecutiveFailures ?? 0}`}
          trend="Consecutive response errors"
          icon={<Activity />}
          color="coral"
        />
      </div>
      <div className="detail-grid">
        <Card
          title="Endpoint configuration"
          hint="Request destination and delivery limits"
        >
          <div className="detail-lines">
            <DetailLine label="Destination URL" value={ep.data.url} />
            <DetailLine label="Endpoint ID" value={ep.data.id} mono />
            <DetailLine
              label="Rate limit"
              value={`${ep.data.rateLimitCapacity} events · ${ep.data.rateLimitPerSecond}/sec`}
            />
            <DetailLine
              label="Status"
              value={ep.data.enabled ? "Enabled" : "Disabled"}
            />
          </div>
        </Card>
        <Card
          title="Signing secrets"
          hint="Values are only shown once, at creation or rotation"
        >
          <div className="secret-list">
            {secrets.data?.map((s) => (
              <div className="secret-row" key={s.id}>
                <span className="secret-icon">
                  <KeyRound size={15} />
                </span>
                <span>
                  <b>{s.status}</b>
                  <small>
                    Created {new Date(s.createdAt).toLocaleString()}
                    {s.expiresAt
                      ? ` · expires ${new Date(s.expiresAt).toLocaleString()}`
                      : ""}
                  </small>
                </span>
                {s.expiresAt && s.status === "ACTIVE" && (
                  <button
                    className="button button-small button-ghost"
                    onClick={() => retire.mutate(s.id)}
                  >
                    Retire
                  </button>
                )}
              </div>
            ))}
          </div>
        </Card>
      </div>
      <Card
        title="Recent deliveries"
        hint="Latest requests sent to this endpoint"
        action={
          <Link to={`/deliveries?endpoint=${id}`} className="text-link">
            View all <ArrowRight size={13} />
          </Link>
        }
      >
        <DeliveryTable items={deliveries.data?.content ?? []} />
      </Card>
      {newSecret && (
        <SecretReveal value={newSecret} onClose={() => setNewSecret("")} />
      )}
    </Page>
  );
}
function DetailLine({
  label,
  value,
  mono = false,
}: {
  label: string;
  value: string;
  mono?: boolean;
}) {
  return (
    <div className="detail-line">
      <span>{label}</span>
      <b className={mono ? "mono" : ""}>{value}</b>
    </div>
  );
}
function SecretReveal({
  value,
  onClose,
}: {
  value: string;
  onClose: () => void;
}) {
  return (
    <Modal
      open={!!value}
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
      title="Copy your signing secret"
      description="This value is shown once. Save it somewhere secure before closing."
    >
      <div className="secret-reveal">
        <code>{value}</code>
        <button
          className="icon-button"
          aria-label="Copy signing secret"
          onClick={() => navigator.clipboard.writeText(value)}
        >
          <Copy size={16} />
        </button>
      </div>
      <div className="notice notice-warn">
        <ShieldAlert size={16} /> Treat this like a password. Dakiya will not
        show it again.
      </div>
      <button className="button full-button" onClick={onClose}>
        I’ve saved it <Check size={15} />
      </button>
    </Modal>
  );
}
function Modal({
  open,
  onOpenChange,
  title,
  description,
  children,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  description: string;
  children: React.ReactNode;
}) {
  return (
    <Dialog
      open={open}
      onOpenChange={onOpenChange}
      title={title}
      description={description}
    >
      {children}
    </Dialog>
  );
}
function Dialog({
  open,
  onOpenChange,
  title,
  description,
  children,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  description: string;
  children: React.ReactNode;
}) {
  return (
    <RadixDialog.Root open={open} onOpenChange={onOpenChange}>
      <RadixDialog.Portal>
        <RadixDialog.Overlay className="dialog-overlay" />
        <RadixDialog.Content className="dialog-content">
          <RadixDialog.Close className="dialog-close" aria-label="Close">
            <X size={16} />
          </RadixDialog.Close>
          <div className="eyebrow">DAKIYA WORKSPACE</div>
          <RadixDialog.Title>{title}</RadixDialog.Title>
          <RadixDialog.Description>{description}</RadixDialog.Description>
          {children}
        </RadixDialog.Content>
      </RadixDialog.Portal>
    </RadixDialog.Root>
  );
}
import * as RadixDialog from "@radix-ui/react-dialog";
function SendEvent() {
  const qc = useQueryClient();
  const [type, setType] = useState("order.created");
  const [ordering, setOrdering] = useState("");
  const [payload, setPayload] = useState(
    '{\n  "orderId": "ord_123",\n  "total": 42.50,\n  "currency": "USD"\n}',
  );
  const [result, setResult] = useState("");
  const mutation = useMutation({
    mutationFn: async () => {
      const parsed = JSON.parse(payload);
      return api<{ eventId: string; duplicate: boolean }>("/api/events", {
        method: "POST",
        headers: { "Idempotency-Key": crypto.randomUUID() },
        body: body({
          eventType: type,
          orderingKey: ordering || null,
          payload: parsed,
        }),
      });
    },
    onSuccess: (r) => {
      setResult(r.eventId);
      qc.invalidateQueries({ queryKey: ["summary"] });
      qc.invalidateQueries({ queryKey: ["deliveries"] });
    },
  });
  return (
    <Page
      eyebrow="WORKSPACE / EVENT INGESTION"
      title="Send an event"
      subtitle="Publish a signed event and watch Dakiya deliver it."
      action={
        <Link to="/deliveries" className="button button-ghost">
          <FileClock size={15} /> Delivery log
        </Link>
      }
    >
      <div className="send-layout">
        <Card
          title="Event details"
          hint="This event is queued for every enabled endpoint"
        >
          <form
            className="form-stack"
            onSubmit={(e) => {
              e.preventDefault();
              mutation.mutate();
            }}
          >
            <label className="field-label">
              Event type
              <input
                className="input"
                value={type}
                onChange={(e) => setType(e.target.value)}
                placeholder="order.created"
                required
              />
            </label>
            <label className="field-label">
              Ordering key <span className="optional-label">optional</span>
              <input
                className="input"
                value={ordering}
                onChange={(e) => setOrdering(e.target.value)}
                placeholder="order_123"
              />
            </label>
            <label className="field-label">
              JSON payload
              <textarea
                className="input code-input"
                rows={10}
                value={payload}
                onChange={(e) => setPayload(e.target.value)}
                spellCheck={false}
              />
            </label>
            {mutation.error && (
              <div className="form-error">{mutation.error.message}</div>
            )}
            {result && (
              <div className="notice notice-success">
                <Check size={16} /> Accepted event <code>{result}</code>{" "}
                <Link to={`/deliveries?event=${result}`}>View delivery</Link>
              </div>
            )}
            <button className="button" disabled={mutation.isPending}>
              {mutation.isPending ? "Queueing event…" : "Queue event"}{" "}
              <ArrowRight size={15} />
            </button>
          </form>
        </Card>
        <div className="send-aside">
          <Card title="What happens next?" hint="Delivery pipeline">
            <div className="pipeline">
              <Pipeline
                number="01"
                title="Accepted"
                text="The event is stored and deduplicated."
                active
              />
              <Pipeline
                number="02"
                title="Signed"
                text="Each endpoint receives an HMAC signature."
              />
              <Pipeline
                number="03"
                title="Delivered"
                text="Retries and circuit breakers handle failures."
              />
            </div>
          </Card>
          <Card title="Request preview" hint="Your event is sent as JSON">
            <pre className="preview-code">
              <span>POST</span> /api/events{`\n`}
              <span>Idempotency-Key:</span> generated{`\n\n`}
              {payload}
            </pre>
          </Card>
        </div>
      </div>
    </Page>
  );
}
function Pipeline({
  number,
  title,
  text,
  active,
}: {
  number: string;
  title: string;
  text: string;
  active?: boolean;
}) {
  return (
    <div className={`pipeline-step ${active ? "pipeline-active" : ""}`}>
      <span>{number}</span>
      <div>
        <b>{title}</b>
        <p>{text}</p>
      </div>
    </div>
  );
}
function Deliveries() {
  const params = new URLSearchParams(useLocation().search);
  const [status, setStatus] = useState(params.get("status") ?? "");
  const [search, setSearch] = useState("");
  const endpointId = params.get("endpoint");
  const eventId = params.get("event");
  const path = eventId
    ? `/api/events/${eventId}/deliveries`
    : endpointId
      ? `/endpoints/${endpointId}/deliveries`
      : "/deliveries";
  const q = useQuery({
    queryKey: ["deliveries", path, status],
    queryFn: () =>
      api<{ content: Delivery[]; totalElements: number }>(
        `${path}?size=50${status ? `&status=${status}` : ""}`,
      ),
  });
  const visible = (q.data?.content ?? []).filter((d) =>
    `${d.eventType ?? ""}${d.id}${d.endpointUrl ?? ""}`
      .toLowerCase()
      .includes(search.toLowerCase()),
  );
  return (
    <Page
      eyebrow="OBSERVABILITY / DELIVERY LOG"
      title="Deliveries"
      subtitle="Search every event attempt across your endpoints."
      action={
        <button className="button button-ghost" onClick={() => q.refetch()}>
          <RefreshCw size={14} /> Refresh
        </button>
      }
    >
      {q.isLoading ? (
        <Loading />
      ) : q.error ? (
        <ErrorState error={q.error} />
      ) : (
        <Card
          title="Delivery history"
          hint={`${q.data?.totalElements ?? visible.length} delivery records`}
        >
          <div className="toolbar">
            <label className="search-box">
              <Search size={15} />
              <input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Search event, id, endpoint…"
              />
            </label>
            <select
              className="select"
              value={status}
              onChange={(e) => setStatus(e.target.value)}
            >
              <option value="">All statuses</option>
              {[
                "PENDING",
                "PROCESSING",
                "RETRY_WAIT",
                "SUCCEEDED",
                "DEAD",
                "PAUSED",
                "CANCELLED",
              ].map((s) => (
                <option key={s}>{s}</option>
              ))}
            </select>
            <button
              className="button button-small button-ghost"
              onClick={() => {
                const rows = visible.map((delivery) => [
                  delivery.id,
                  delivery.eventType,
                  delivery.endpointUrl ?? delivery.endpointId,
                  delivery.status,
                  delivery.attemptCount,
                  delivery.createdAt,
                ]);
                const csv = [
                  "delivery_id,event_type,endpoint,status,attempts,created_at",
                  ...rows.map((row) =>
                    row
                      .map(
                        (value) => `"${String(value).replaceAll('"', '""')}"`,
                      )
                      .join(","),
                  ),
                ].join("\n");
                const url = URL.createObjectURL(
                  new Blob([csv], { type: "text/csv;charset=utf-8" }),
                );
                const anchor = document.createElement("a");
                anchor.href = url;
                anchor.download = "dakiya-deliveries.csv";
                anchor.click();
                URL.revokeObjectURL(url);
              }}
            >
              <ArrowDownToLine size={14} /> Export
            </button>
          </div>
          <DeliveryTable items={visible} />
        </Card>
      )}
    </Page>
  );
}
function DeliveryTable({ items }: { items: Delivery[] }) {
  return items.length === 0 ? (
    <Empty
      icon={<Radio />}
      title="No deliveries found"
      text="Events will appear here as soon as you send them."
    />
  ) : (
    <div className="table-scroll">
      <table>
        <thead>
          <tr>
            <th>EVENT</th>
            <th>ENDPOINT</th>
            <th>STATUS</th>
            <th>ATTEMPTS</th>
            <th>CREATED</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {items.map((d) => (
            <tr key={d.id}>
              <td>
                <span className="event-name">{d.eventType || "event"}</span>
                <small className="table-sub mono">{d.eventId || d.id}</small>
              </td>
              <td>
                <span className="truncate cell-endpoint">
                  {d.endpointUrl ?? d.endpointId}
                </span>
              </td>
              <td>
                <Status value={d.status} />
              </td>
              <td className="mono">{d.attemptCount ?? 0}</td>
              <td>
                {d.createdAt ? new Date(d.createdAt).toLocaleString() : "—"}
              </td>
              <td>
                <Link
                  to={`/deliveries/${d.id}`}
                  className="row-open"
                  aria-label="Open delivery"
                >
                  <ArrowRight size={14} />
                </Link>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
function DeliveryDetail() {
  const { id = "" } = useParams();
  const qc = useQueryClient();
  const q = useQuery({
    queryKey: ["delivery", id],
    queryFn: () =>
      api<{
        delivery: Delivery;
        attempts: Array<{
          id: string;
          attemptNumber: number;
          statusCode?: number;
          latencyMs?: number;
          errorType?: string;
          startedAt?: string;
          finishedAt?: string;
        }>;
      }>(`/api/deliveries/${id}`),
  });
  const replay = useMutation({
    mutationFn: () =>
      api<{ deliveryId: string }>("/api/deliveries/" + id + "/replay", {
        method: "POST",
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["delivery", id] });
      qc.invalidateQueries({ queryKey: ["deliveries"] });
    },
  });
  if (q.isLoading)
    return (
      <Page
        eyebrow="OBSERVABILITY / DELIVERY"
        title="Delivery details"
        subtitle="Inspect the complete attempt history."
      >
        <Loading />
      </Page>
    );
  if (q.error)
    return (
      <Page
        eyebrow="OBSERVABILITY / DELIVERY"
        title="Delivery not found"
        subtitle="This record may no longer be available."
      >
        <ErrorState error={q.error} />
      </Page>
    );
  const d = q.data!;
  return (
    <Page
      eyebrow="OBSERVABILITY / DELIVERY"
      title="Delivery details"
      subtitle={d.delivery.eventType ?? "Webhook delivery"}
      action={
        <button
          className="button"
          onClick={() => replay.mutate()}
          disabled={replay.isPending}
        >
          <RefreshCw size={15} /> Replay delivery
        </button>
      }
    >
      <div className="detail-grid">
        <Card title="Delivery" hint="Current state and destination">
          <div className="detail-lines">
            <DetailLine label="Delivery ID" value={d.delivery.id} mono />
            <DetailLine label="Event ID" value={d.delivery.eventId} mono />
            <DetailLine
              label="Endpoint"
              value={d.delivery.endpointUrl ?? d.delivery.endpointId}
            />
            <DetailLine label="Status" value={d.delivery.status} />
            <DetailLine
              label="Attempts"
              value={String(d.delivery.attemptCount ?? d.attempts.length)}
            />
          </div>
        </Card>
        <Card
          title="Attempt timeline"
          hint={`${d.attempts.length} recorded requests`}
        >
          <div className="attempt-list">
            {d.attempts.map((a) => (
              <div className="attempt-row" key={a.id}>
                <span
                  className={`attempt-mark ${a.statusCode && a.statusCode < 400 ? "attempt-ok" : ""}`}
                >
                  {a.statusCode && a.statusCode < 400 ? (
                    <Check size={13} />
                  ) : (
                    a.attemptNumber
                  )}
                </span>
                <span>
                  <b>Attempt {a.attemptNumber}</b>
                  <small>
                    {a.errorType ||
                      (a.statusCode
                        ? `HTTP ${a.statusCode}`
                        : "In progress")}{" "}
                    · {a.latencyMs ?? 0} ms
                  </small>
                </span>
                <time>
                  {a.finishedAt ? new Date(a.finishedAt).toLocaleString() : "—"}
                </time>
              </div>
            ))}
          </div>
        </Card>
      </div>
    </Page>
  );
}
function DeadLetters() {
  const q = useQuery({
    queryKey: ["dead-letters"],
    queryFn: () =>
      api<{ content: Delivery[]; totalElements: number }>(
        "/api/deliveries/dead-letters?size=50",
      ),
  });
  const qc = useQueryClient();
  const bulk = useMutation({
    mutationFn: () =>
      api<{ queued: number }>("/api/deliveries/replay", {
        method: "POST",
        body: body({ status: "DEAD", limit: 50 }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["dead-letters"] }),
  });
  return (
    <Page
      eyebrow="OBSERVABILITY / RECOVERY"
      title="Dead letters"
      subtitle="Failed deliveries that exhausted their retry policy."
      action={
        <button
          className="button"
          disabled={!q.data?.content.length || bulk.isPending}
          onClick={() => bulk.mutate()}
        >
          <RefreshCw size={15} /> Replay all
        </button>
      }
    >
      {q.isLoading ? (
        <Loading />
      ) : q.error ? (
        <ErrorState error={q.error} />
      ) : (
        <Card
          title="Dead-letter queue"
          hint={`${q.data?.totalElements ?? 0} deliveries need attention`}
        >
          <DeliveryTable items={q.data?.content ?? []} />
          {bulk.data && (
            <div className="notice notice-success">
              Queued {bulk.data.queued} deliveries for replay.
            </div>
          )}
        </Card>
      )}
    </Page>
  );
}
function Quarantine() {
  const qc = useQueryClient();
  const q = useQuery({
    queryKey: ["quarantine"],
    queryFn: () =>
      api<
        Array<{
          id: string;
          eventType: string;
          reason: string;
          quarantinedAt: string;
        }>
      >("/api/events/quarantined"),
  });
  const action = useMutation({
    mutationFn: ({ id, kind }: { id: string; kind: "release" | "discard" }) =>
      api<{ deliveriesChanged: number }>(
        `/api/events/quarantined/${id}/${kind}`,
        { method: "POST" },
      ),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["quarantine"] }),
  });
  return (
    <Page
      eyebrow="OBSERVABILITY / EVENT SAFETY"
      title="Quarantine"
      subtitle="Review events paused because repeated failures suggest a payload issue."
    >
      {q.isLoading ? (
        <Loading />
      ) : q.error ? (
        <ErrorState error={q.error} />
      ) : (
        <Card
          title="Quarantined events"
          hint="These events are paused until you release or discard them."
        >
          {q.data?.length ? (
            <div className="quarantine-list">
              {q.data.map((item) => (
                <article className="quarantine-row" key={item.id}>
                  <span className="quarantine-icon">
                    <ShieldAlert size={18} />
                  </span>
                  <div className="quarantine-main">
                    <b>{item.eventType}</b>
                    <code>{item.id}</code>
                    <p>{item.reason}</p>
                    <small>
                      Quarantined{" "}
                      {new Date(item.quarantinedAt).toLocaleString()}
                    </small>
                  </div>
                  <div className="quarantine-actions">
                    <button
                      className="button button-small button-ghost"
                      disabled={action.isPending}
                      onClick={() =>
                        action.mutate({ id: item.id, kind: "discard" })
                      }
                    >
                      <Trash2 size={13} /> Discard
                    </button>
                    <button
                      className="button button-small"
                      disabled={action.isPending}
                      onClick={() =>
                        action.mutate({ id: item.id, kind: "release" })
                      }
                    >
                      <RefreshCw size={13} /> Release
                    </button>
                  </div>
                </article>
              ))}
            </div>
          ) : (
            <Empty
              icon={<ShieldCheck />}
              title="Nothing in quarantine"
              text="Events that hit a permanent delivery failure will show up here."
            />
          )}
        </Card>
      )}
      {action.data && (
        <p className="inline-success">
          Action complete · {action.data.deliveriesChanged} deliveries updated
        </p>
      )}
    </Page>
  );
}
function DryRun() {
  const [url, setUrl] = useState("");
  const [ids, setIds] = useState("");
  const [eventType, setEventType] = useState("");
  const [secret, setSecret] = useState("");
  const mutation = useMutation({
    mutationFn: () =>
      api<{
        id: string;
        dryRunSecret: string;
        results: Array<{
          eventId: string;
          statusCode?: number;
          latencyMs: number;
          failureCategory?: string;
          suggestedFix?: string;
        }>;
      }>("/api/dry-runs", {
        method: "POST",
        body: body({
          testUrl: url,
          eventIds: ids.split(/[\s,]+/).filter(Boolean),
          eventType: eventType || null,
        }),
      }),
    onSuccess: (r) => setSecret(r.dryRunSecret),
  });
  return (
    <Page
      eyebrow="DEVELOPER TOOLS / SAFE TESTING"
      title="Dry run"
      subtitle="Send sample events to a test receiver without touching live delivery state."
    >
      <div className="dry-banner">
        <span>
          <FlaskConical size={17} />
        </span>
        <div>
          <b>Isolated by design</b>
          <p>
            Dry runs don’t modify real delivery attempts, circuit breakers, or
            rate limits. The test URL is still validated against private network
            access.
          </p>
        </div>
      </div>
      <div className="send-layout">
        <Card
          title="Configure a dry run"
          hint="Select event ids or filter by event type"
        >
          <form
            className="form-stack"
            onSubmit={(e) => {
              e.preventDefault();
              mutation.mutate();
            }}
          >
            <label className="field-label">
              Test receiver URL
              <input
                className="input"
                type="url"
                required
                placeholder="https://test.example.com/hook"
                value={url}
                onChange={(e) => setUrl(e.target.value)}
              />
            </label>
            <label className="field-label">
              Event IDs{" "}
              <span className="optional-label">
                comma or newline separated · up to 50
              </span>
              <textarea
                className="input"
                rows={3}
                value={ids}
                onChange={(e) => setIds(e.target.value)}
                placeholder="evt_…"
              />
            </label>
            <label className="field-label">
              Event type filter <span className="optional-label">optional</span>
              <input
                className="input"
                value={eventType}
                onChange={(e) => setEventType(e.target.value)}
                placeholder="order.created"
              />
            </label>
            {mutation.error && (
              <div className="form-error">{mutation.error.message}</div>
            )}
            <button className="button" disabled={mutation.isPending}>
              {mutation.isPending ? "Running dry run…" : "Run dry run"}{" "}
              <ArrowRight size={15} />
            </button>
          </form>
        </Card>
        <Card title="Latest report" hint="Results returned from the API">
          {mutation.data ? (
            <>
              <div className="dry-secret">
                <b>One-time verification secret</b>
                <div>
                  <code>{secret}</code>
                  <button
                    className="icon-button"
                    aria-label="Copy dry-run secret"
                    onClick={() => navigator.clipboard.writeText(secret)}
                  >
                    <Copy size={15} />
                  </button>
                </div>
              </div>
              <div className="result-list">
                {mutation.data.results.map((r) => (
                  <div className="result-row" key={r.eventId}>
                    <span>
                      <b>{r.eventId}</b>
                      <small>
                        {r.failureCategory
                          ? `${r.failureCategory} · ${r.suggestedFix ?? ""}`
                          : `${r.latencyMs} ms`}
                      </small>
                    </span>
                    <Status
                      value={
                        r.statusCode && r.statusCode < 400
                          ? "SUCCEEDED"
                          : (r.failureCategory ?? "FAILED")
                      }
                    />
                  </div>
                ))}
              </div>
            </>
          ) : (
            <Empty
              icon={<FileClock />}
              title="No report yet"
              text="Configure a receiver and run a safe delivery preview."
            />
          )}
        </Card>
      </div>
    </Page>
  );
}
function FailureInsights() {
  const endpoints = useQuery({
    queryKey: ["endpoints"],
    queryFn: () => api<Endpoint[]>("/api/endpoints"),
  });
  const [id, setId] = useState("");
  useEffect(() => {
    if (!id && endpoints.data?.[0]) setId(endpoints.data[0].id);
  }, [id, endpoints.data]);
  const from = new Date(Date.now() - 7 * 86_400_000).toISOString();
  const to = new Date().toISOString();
  const q = useQuery({
    queryKey: ["failure-breakdown", id, from.slice(0, 10)],
    queryFn: () =>
      api<{
        categories: Array<{ category: string; count: number }>;
        mostCommonCategory?: string;
        suggestedFix?: string;
      }>(
        `/api/endpoints/${id}/failure-breakdown?from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}`,
      ),
    enabled: !!id,
  });
  return (
    <Page
      eyebrow="OBSERVABILITY / DIAGNOSTICS"
      title="Failure insights"
      subtitle="Understand what failed and what to try next."
    >
      <div className="toolbar standalone-toolbar">
        <label className="field-label">
          Endpoint
          <select
            className="select"
            value={id}
            onChange={(e) => setId(e.target.value)}
          >
            <option value="">Choose endpoint</option>
            {endpoints.data?.map((ep) => (
              <option key={ep.id} value={ep.id}>
                {ep.description || ep.url}
              </option>
            ))}
          </select>
        </label>
        <span className="date-chip">
          <Clock3 size={14} /> Last 7 days
        </span>
      </div>
      {!id ? (
        <Empty
          icon={<Activity />}
          title="Select an endpoint"
          text="Add an endpoint before exploring failure patterns."
        />
      ) : q.isLoading ? (
        <Loading />
      ) : q.error ? (
        <ErrorState error={q.error} />
      ) : (
        <div className="detail-grid">
          <Card
            title="Failure categories"
            hint="Grouped by the platform classifier"
          >
            {q.data?.categories.length ? (
              <div className="category-list">
                {q.data.categories.map((c) => (
                  <div className="category-row" key={c.category}>
                    <span className="category-icon">
                      <Activity size={15} />
                    </span>
                    <b>{c.category}</b>
                    <div className="category-meter">
                      <i
                        style={{
                          width: `${Math.max(5, (c.count / Math.max(...(q.data!.categories.map((x) => x.count) || [1]))) * 100)}%`,
                        }}
                      />
                    </div>
                    <span className="mono">{c.count}</span>
                  </div>
                ))}
              </div>
            ) : (
              <Empty
                icon={<Check />}
                title="No failures in this window"
                text="That’s a good thing. There’s no failure pattern to report."
              />
            )}
          </Card>
          <Card
            title="Suggested next step"
            hint="Based on the most common category"
          >
            <div className="suggested-fix">
              <span className="suggest-icon">
                <Sparkles size={18} />
              </span>
              <div>
                <b>{q.data?.mostCommonCategory ?? "All clear"}</b>
                <p>
                  {q.data?.suggestedFix ??
                    "No changes needed. Deliveries are looking healthy."}
                </p>
              </div>
            </div>
          </Card>
        </div>
      )}
    </Page>
  );
}
function RequestBin() {
  const urlQuery = useQuery({
    queryKey: ["inbox-url"],
    queryFn: () => api<{ url: string }>("/api/inbox/url"),
  });
  const [selected, setSelected] = useState<string | null>(null);
  const [endpointId, setEndpointId] = useState("");
  const endpoints = useQuery({
    queryKey: ["endpoints"],
    queryFn: () => api<Endpoint[]>("/api/endpoints"),
  });
  const requests = useQuery({
    queryKey: ["inbox"],
    queryFn: () =>
      api<
        Array<{
          id: string;
          headers: Record<string, string>;
          body: string;
          receivedAt: string;
        }>
      >("/api/inbox?limit=50&offset=0"),
    refetchInterval: 5_000,
  });
  const current = requests.data?.find((r) => r.id === selected);
  const verify = useMutation({
    mutationFn: () =>
      api<{ valid: boolean; message: string }>(
        `/api/inbox/${selected}/verify`,
        { method: "POST", body: body({ endpointId }) },
      ),
  });
  return (
    <Page
      eyebrow="DEVELOPER TOOLS / REQUEST BIN"
      title="Request bin"
      subtitle="A private receiver for inspecting requests sent by your endpoints."
    >
      <div className="inbox-banner">
        <span>
          <Inbox size={17} />
        </span>
        <div>
          <b>Your personal test receiver</b>
          <p>
            Use this URL as an endpoint to safely inspect payloads, headers, and
            signatures.
          </p>
        </div>
        <div className="inbox-url">
          <code>{urlQuery.data?.url ?? "Loading receiver URL…"}</code>
          <button
            className="icon-button"
            aria-label="Copy inbox URL"
            onClick={() =>
              urlQuery.data && navigator.clipboard.writeText(urlQuery.data.url)
            }
          >
            <Copy size={15} />
          </button>
        </div>
      </div>
      <div className="inbox-layout">
        <Card
          title="Received requests"
          hint="Refreshes automatically"
          action={
            <button
              className="icon-button"
              aria-label="Refresh inbox"
              onClick={() => requests.refetch()}
            >
              <RefreshCw size={15} />
            </button>
          }
        >
          {requests.isLoading ? (
            <Loading />
          ) : requests.error ? (
            <ErrorState error={requests.error} />
          ) : requests.data?.length ? (
            <div className="inbox-request-list">
              {requests.data.map((r, index) => (
                <button
                  className={`inbox-request ${selected === r.id ? "inbox-selected" : ""}`}
                  key={r.id}
                  onClick={() => {
                    setSelected(r.id);
                    verify.reset();
                  }}
                >
                  <span className="request-method">POST</span>
                  <span className="request-info">
                    <b>Webhook request</b>
                    <small>
                      {timeAgo(r.receivedAt)} · {Object.keys(r.headers).length}{" "}
                      headers
                    </small>
                  </span>
                  <span className="request-seq">
                    #{String(requests.data!.length - index).padStart(2, "0")}
                  </span>
                </button>
              ))}
            </div>
          ) : (
            <Empty
              icon={<Inbox />}
              title="Waiting for a request"
              text="Send an event to the receiver URL above and it’ll appear here."
            />
          )}
        </Card>
        <Card
          title="Request detail"
          hint={
            current
              ? new Date(current.receivedAt).toLocaleString()
              : "Select a request to inspect it"
          }
        >
          {current ? (
            <div className="request-detail">
              <div className="request-detail-toolbar">
                <span className="method-pill">POST</span>
                <span className="request-path">{urlQuery.data?.url}</span>
              </div>
              <div className="detail-tabs">
                <span className="tab-current">Body</span>
                <span>
                  Headers <i>{Object.keys(current.headers).length}</i>
                </span>
              </div>
              <pre className="request-json">{formatJson(current.body)}</pre>
              <div className="header-list">
                {Object.entries(current.headers)
                  .slice(0, 12)
                  .map(([k, v]) => (
                    <div key={k}>
                      <span>{k}</span>
                      <code>{v}</code>
                    </div>
                  ))}
              </div>
              <div className="verify-box">
                <b>Verify signature</b>
                <div>
                  <select
                    className="select"
                    value={endpointId}
                    onChange={(e) => setEndpointId(e.target.value)}
                  >
                    <option value="">Choose sending endpoint</option>
                    {endpoints.data?.map((ep) => (
                      <option key={ep.id} value={ep.id}>
                        {ep.description || ep.url}
                      </option>
                    ))}
                  </select>
                  <button
                    className="button button-small"
                    disabled={!endpointId || verify.isPending}
                    onClick={() => verify.mutate()}
                  >
                    Verify
                  </button>
                </div>
                {verify.data && (
                  <p
                    className={verify.data.valid ? "verify-good" : "verify-bad"}
                  >
                    {verify.data.valid ? <Check size={14} /> : <X size={14} />}{" "}
                    {verify.data.message}
                  </p>
                )}
              </div>
            </div>
          ) : (
            <Empty
              icon={<ArrowLeft />}
              title="Choose a request"
              text="Pick a captured request from the list to see its body and headers."
            />
          )}
        </Card>
      </div>
    </Page>
  );
}
function formatJson(value: string) {
  try {
    return JSON.stringify(JSON.parse(value), null, 2);
  } catch {
    return value;
  }
}
function Settings() {
  const inbox = useQuery({
    queryKey: ["inbox-url"],
    queryFn: () => api<{ url: string }>("/api/inbox/url"),
  });
  const [copied, setCopied] = useState(false);
  const key = getApiKey();
  return (
    <Page
      eyebrow="DEVELOPER TOOLS / WORKSPACE"
      title="Settings"
      subtitle="Manage the security details and developer settings for this workspace."
    >
      <div className="settings-grid">
        <Card title="Workspace profile" hint="Tenant information">
          <div className="settings-profile">
            <span className="settings-avatar">D</span>
            <div>
              <b>Workspace</b>
              <small>Authenticated tenant</small>
            </div>
            <Status value="ACTIVE" />
          </div>
          <div className="detail-lines">
            <DetailLine label="Workspace ID" value="Available through API" />
            <DetailLine label="Plan" value="Free demo" />
            <DetailLine
              label="Demo expiry"
              value={
                sessionStorage.getItem(demoExpiry)
                  ? new Date(
                      sessionStorage.getItem(demoExpiry)!,
                    ).toLocaleString()
                  : "No demo expiry recorded"
              }
            />
          </div>
        </Card>
        <Card
          title="API access"
          hint="The key is stored in this tab’s session storage"
        >
          <div className="key-preview">
            <KeyRound size={17} />
            <code>{key.slice(0, 7)}••••••••••••••••</code>
            <span className="key-status">
              <i /> Active
            </span>
          </div>
          <div className="notice notice-muted">
            <ShieldCheck size={15} /> Your full API key is only shown when the
            workspace is created. Create a new demo workspace if you need
            another key.
          </div>
          <button
            className="button button-ghost"
            onClick={() => {
              clearApiKey();
              sessionStorage.removeItem(demoExpiry);
              window.location.assign("/");
            }}
          >
            <LogOut size={14} /> Sign out
          </button>
        </Card>
        <Card
          title="Request bin"
          hint="Use the inbox to test integrations without deploying a receiver"
        >
          <div className="settings-inbox">
            <Inbox size={18} />
            <code>{inbox.data?.url ?? "Loading…"}</code>
            <button
              className="icon-button"
              aria-label="Copy request bin URL"
              onClick={() => {
                if (inbox.data) {
                  navigator.clipboard.writeText(inbox.data.url);
                  setCopied(true);
                  window.setTimeout(() => setCopied(false), 1600);
                }
              }}
            >
              {copied ? <Check size={15} /> : <Copy size={15} />}
            </button>
          </div>
          <p className="settings-note">
            Requests are scoped to this tenant. The inbox retains a short recent
            history for debugging.
          </p>
        </Card>
        <Card title="Appearance" hint="Choose a comfortable workspace theme">
          <ThemeSettings />
        </Card>
      </div>
    </Page>
  );
}
function ThemeSettings() {
  const [theme, setTheme] = useState(
    localStorage.getItem("dakiya.theme") ?? "light",
  );
  const update = (next: string) => {
    setTheme(next);
    localStorage.setItem("dakiya.theme", next);
    window.dispatchEvent(
      new CustomEvent("dakiya-theme-change", { detail: next }),
    );
  };
  return (
    <label className="settings-theme-select">
      Theme preference
      <select
        className="select"
        aria-label="Theme preference"
        value={theme}
        onChange={(event) => update(event.target.value)}
      >
        <option value="light">Light</option>
        <option value="dark">Dark</option>
        <option value="system">System</option>
      </select>
    </label>
  );
}
