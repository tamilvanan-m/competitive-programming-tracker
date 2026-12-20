import { motion } from "framer-motion";
import { ArrowRight, Check, Minus, Sparkles, Terminal, X } from "lucide-react";

const PLATFORM_CARDS = [
  { name: "Codeforces", borderClass: "border-l-[#2563EB]" },
  { name: "LeetCode", borderClass: "border-l-[#D97706]" },
  { name: "CodeChef", borderClass: "border-l-[#7C4A2D]" },
];

const REPORTS = [
  {
    num: "1",
    title: "Contest",
    subtitle: "Single contest standings",
    description:
      "Pick an IST date, choose one contest per platform, and see who attended and how many problems each student solved.",
    support: "All three platforms",
  },
  {
    num: "2",
    title: "Particular Date",
    subtitle: "Lab session submissions",
    description:
      "See what each student submitted on one IST date — built for checking a lab session.",
    support: "Codeforces only",
  },
  {
    num: "3",
    title: "Date Range",
    subtitle: "Weekly or monthly activity",
    description:
      "Count activity between two IST dates for weekly or monthly reviews.",
    support: "Codeforces only",
  },
  {
    num: "4",
    title: "Ranking",
    subtitle: "Batch rating & solved rank",
    description:
      "Rank the batch by rating scaled to 100 and averaged across platforms, or by problems solved.",
    support: "All three platforms",
  },
];

const MATRIX_COLUMNS = [
  { key: "contest", label: "Contest (IST)" },
  { key: "particularDate", label: "Particular Date (IST)" },
  { key: "dateRange", label: "Date Range (IST)" },
  { key: "rating", label: "Ranking: Rating (scaled /100)" },
  { key: "allTimeSolved", label: "Ranking: All-time Solved" },
  { key: "dateRangeSolved", label: "Ranking: Date Range Solved" },
];

const MATRIX_ROWS = [
  {
    selection: "Codeforces only",
    note: "2.1s per request. Full feature set enabled.",
    values: {
      contest: { type: "yes", text: "Attended + Solved" },
      particularDate: { type: "yes", text: "Yes" },
      dateRange: { type: "yes", text: "Yes" },
      rating: { type: "yes", text: "Single tab" },
      allTimeSolved: { type: "yes", text: "Single tab" },
      dateRangeSolved: { type: "yes", text: "Yes" },
    },
  },
  {
    selection: "LeetCode only",
    note: "1.0s per request. Shows an Incomplete chip when cut off by LeetCode's 20-submission history cap.",
    values: {
      contest: { type: "yes", text: "Attended + Solved" },
      particularDate: { type: "no", text: "Not available" },
      dateRange: { type: "no", text: "Not available" },
      rating: { type: "yes", text: "Single tab" },
      allTimeSolved: { type: "yes", text: "Single tab" },
      dateRangeSolved: { type: "no", text: "Not available" },
    },
  },
  {
    selection: "CodeChef only",
    note: "Polite pacing of 2.5s + 0.5s jitter, with 10s / 30s / 60s backoff when blocked.",
    values: {
      contest: { type: "yes", text: "Attended + Solved" },
      particularDate: { type: "no", text: "Not available" },
      dateRange: { type: "no", text: "Not available" },
      rating: { type: "yes", text: "Single tab" },
      allTimeSolved: { type: "yes", text: "Single tab" },
      dateRangeSolved: { type: "no", text: "Not available" },
    },
  },
  {
    selection: "LeetCode + CodeChef",
    note: "Two progress cards run in parallel. Ranking scales and averages both platforms.",
    values: {
      contest: { type: "yes", text: "One selector per platform" },
      particularDate: { type: "no", text: "Not available" },
      dateRange: { type: "no", text: "Not available" },
      rating: { type: "yes", text: "Combined + platform tabs" },
      allTimeSolved: { type: "yes", text: "Combined + platform tabs" },
      dateRangeSolved: { type: "no", text: "Not available" },
    },
  },
  {
    selection: "Codeforces + LeetCode, Codeforces + CodeChef, or all three",
    note: "Parallel queue cards show Done / Blocked / Remaining, with independent retries per platform.",
    values: {
      contest: { type: "yes", text: "One selector per platform" },
      particularDate: { type: "partial", text: "Codeforces only" },
      dateRange: { type: "partial", text: "Codeforces only" },
      rating: { type: "yes", text: "Combined + platform tabs" },
      allTimeSolved: { type: "yes", text: "Combined + platform tabs" },
      dateRangeSolved: { type: "partial", text: "Only when narrowed to Codeforces" },
    },
  },
];

const PACING_CARDS = [
  {
    name: "Codeforces",
    borderClass: "border-l-[#2563EB]",
    rate: "2.1s per request",
    description:
      "Full feature set: contests, a particular date, date ranges and every ranking metric.",
  },
  {
    name: "LeetCode",
    borderClass: "border-l-[#D97706]",
    rate: "1.0s per request",
    description:
      "Shows an Incomplete chip when a lookup is cut off by LeetCode's 20-submission history cap.",
  },
  {
    name: "CodeChef",
    borderClass: "border-l-[#7C4A2D]",
    rate: "2.5s + 0.5s jitter",
    description: "Backs off 10s, 30s, then 60s when a request is blocked.",
  },
];

function MatrixStatus({ cell }) {
  if (cell.type === "yes") {
    return (
      <span className="inline-flex items-start gap-1.5 text-xs font-medium text-ink">
        <Check className="mt-0.5 h-3.5 w-3.5 shrink-0 text-success" aria-hidden="true" />
        <span>{cell.text}</span>
      </span>
    );
  }
  if (cell.type === "partial") {
    return (
      <span className="inline-flex items-start gap-1.5 text-xs font-medium text-ink">
        <Minus className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" aria-hidden="true" />
        <span>{cell.text}</span>
      </span>
    );
  }
  return (
    <span className="inline-flex items-start gap-1.5 text-xs text-ink-subtle">
      <X className="mt-0.5 h-3.5 w-3.5 shrink-0 text-ink-subtle/70" aria-hidden="true" />
      <span>{cell.text}</span>
    </span>
  );
}

export function ServicesView({ onNavigate }) {
  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="flex flex-col"
    >
      {/* 1. Page Intro Header */}
      <section className="border-b border-outline-variant bg-surface-low">
        <div className="mx-auto max-w-6xl px-4 py-14 sm:px-6 md:py-16">
          <p className="font-mono text-xs font-semibold uppercase tracking-[0.14em] text-primary">
            Services
          </p>
          <h1 className="mt-2 font-display text-4xl font-bold tracking-tight text-ink md:text-5xl">
            Four reports, three platforms
          </h1>
          <p className="mt-4 max-w-2xl text-base leading-relaxed text-ink-muted sm:text-lg">
            Choose the platforms your students use and the question you want
            answered. CP Tracker adapts the options to what each platform can
            actually provide.
          </p>
        </div>
      </section>

      {/* 2. 20 Contest Details Highlight Banner */}
      <section className="bg-canvas">
        <div className="mx-auto max-w-6xl px-4 pt-14 sm:px-6 md:pt-16">
          <div className="cp-elevated-card relative overflow-hidden rounded-2xl bg-primary dark:bg-[#1D4ED8] px-6 py-10 text-white sm:px-10 md:py-12">
            {/* Oversized faint watermark */}
            <span
              aria-hidden="true"
              className="pointer-events-none select-none absolute -top-10 right-6 font-display text-[11rem] font-extrabold leading-none text-white/10 sm:text-[14rem]"
            >
              20
            </span>

            <div className="relative grid grid-cols-1 gap-8 lg:grid-cols-12 lg:items-center">
              <div className="lg:col-span-6">
                <span className="inline-flex items-center gap-1.5 rounded-full bg-white/15 px-3 py-1 font-mono text-[11px] font-semibold uppercase tracking-[0.12em] text-white">
                  <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>One Click</span>
                </span>
                <h2 className="mt-4 font-display text-3xl font-bold leading-tight tracking-tight text-white sm:text-4xl">
                  20 contest details per platform, in one click
                </h2>
                <p className="mt-3 max-w-lg text-sm leading-relaxed text-white/85 sm:text-base">
                  No picking contests one by one. Press once and CP Tracker pulls
                  the details of 20 contests for every platform you selected.
                </p>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3 lg:col-span-6">
                {PLATFORM_CARDS.map((p) => (
                  <div
                    key={p.name}
                    className="flex flex-col rounded-xl bg-white px-5 py-5 text-[#191B23] shadow-sm"
                  >
                    <span
                      className={`inline-flex self-start items-center rounded-sm border border-[#D2D5E3] border-l-4 ${p.borderClass} bg-white px-2 py-0.5 text-[11px] font-semibold text-[#191B23]`}
                    >
                      {p.name}
                    </span>
                    <span className="mt-4 font-display text-4xl font-extrabold leading-none text-[#004AC6] tabular-nums">
                      20
                    </span>
                    <span className="mt-1.5 text-xs font-medium text-[#434655]">
                      contest details
                    </span>
                  </div>
                ))}
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* 3. The Reports Section */}
      <section className="bg-canvas">
        <div className="mx-auto max-w-6xl px-4 py-14 sm:px-6 md:py-20">
          <h2 className="font-display text-2xl font-bold tracking-tight text-ink sm:text-3xl">
            The reports
          </h2>

          <div className="mt-7 grid grid-cols-1 gap-4 md:grid-cols-2">
            {REPORTS.map((report) => (
              <article
                key={report.num}
                className="flex items-start gap-4 rounded-xl border border-outline-variant bg-card p-6 shadow-card"
              >
                <span className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-primary-tint font-mono text-sm font-bold text-primary">
                  {report.num}
                </span>
                <div className="min-w-0 flex-1">
                  <h3 className="font-display text-lg font-bold text-ink">
                    {report.title}
                  </h3>
                  <p className="mt-0.5 text-xs font-semibold text-primary">
                    {report.subtitle}
                  </p>
                  <p className="mt-2.5 text-sm leading-relaxed text-ink-muted">
                    {report.description}
                  </p>
                  <p className="mt-4 font-mono text-xs font-medium text-ink-subtle">
                    {report.support}
                  </p>
                </div>
              </article>
            ))}
          </div>
        </div>
      </section>

      {/* 4. What Each Selection Supports (Capability Matrix) */}
      <section className="border-y border-outline-variant bg-surface-low">
        <div className="mx-auto max-w-6xl px-4 py-14 sm:px-6 md:py-20">
          <h2 className="font-display text-2xl font-bold tracking-tight text-ink sm:text-3xl">
            What each selection supports
          </h2>
          <p className="mt-2 max-w-2xl text-sm leading-relaxed text-ink-muted sm:text-base">
            Date-based reports run on Codeforces submissions. When Codeforces is
            selected alongside the others, date queries use Codeforces and skip
            LeetCode and CodeChef.
          </p>

          {/* Desktop Comparison Table */}
          <div className="mt-8 hidden overflow-x-auto rounded-xl border border-outline-variant bg-card shadow-card lg:block">
            <table className="w-full min-w-[900px] border-collapse text-left">
              <thead>
                <tr className="border-b border-outline-variant bg-surface-container/70">
                  <th className="w-[240px] px-4 py-3 text-xs font-semibold text-ink">
                    Selection
                  </th>
                  {MATRIX_COLUMNS.map((col) => (
                    <th
                      key={col.key}
                      className="px-3.5 py-3 text-xs font-semibold text-ink"
                    >
                      {col.label}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody className="divide-y divide-outline-variant">
                {MATRIX_ROWS.map((row) => (
                  <tr key={row.selection} className="align-top">
                    <td className="px-4 py-4">
                      <p className="text-sm font-semibold text-ink">
                        {row.selection}
                      </p>
                      <p className="mt-1 text-xs leading-relaxed text-ink-muted">
                        {row.note}
                      </p>
                    </td>
                    {MATRIX_COLUMNS.map((col) => (
                      <td key={col.key} className="px-3.5 py-4">
                        <MatrixStatus cell={row.values[col.key]} />
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Mobile / Tablet Stacked Cards */}
          <div className="mt-8 grid grid-cols-1 gap-4 lg:hidden">
            {MATRIX_ROWS.map((row) => (
              <article
                key={row.selection}
                className="rounded-xl border border-outline-variant bg-card p-5 shadow-sm"
              >
                <h3 className="text-sm font-bold text-ink">{row.selection}</h3>
                <p className="mt-1 text-xs leading-relaxed text-ink-muted">
                  {row.note}
                </p>
                <dl className="mt-4 divide-y divide-outline-variant border-t border-outline-variant">
                  {MATRIX_COLUMNS.map((col) => (
                    <div
                      key={col.key}
                      className="flex items-start justify-between gap-4 py-2.5"
                    >
                      <dt className="text-xs font-medium text-ink-muted">
                        {col.label}
                      </dt>
                      <dd className="text-right shrink-0">
                        <MatrixStatus cell={row.values[col.key]} />
                      </dd>
                    </div>
                  ))}
                </dl>
              </article>
            ))}
          </div>
        </div>
      </section>

      {/* 5. Pacing Per Platform & Bottom CTA */}
      <section className="bg-canvas">
        <div className="mx-auto max-w-6xl px-4 py-14 sm:px-6 md:py-20">
          <h2 className="font-display text-2xl font-bold tracking-tight text-ink sm:text-3xl">
            Pacing per platform
          </h2>
          <p className="mt-2 text-sm text-ink-muted sm:text-base">
            Each platform runs in its own queue at its own speed, with separate
            retries.
          </p>

          <div className="mt-7 grid grid-cols-1 gap-4 md:grid-cols-3">
            {PACING_CARDS.map((card) => (
              <article
                key={card.name}
                className="rounded-xl border border-outline-variant bg-card p-6 shadow-card"
              >
                <span
                  className={`inline-flex items-center rounded-sm border border-outline-variant border-l-4 ${card.borderClass} bg-card px-2.5 py-0.5 text-xs font-semibold text-ink`}
                >
                  {card.name}
                </span>
                <p className="mt-4 font-mono text-2xl font-semibold tracking-tight text-ink">
                  {card.rate}
                </p>
                <p className="mt-2.5 text-sm leading-relaxed text-ink-muted">
                  {card.description}
                </p>
              </article>
            ))}
          </div>

          <div className="mt-12 flex flex-col items-start justify-between gap-5 rounded-2xl border border-outline-variant bg-surface-low px-6 py-8 sm:px-10 md:flex-row md:items-center">
            <div>
              <h3 className="font-display text-xl font-bold text-ink sm:text-2xl">
                Have a batch in mind?
              </h3>
              <p className="mt-1 text-sm text-ink-muted">
                Upload your spreadsheet and choose the platforms and reports you
                need.
              </p>
            </div>
            <button
              type="button"
              onClick={() => onNavigate("upload")}
              className="inline-flex h-10 shrink-0 items-center justify-center gap-2 rounded-md bg-primary px-6 text-sm font-semibold text-on-primary shadow-sm transition-colors hover:bg-primary-container hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
            >
              <span>Start tracking</span>
              <ArrowRight className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
        </div>
      </section>

      {/* Footer matching reference site */}
      <footer className="border-t border-outline-variant bg-surface-low">
        <div className="mx-auto flex max-w-6xl flex-col gap-5 px-4 py-9 sm:px-6 md:flex-row md:items-center md:justify-between">
          <div className="flex flex-wrap items-center gap-2.5 text-sm">
            <span className="inline-flex h-7 w-7 items-center justify-center rounded-md bg-primary text-on-primary">
              <Terminal className="h-4 w-4" aria-hidden="true" />
            </span>
            <span className="font-display font-bold text-ink">CP Tracker</span>
            <span className="text-ink-muted">
              <span className="hidden sm:inline">&middot; </span>Codeforces, LeetCode and CodeChef in one report
            </span>
          </div>

          <nav aria-label="Footer" className="flex flex-wrap items-center gap-5 text-sm font-medium text-ink-muted">
            <button
              type="button"
              onClick={() => onNavigate("home")}
              className="transition-colors hover:text-ink"
            >
              Home
            </button>
            <button
              type="button"
              onClick={() => onNavigate("services")}
              className="transition-colors hover:text-ink"
            >
              Services
            </button>
            <button
              type="button"
              onClick={() => onNavigate("upload")}
              className="transition-colors hover:text-ink"
            >
              Upload &amp; Setup
            </button>
          </nav>
        </div>
      </footer>
    </motion.div>
  );
}
