import { Check, Info, RefreshCw } from "lucide-react";
import { ALL_PLATFORMS, PLATFORM_META, getCompatibilityMessage } from "../constants";

export function PlatformStrip({
  selectedPlatforms,
  onTogglePlatform,
  preview,
  unparsedSelected,
  onReparse,
  reparsing,
  hasFileInMemory,
}) {
  const message = getCompatibilityMessage(selectedPlatforms);

  return (
    <section
      aria-label="Platform selector"
      className="rounded-xl border border-line bg-surface p-3.5 sm:p-4 shadow-card"
    >
      <div className="grid grid-cols-1 gap-2.5 md:grid-cols-3">
        {ALL_PLATFORMS.map((platform) => {
          const meta = PLATFORM_META[platform];
          const isSelected = selectedPlatforms.includes(platform);
          const count =
            preview?.sheetCounts && Object.prototype.hasOwnProperty.call(preview.sheetCounts, platform)
              ? preview.sheetCounts[platform]
              : null;
          const needsParse = isSelected && unparsedSelected.includes(platform);

          return (
            <button
              key={platform}
              type="button"
              role="switch"
              aria-checked={isSelected}
              data-platform={platform}
              onClick={() => onTogglePlatform(platform)}
              className={`group flex items-center justify-between gap-3 rounded-lg border px-3.5 py-2.5 text-left transition duration-150 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-lime-accent ${
                isSelected ? meta.activeCardClass : "border-line bg-well/60 hover:border-line-strong hover:bg-well"
              }`}
            >
              <div className="flex items-start gap-2.5 min-w-0">
                <span
                  className={`mt-0.5 inline-flex h-[18px] w-[18px] shrink-0 items-center justify-center rounded border transition ${
                    isSelected ? meta.checkboxActiveClass : "border-line-strong bg-surface text-transparent"
                  }`}
                  aria-hidden="true"
                >
                  <Check className="h-3 w-3 stroke-[3]" />
                </span>
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className={`font-display text-sm font-semibold ${isSelected ? meta.textClass : "text-ink"}`}>
                      {platform}
                    </span>
                    {needsParse ? (
                      <span className="rounded bg-status-warning-bg px-1.5 py-0.5 text-[10px] font-semibold text-status-warning-ink">
                        Re-parse
                      </span>
                    ) : null}
                  </div>
                  <p className="mt-0.5 truncate text-[11px] text-ink-muted">{meta.pacing}</p>
                </div>
              </div>

              <span className="font-mono text-xs font-semibold text-ink-muted tabular-nums shrink-0">
                {count !== null ? count : "—"}
              </span>
            </button>
          );
        })}
      </div>

      {/* Dynamic Compatibility Notice */}
      <div className="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-line/70 pt-2.5 text-xs text-ink-muted">
        <div className="flex items-center gap-2">
          <Info className="h-3.5 w-3.5 shrink-0 text-ink-subtle" aria-hidden="true" />
          <span>{message}</span>
        </div>

        {unparsedSelected.length > 0 && hasFileInMemory ? (
          <button
            type="button"
            disabled={reparsing}
            onClick={onReparse}
            className="inline-flex items-center gap-1.5 rounded-md border border-status-warning/35 bg-status-warning-bg px-2.5 py-1 text-xs font-semibold text-status-warning-ink transition hover:opacity-90 disabled:opacity-50"
          >
            <RefreshCw className={`h-3 w-3 ${reparsing ? "animate-spin" : ""}`} aria-hidden="true" />
            <span>{reparsing ? "Re-parsing..." : `Parse ${unparsedSelected.join(", ")}`}</span>
          </button>
        ) : null}
      </div>
    </section>
  );
}
