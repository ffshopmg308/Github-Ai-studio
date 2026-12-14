import { Cpu, Zap } from 'lucide-react';
import { AutomationState, formatHardwareSummary } from '../automation/models';
import { PerformanceEngine } from '../automation/performanceEngine';

interface PowerPerformanceCardProps {
  state: AutomationState;
  onPowerLevelChange: (percent: number) => void;
}

const PRESETS = [
  { value: 25, label: 'Éco 25%' },
  { value: 55, label: 'Normal 55%' },
  { value: 80, label: 'Turbo 80%' },
  { value: 100, label: 'Max ~7ms' },
];

export function PowerPerformanceCard({
  state,
  onPowerLevelChange,
}: PowerPerformanceCardProps) {
  const perf = PerformanceEngine.computeProfile(state.powerLevelPercent, state.cpuCores);

  const accentHex =
    perf.powerPercent >= 90
      ? '#FF6B2C'
      : perf.powerPercent >= 70
        ? '#38BDF8'
        : perf.powerPercent >= 45
          ? '#22C55E'
          : '#F59E0B';

  const isPresetSelected = (value: number) => {
    if (value === 25) return perf.powerPercent <= 35;
    if (value === 55) return perf.powerPercent >= 36 && perf.powerPercent <= 68;
    if (value === 80) return perf.powerPercent >= 69 && perf.powerPercent <= 94;
    return perf.powerPercent >= 95;
  };

  return (
    <section
      className="relative overflow-hidden rounded-[20px] bg-[#121826] p-4"
      style={{ border: `1px solid ${accentHex}6B` }}
    >
      <div
        className="pointer-events-none absolute -right-12 -top-12 h-48 w-48 rounded-full"
        style={{
          background: `radial-gradient(circle, ${accentHex}24 0%, transparent 70%)`,
        }}
        aria-hidden="true"
      />

      <div className="relative flex flex-col gap-3">
        {/* Header */}
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <div
              className="flex h-[34px] w-[34px] shrink-0 items-center justify-center rounded-[10px]"
              style={{ backgroundColor: `${accentHex}29`, color: accentHex }}
            >
              <Zap className="h-5 w-5" />
            </div>
            <div className="min-w-0">
              <h2 className="text-base font-semibold text-[#F8FAFC] truncate">
                Puissance &amp; Performance
              </h2>
              <p
                className="font-mono-tabular text-xs font-semibold"
                style={{ color: accentHex }}
              >
                {perf.modeLabel}
              </p>
            </div>
          </div>

          <span
            className="font-mono-tabular shrink-0 rounded-full px-3 py-1 text-sm font-bold"
            style={{
              backgroundColor: `${accentHex}29`,
              border: `1px solid ${accentHex}73`,
              color: accentHex,
            }}
          >
            {perf.powerPercent}%
          </span>
        </div>

        {/* Real detected device hardware resources */}
        <div className="flex items-center justify-between gap-2 rounded-xl bg-[#1A2234] px-3 py-2.5">
          <div className="flex items-center gap-2 min-w-0">
            <Cpu className="h-4 w-4 shrink-0 text-[#38BDF8]" />
            <span className="font-mono-tabular text-xs text-[#F8FAFC] truncate">
              {formatHardwareSummary(state.cpuCores, state.totalRamGb)}
            </span>
          </div>
          {state.lastReactionLatencyMs > 0 && (
            <span className="font-mono-tabular shrink-0 text-[11px] font-bold text-[#22C55E]">
              Clic : {state.lastReactionLatencyMs} ms
            </span>
          )}
        </div>

        {/* Smooth Slider 10%..100% */}
        <div className="flex flex-col gap-1.5 pt-1">
          <input
            type="range"
            aria-label="Niveau de puissance"
            min={PerformanceEngine.MIN_POWER_PERCENT}
            max={PerformanceEngine.MAX_POWER_PERCENT}
            value={perf.powerPercent}
            onChange={(e) => onPowerLevelChange(Number(e.target.value))}
            className="h-2 w-full cursor-pointer appearance-none rounded-lg bg-[#1A2234]"
            style={{ accentColor: accentHex }}
          />
          <div className="flex items-center justify-between text-[11px] font-mono-tabular text-[#94A3B8]">
            <span>Éco batterie</span>
            <span>Instantané (~7 ms)</span>
          </div>
        </div>

        {/* Quick preset chips */}
        <div className="flex flex-wrap gap-2">
          {PRESETS.map((preset) => {
            const selected = isPresetSelected(preset.value);
            return (
              <button
                key={preset.value}
                type="button"
                onClick={() => onPowerLevelChange(preset.value)}
                className="min-h-[36px] rounded-lg border px-3 py-1.5 text-xs font-semibold transition-colors whitespace-nowrap"
                style={
                  selected
                    ? {
                        backgroundColor: `${accentHex}38`,
                        borderColor: `${accentHex}88`,
                        color: accentHex,
                      }
                    : {
                        backgroundColor: '#1A2234',
                        borderColor: '#283248',
                        color: '#94A3B8',
                      }
                }
              >
                {preset.label}
              </button>
            );
          })}
        </div>

        {/* Computed engine telemetry strip */}
        <div className="grid grid-cols-3 gap-2">
          <div className="rounded-xl border border-[#283248] bg-[#1A2234] px-2.5 py-2">
            <p className="font-mono-tabular text-[11px] text-[#94A3B8] truncate">Scan écran</p>
            <p className="font-mono-tabular text-sm font-bold text-[#38BDF8] truncate">
              {perf.stepPollIntervalMs} ms
            </p>
          </div>
          <div className="rounded-xl border border-[#283248] bg-[#1A2234] px-2.5 py-2">
            <p className="font-mono-tabular text-[11px] text-[#94A3B8] truncate">Réaction clic</p>
            <p
              className="font-mono-tabular text-sm font-bold truncate"
              style={{ color: accentHex }}
            >
              {perf.stepTransitionDelayMs === 0 ? '~7 ms' : `${perf.estimatedClickReactionMs} ms`}
            </p>
          </div>
          <div className="rounded-xl border border-[#283248] bg-[#1A2234] px-2.5 py-2">
            <p className="font-mono-tabular text-[11px] text-[#94A3B8] truncate">CPU / OCR</p>
            <p className="font-mono-tabular text-sm font-bold text-[#22C55E] truncate">
              {perf.workerThreads}T • {perf.ocrThrottleMs} ms
            </p>
          </div>
        </div>

        <p className="font-mono-tabular text-[11px] leading-relaxed text-[#94A3B8]">
          {perf.powerPercent >= 90
            ? `Priorité thread maximale (${perf.workerThreads} threads) • clic immédiat dès détection. L'attente serveur PR Social (4,5 s) reste préservée.`
            : "Augmentez la puissance pour accélérer la détection, le scan couleur et la réactivité des clics jusqu'à ~7 ms."}
        </p>
      </div>
    </section>
  );
}
