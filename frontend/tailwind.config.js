/** @type {import('tailwindcss').Config} */
export default {
  darkMode: "class",
  content: ["./index.html", "./src/**/*.{js,jsx}"],
  theme: {
    extend: {
      colors: {
        canvas: "rgb(var(--bg-canvas) / <alpha-value>)",
        card: "rgb(var(--bg-card) / <alpha-value>)",
        "surface-low": "rgb(var(--bg-low) / <alpha-value>)",
        "surface-container": "rgb(var(--bg-container) / <alpha-value>)",
        "surface-high": "rgb(var(--bg-high) / <alpha-value>)",
        "surface-highest": "rgb(var(--bg-highest) / <alpha-value>)",
        outline: "rgb(var(--border-strong) / <alpha-value>)",
        "outline-variant": "rgb(var(--border-subtle) / <alpha-value>)",

        ink: "rgb(var(--text-primary) / <alpha-value>)",
        "ink-muted": "rgb(var(--text-muted) / <alpha-value>)",
        "ink-subtle": "rgb(var(--text-subtle) / <alpha-value>)",

        primary: "rgb(var(--primary) / <alpha-value>)",
        "on-primary": "rgb(var(--on-primary) / <alpha-value>)",
        "primary-container": "rgb(var(--primary-container) / <alpha-value>)",
        "primary-tint": "rgb(var(--primary-tint) / <alpha-value>)",
        "on-primary-tint": "rgb(var(--on-primary-tint) / <alpha-value>)",

        tertiary: "rgb(var(--tertiary) / <alpha-value>)",
        "tertiary-container": "rgb(var(--tertiary-container) / <alpha-value>)",
        "on-tertiary-container": "rgb(var(--on-tertiary-container) / <alpha-value>)",

        success: "rgb(var(--success) / <alpha-value>)",
        "success-container": "rgb(var(--success-container) / <alpha-value>)",
        "on-success-container": "rgb(var(--on-success-container) / <alpha-value>)",

        warning: "rgb(var(--warning) / <alpha-value>)",
        "warning-container": "rgb(var(--warning-container) / <alpha-value>)",
        "on-warning-container": "rgb(var(--on-warning-container) / <alpha-value>)",

        info: "rgb(var(--info) / <alpha-value>)",
        "info-container": "rgb(var(--info-container) / <alpha-value>)",
        "on-info-container": "rgb(var(--on-info-container) / <alpha-value>)",

        error: "rgb(var(--error) / <alpha-value>)",
        "error-container": "rgb(var(--error-container) / <alpha-value>)",
        "on-error-container": "rgb(var(--on-error-container) / <alpha-value>)",

        "rank-gold": "#FEF08A",
        "on-rank-gold": "#713F12",
        "rank-silver": "#E2E8F0",
        "on-rank-silver": "#1E293B",
        "rank-bronze": "#FED7AA",
        "on-rank-bronze": "#7C2D12",
      },
      fontFamily: {
        display: ['"Wix Madefor Display"', "sans-serif"],
        headline: ['"Wix Madefor Display"', "sans-serif"],
        title: ['"Instrument Sans"', "sans-serif"],
        body: ['"Instrument Sans"', "sans-serif"],
        mono: ['"Source Code Pro"', "monospace"],
      },
      boxShadow: {
        card: "var(--shadow-card)",
      },
    },
  },
  plugins: [],
};
