/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{js,jsx}"],
  theme: {
    extend: {
      colors: {
        canvas: "#FAF8FF",
        "surface-low": "#F3F3FE",
        "surface-mid": "#EDEDF9",
        "surface-high": "#E7E7F3",
        "surface-variant": "#DFE1F4",
        ink: "#191B23",
        "ink-muted": "#434655",
        outline: "#737686",
        "outline-variant": "#C3C6D7",
        brand: {
          DEFAULT: "#004AC6",
          container: "#2563EB",
          tint: "#EEF0FF",
          "on-tint": "#003EA8",
        },
        status: {
          success: "#15803D",
          "success-bg": "#DCFCE7",
          "success-ink": "#14532D",
          warning: "#B45309",
          "warning-bg": "#FEF3C7",
          "warning-ink": "#78350F",
          info: "#0369A1",
          "info-bg": "#E0F2FE",
          "info-ink": "#0C4A6E",
          error: "#BA1A1A",
          "error-bg": "#FFDAD6",
          "error-ink": "#93000A",
        },
        rank: {
          gold: "#FEF08A",
          "gold-ink": "#713F12",
          silver: "#E2E8F0",
          "silver-ink": "#1E293B",
          bronze: "#FED7AA",
          "bronze-ink": "#7C2D12",
        },
      },
      fontFamily: {
        display: ['"Wix Madefor Display"', "system-ui", "sans-serif"],
        sans: ['"Instrument Sans"', "system-ui", "sans-serif"],
        mono: ['"Source Code Pro"', "ui-monospace", "monospace"],
      },
      boxShadow: {
        card: "0 1px 3px rgba(25, 27, 35, 0.04)",
      },
    },
  },
  plugins: [],
};
