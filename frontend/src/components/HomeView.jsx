import { motion } from "framer-motion";
import {
  ArrowRight,
  CalendarDays,
  FileSpreadsheet,
  LockOpen,
  ServerOff,
  Terminal,
} from "lucide-react";

const PLATFORMS = [
  { name: "Codeforces", borderClass: "border-l-[#2563EB]" },
  { name: "LeetCode", borderClass: "border-l-[#D97706]" },
  { name: "CodeChef", borderClass: "border-l-[#7C4A2D]" },
];

const FIVE_STEPS = [
  {
    num: "1",
    title: "Upload",
    description: "Drop in the class .xlsx, pick platforms and a report.",
    tinted: true,
  },
  {
    num: "2",
    title: "Preview",
    description: "Check every student and handle before anything is fetched.",
    tinted: false,
  },
  {
    num: "3",
    title: "Progress",
    description: "Each platform runs in its own queue, with retries.",
    tinted: true,
  },
  {
    num: "4",
    title: "Results",
    description: "Filter by status and download the updated spreadsheet.",
    tinted: false,
  },
  {
    num: "5",
    title: "Ranking",
    description: "Rank the batch by rating or problems solved.",
    tinted: true,
  },
];

const PILLARS = [
  {
    icon: LockOpen,
    title: "No login",
    description: "Open it and start. Nothing to sign up for.",
  },
  {
    icon: ServerOff,
    title: "Stateless",
    description: "Temporary files are deleted after download.",
  },
  {
    icon: FileSpreadsheet,
    title: ".xlsx in, .xlsx out",
    description: "Results append to your own sheet.",
  },
  {
    icon: CalendarDays,
    title: "IST dates",
    description: "Every date is read in Indian Standard Time.",
  },
];

const REPORTS = [
  {
    num: "01",
    title: "Contest",
    subtitle: "Single contest standings",
    description:
      "Pick an IST date, choose one contest per platform, and see who attended and how many problems each student solved.",
    support: "All three platforms",
  },
  {
    num: "02",
    title: "Particular Date",
    subtitle: "Lab session submissions",
    description:
      "See what each student submitted on one IST date — built for checking a lab session.",
    support: "Codeforces only",
  },
  {
    num: "03",
    title: "Date Range",
    subtitle: "Weekly or monthly activity",
    description:
      "Count activity between two IST dates for weekly or monthly reviews.",
    support: "Codeforces only",
  },
  {
    num: "04",
    title: "Ranking",
    subtitle: "Batch rating & solved rank",
    description:
      "Rank the batch by rating scaled to 100 and averaged across platforms, or by problems solved.",
    support: "All three platforms",
  },
];

const STATUS_ITEMS = [
  {
    label: "Success",
    chipClass: "bg-success-container text-on-success-container",
    description: "The lookup worked and the number is real.",
  },
  {
    label: "Blocked",
    chipClass: "bg-warning-container text-on-warning-container",
    description: "The platform refused or timed out. Retry just these students.",
  },
  {
    label: "Check username",
    chipClass: "bg-error-container text-on-error-container",
    description: "The handle in the sheet doesn't exist on that platform.",
  },
  {
    label: "Incomplete",
    chipClass: "bg-info-container text-on-info-container",
    description: "The platform's history cap cut the answer short.",
  },
];

export function HomeView({ onNavigate }) {
  return (
    <motion.div
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.18, ease: [0.2, 0, 0, 1] }}
      className="flex flex-col"
    >
      {/* 1. Hero Section */}
      <section className="cp-hero-glow relative overflow-hidden border-b border-outline-variant bg-canvas">
        <div className="mx-auto grid max-w-6xl grid-cols-1 gap-10 px-4 py-14 sm:px-6 md:py-20 lg:grid-cols-12 lg:items-center lg:gap-12">
          {/* Left Column */}
          <div className="lg:col-span-7">
            <div className="flex flex-wrap items-center gap-2">
              {PLATFORMS.map((p) => (
                <span
                  key={p.name}
                  className={`inline-flex items-center rounded-sm border border-outline-variant border-l-4 ${p.borderClass} bg-card px-2.5 py-1 text-xs font-semibold text-ink shadow-sm`}
                >
                  {p.name}
                </span>
              ))}
            </div>

            <h1 className="mt-6 font-display text-4xl font-bold leading-[1.08] tracking-tight text-ink sm:text-5xl md:text-[3.5rem]">
              One spreadsheet in. Your whole batch&apos;s coding record out.
            </h1>

            <p className="mt-5 max-w-xl text-base leading-relaxed text-ink-muted sm:text-lg">
              CP Tracker is a faculty dashboard that reads a class list and reports
              contest attendance, daily submissions and batch ranking across
              Codeforces, LeetCode and CodeChef.
            </p>

            <div className="mt-8 flex flex-wrap items-center gap-3">
              <button
                type="button"
                onClick={() => onNavigate("services")}
                className="inline-flex h-10 items-center justify-center gap-2 rounded-md bg-primary px-7 text-sm font-semibold text-on-primary shadow-sm transition-colors hover:bg-primary-container hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
              >
                <span>See what it does</span>
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </button>

              <button
                type="button"
                onClick={() => onNavigate("upload")}
                className="inline-flex h-10 items-center justify-center rounded-md border border-outline-variant bg-card px-7 text-sm font-semibold text-ink shadow-sm transition-colors hover:border-primary hover:bg-primary-tint hover:text-on-primary-tint focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
              >
                Start tracking
              </button>
            </div>
          </div>

          {/* Right Column: Five Steps Card */}
          <div className="lg:col-span-5">
            <div className="cp-elevated-card rounded-2xl border border-outline-variant bg-card p-2.5 sm:p-3">
              <p className="px-3 pt-2 pb-2.5 font-mono text-[11px] font-semibold uppercase tracking-[0.14em] text-ink-subtle">
                Five Steps
              </p>
              <ol className="flex flex-col gap-1">
                {FIVE_STEPS.map((step) => (
                  <li
                    key={step.num}
                    className={`flex items-start gap-3.5 rounded-xl px-3.5 py-3 ${
                      step.tinted ? "bg-surface-low" : "bg-transparent"
                    }`}
                  >
                    <span className="mt-0.5 inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-primary-tint font-mono text-xs font-bold text-primary">
                      {step.num}
                    </span>
                    <div className="min-w-0">
                      <p className="font-title text-sm font-semibold text-ink">
                        {step.title}
                      </p>
                      <p className="mt-0.5 text-xs leading-relaxed text-ink-muted">
                        {step.description}
                      </p>
                    </div>
                  </li>
                ))}
              </ol>
            </div>
          </div>
        </div>
      </section>

      {/* 2. Four-Pillar Feature Strip */}
      <section className="border-b border-outline-variant bg-card">
        <div className="mx-auto grid max-w-6xl grid-cols-1 gap-px bg-outline-variant sm:grid-cols-2 lg:grid-cols-4">
          {PILLARS.map((item) => {
            const Icon = item.icon;
            return (
              <div key={item.title} className="bg-card px-6 py-7">
                <Icon className="h-5 w-5 text-primary" aria-hidden="true" />
                <h2 className="mt-3 font-title text-sm font-bold text-ink">
                  {item.title}
                </h2>
                <p className="mt-1 text-xs leading-relaxed text-ink-muted">
                  {item.description}
                </p>
              </div>
            );
          })}
        </div>
      </section>

      {/* 3. Four Reports Section */}
      <section className="bg-canvas">
        <div className="mx-auto max-w-6xl px-4 py-16 sm:px-6 md:py-24">
          <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-end">
            <div>
              <p className="font-mono text-xs font-semibold uppercase tracking-[0.14em] text-primary">
                Four Reports
              </p>
              <h2 className="mt-2 font-display text-3xl font-bold tracking-tight text-ink sm:text-4xl">
                Pick the question you&apos;re asking
              </h2>
            </div>

            <button
              type="button"
              onClick={() => onNavigate("services")}
              className="inline-flex shrink-0 items-center gap-1.5 self-start text-sm font-semibold text-primary transition-opacity hover:opacity-80 sm:self-auto focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary rounded"
            >
              <span>Which platforms support what</span>
              <ArrowRight className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>

          <div className="mt-10 grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
            {REPORTS.map((report) => (
              <article
                key={report.num}
                className="flex flex-col rounded-xl border border-outline-variant bg-card p-6 shadow-card"
              >
                <span className="font-mono text-xs font-medium text-ink-subtle">
                  {report.num}
                </span>
                <h3 className="mt-3 font-display text-xl font-bold text-ink">
                  {report.title}
                </h3>
                <p className="mt-1 text-xs font-semibold text-primary">
                  {report.subtitle}
                </p>
                <p className="mt-3 flex-1 text-sm leading-relaxed text-ink-muted">
                  {report.description}
                </p>
                <div className="mt-6 border-t border-outline-variant pt-4">
                  <span className="font-mono text-xs font-medium text-ink-subtle">
                    {report.support}
                  </span>
                </div>
              </article>
            ))}
          </div>
        </div>
      </section>

      {/* 4. Honest Numbers Section */}
      <section className="border-y border-outline-variant bg-surface-low">
        <div className="mx-auto grid max-w-6xl grid-cols-1 gap-10 px-4 py-16 sm:px-6 md:py-20 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="font-mono text-xs font-semibold uppercase tracking-[0.14em] text-primary">
              Honest Numbers
            </p>
            <h2 className="mt-2 font-display text-3xl font-bold leading-tight tracking-tight text-ink sm:text-4xl">
              A failed lookup is never shown as zero
            </h2>
            <p className="mt-4 text-sm leading-relaxed text-ink-muted sm:text-base">
              When a platform blocks a request or a handle is wrong, the student
              gets a status, not a 0. You can retry only the students that
              failed, one platform at a time.
            </p>
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:col-span-7">
            {STATUS_ITEMS.map((item) => (
              <div
                key={item.label}
                className="rounded-xl border border-outline-variant bg-card p-5 shadow-sm"
              >
                <span
                  className={`inline-flex items-center rounded-full px-2.5 py-0.5 text-xs font-semibold ${item.chipClass}`}
                >
                  {item.label}
                </span>
                <p className="mt-3 text-sm leading-relaxed text-ink-muted">
                  {item.description}
                </p>
              </div>
            ))}
          </div>
        </div>
      </section>

      {/* 5. Bottom CTA Banner */}
      <section className="bg-canvas">
        <div className="mx-auto max-w-6xl px-4 py-16 sm:px-6 md:py-20">
          <div className="flex flex-col items-start justify-between gap-6 rounded-2xl bg-primary dark:bg-[#1D4ED8] px-6 py-10 text-white shadow-card sm:px-12 sm:py-12 md:flex-row md:items-center">
            <div>
              <h2 className="font-display text-2xl font-bold tracking-tight sm:text-3xl">
                Want CP Tracker for your department?
              </h2>
              <p className="mt-2 text-sm text-white/85 sm:text-base">
                Upload your class list and choose the platforms your students use.
              </p>
            </div>
            <button
              type="button"
              onClick={() => onNavigate("upload")}
              className="inline-flex h-10 shrink-0 items-center justify-center gap-2 rounded-md bg-white px-7 text-sm font-semibold text-[#191B23] shadow-sm transition-colors hover:bg-[#F3F3FE] focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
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
            <a
              href="/guides/track-leetcode-progress"
              className="transition-colors hover:text-ink"
            >
              Guides
            </a>
          </nav>
        </div>
      </footer>
    </motion.div>
  );
}
