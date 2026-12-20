import { BarChart3, Download, Moon, Sun } from "lucide-react";

const TABS = [
  { id: "students", label: "Students" },
  { id: "contest", label: "Contest" },
  { id: "date", label: "Particular Date", cfOnly: true },
  { id: "range", label: "Date Range", cfOnly: true },
  { id: "ranking", label: "Ranking" },
];

export function TopNav({
  activeView,
  onSelectView,
  selectedPlatforms,
  theme,
  onToggleTheme,
  studentCount,
  runningByView,
}) {
  const hasCF = selectedPlatforms.includes("Codeforces");
  const hasOther = selectedPlatforms.some((p) => p !== "Codeforces");

  function renderChip(tab) {
    if (!tab.cfOnly) return null;
    if (!hasCF) {
      return (
        <span className="ml-1.5 rounded bg-elevated px-1.5 py-0.5 text-[10px] font-semibold uppercase tracking-wide text-ink-subtle">
          Off
        </span>
      );
    }
    if (hasOther) {
      return (
        <span className="ml-1.5 rounded border border-cf/30 bg-cf/15 px-1.5 py-0.5 text-[10px] font-semibold uppercase tracking-wide text-cf">
          CF Only
        </span>
      );
    }
    return null;
  }

  return (
    <header className="sticky top-0 z-30 border-b border-line bg-canvas/90 backdrop-blur-md">
      <div className="mx-auto max-w-7xl px-4 sm:px-6">
        {/* Top Row: Brand + Right Actions */}
        <div className="flex h-14 items-center justify-between gap-3">
          <button
            type="button"
            onClick={() => onSelectView("students")}
            className="flex items-center gap-2.5 rounded-lg text-left focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-lime-accent"
          >
            <span className="inline-flex h-8 w-8 items-center justify-center rounded-lg bg-lime-accent/15 text-lime-text border border-lime-accent/30">
              <BarChart3 className="h-4 w-4" aria-hidden="true" />
            </span>
            <span className="font-display text-base font-bold tracking-tight text-ink">CP Tracker</span>
          </button>

          <div className="flex items-center gap-2">
            {studentCount > 0 ? (
              <span className="hidden sm:inline-flex items-center gap-1.5 rounded-full border border-status-warning/30 bg-status-warning-bg px-2.5 py-1 font-mono text-xs font-semibold text-status-warning-ink tabular-nums">
                {studentCount} students
              </span>
            ) : null}

            <a
              href="/api/sample-template"
              className="cp-btn-secondary hidden sm:inline-flex px-3 py-1.5 text-xs"
              title="Download sample .xlsx workbook format"
            >
              <Download className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Template .xlsx</span>
            </a>

            <button
              type="button"
              onClick={onToggleTheme}
              aria-label={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
              title={theme === "dark" ? "Light mode" : "Night mode"}
              className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-line-strong bg-surface text-ink-muted transition hover:bg-elevated hover:text-ink focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-lime-accent"
            >
              {theme === "dark" ? (
                <Sun className="h-4 w-4" aria-hidden="true" />
              ) : (
                <Moon className="h-4 w-4" aria-hidden="true" />
              )}
            </button>
          </div>
        </div>

        {/* Navigation Strip (Desktop + Mobile scrollable pills) */}
        <nav aria-label="Workspace views" className="-mb-px flex items-center gap-1 overflow-x-auto pb-2 sm:pb-0">
          {TABS.map((tab) => {
            const isActive = activeView === tab.id;
            const isRunning = Boolean(runningByView?.[tab.id]);
            return (
              <button
                key={tab.id}
                type="button"
                aria-current={isActive ? "page" : undefined}
                onClick={() => onSelectView(tab.id)}
                className={`relative shrink-0 inline-flex items-center whitespace-nowrap rounded-lg sm:rounded-none sm:rounded-t-lg px-3 py-2 text-sm font-medium transition duration-150 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-[-2px] focus-visible:outline-lime-accent ${
                  isActive
                    ? "bg-elevated text-ink sm:bg-transparent sm:text-ink"
                    : "text-ink-muted hover:bg-elevated/60 hover:text-ink sm:hover:bg-transparent"
                }`}
              >
                {isRunning ? (
                  <span
                    className="mr-1.5 inline-block h-1.5 w-1.5 rounded-full bg-lime-accent animate-pulse"
                    aria-label="Running"
                  />
                ) : null}
                <span>{tab.label}</span>
                {renderChip(tab)}
                {isActive ? (
                  <span
                    className="hidden sm:block absolute inset-x-2 bottom-0 h-0.5 rounded-full bg-lime-accent"
                    aria-hidden="true"
                  />
                ) : null}
              </button>
            );
          })}
        </nav>
      </div>
    </header>
  );
}
