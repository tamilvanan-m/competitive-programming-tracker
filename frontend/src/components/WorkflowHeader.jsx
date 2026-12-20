import { Moon, Sun, Terminal } from "lucide-react";

const STEPS = [
  { id: "home", label: "Home" },
  { id: "services", label: "Services" },
  { id: "upload", label: "Upload & Setup" },
  { id: "preview-progress", label: "Preview & Fetch Progress" },
  { id: "results", label: "Results" },
];

export function WorkflowHeader({
  activeStep,
  onSelectStep,
  enabledSteps,
  runningSteps,
  theme,
  onToggleTheme,
}) {
  return (
    <header className="sticky top-0 z-40 border-b border-outline-variant bg-card/90 backdrop-blur-md">
      <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-4 px-4 md:px-6">
        <button
          type="button"
          onClick={() => onSelectStep("home")}
          className="flex shrink-0 items-center gap-2.5 rounded-lg text-left focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
        >
          <span className="inline-flex h-9 w-9 items-center justify-center rounded-xl bg-primary text-on-primary shadow-sm">
            <Terminal className="h-5 w-5" aria-hidden="true" />
          </span>
          <span className="font-headline text-base font-bold tracking-tight text-ink">CP Tracker</span>
        </button>

        {/* Desktop nav: Home & Services first, workflow steps after */}
        <nav
          aria-label="Workflow steps"
          className="hidden md:flex items-center gap-1 rounded-xl border border-outline-variant bg-surface-low p-1"
        >
          {STEPS.map((step) => {
            const isActive = activeStep === step.id;
            const isEnabled = Boolean(enabledSteps[step.id]);
            const isRunning = Boolean(runningSteps[step.id]);

            return (
              <button
                key={step.id}
                type="button"
                disabled={!isEnabled}
                aria-current={isActive ? "page" : undefined}
                aria-disabled={!isEnabled || undefined}
                onClick={() => isEnabled && onSelectStep(step.id)}
                className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold whitespace-nowrap transition-colors duration-150 focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary disabled:cursor-not-allowed disabled:opacity-40 ${
                  isActive
                    ? "bg-primary text-on-primary shadow-sm"
                    : "text-ink-muted hover:bg-surface-container hover:text-ink"
                }`}
              >
                {isRunning ? (
                  <span
                    className={`inline-block h-1.5 w-1.5 rounded-full animate-pulse ${
                      isActive ? "bg-on-primary" : "bg-primary"
                    }`}
                    aria-hidden="true"
                  />
                ) : null}
                <span>{step.label}</span>
              </button>
            );
          })}
        </nav>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={onToggleTheme}
            aria-label={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
            title={theme === "dark" ? "Light mode" : "Dark mode"}
            className="inline-flex h-9 w-9 items-center justify-center rounded-xl border border-outline-variant bg-surface-low text-ink-muted transition-colors hover:border-primary hover:bg-primary-tint hover:text-on-primary-tint focus-visible:outline focus-visible:outline-2 focus-visible:outline-primary"
          >
            {theme === "dark" ? (
              <Sun className="h-4 w-4" aria-hidden="true" />
            ) : (
              <Moon className="h-4 w-4" aria-hidden="true" />
            )}
          </button>
        </div>
      </div>

      {/* Mobile Navigation Pill Strip */}
      <nav
        aria-label="Mobile workflow steps"
        className="flex md:hidden items-center justify-start sm:justify-center gap-1.5 overflow-x-auto border-t border-outline-variant px-3 py-2"
      >
        {STEPS.map((step) => {
          const isActive = activeStep === step.id;
          const isEnabled = Boolean(enabledSteps[step.id]);
          const isRunning = Boolean(runningSteps[step.id]);
          return (
            <button
              key={step.id}
              type="button"
              disabled={!isEnabled}
              aria-current={isActive ? "page" : undefined}
              aria-disabled={!isEnabled || undefined}
              onClick={() => isEnabled && onSelectStep(step.id)}
              className={`shrink-0 inline-flex items-center gap-1 rounded-full px-2.5 py-1.5 text-[11px] sm:px-3.5 sm:text-xs font-semibold whitespace-nowrap transition-colors disabled:cursor-not-allowed disabled:opacity-40 ${
                isActive ? "bg-primary text-on-primary" : "bg-surface-low text-ink-muted"
              }`}
            >
              {isRunning ? (
                <span
                  className={`inline-block h-1.5 w-1.5 rounded-full animate-pulse ${
                    isActive ? "bg-on-primary" : "bg-primary"
                  }`}
                  aria-hidden="true"
                />
              ) : null}
              <span>{step.label}</span>
            </button>
          );
        })}
      </nav>
    </header>
  );
}
