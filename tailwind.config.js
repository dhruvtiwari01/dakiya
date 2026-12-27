/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{ts,tsx}"],
  theme: {
    extend: {
      colors: {
        ink: "#0c0d10",
        panel: "#14161b",
        line: "#252831",
        muted: "#8b909c",
        lime: "#c5f467",
        cyan: "#74dce8",
        coral: "#ff806b",
      },
      fontFamily: {
        sans: ["DM Sans Variable", "sans-serif"],
        mono: ["IBM Plex Mono", "monospace"],
      },
      boxShadow: { glow: "0 0 32px rgb(197 244 103 / 10%)" },
    },
  },
  plugins: [],
};
