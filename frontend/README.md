# Dakiya frontend

The browser console is a Vite, React, and TypeScript application. Run these commands from `frontend/`:

```sh
npm ci
npm run dev
```

Create a production bundle with `npm run build` and run the Vitest suite with `npm test`. Local API calls use the Vite proxy to `http://localhost:8080`; copy `.env.example` to `.env.local` to change the proxy target or set a direct `VITE_API_BASE_URL`.
