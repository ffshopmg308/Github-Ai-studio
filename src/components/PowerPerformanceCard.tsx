import React from 'react';
import { Bolt, Cpu } from 'lucide-react';
import { AutomationState } from '../types/automation';
import { MIN_POWER_PERCENT, MAX_POWER_PERCENT } from '../utils/performance';

interface PowerPerformanceCardProps {
  state: AutomationState;
  onPowerLevelChange: (value: number) => void;
}

export const PowerPerformanceCard: React.FC<PowerPerformanceCardProps> = ({
  state,
  onPowerLevelChange,
}) => {
  const perf = state.performanceProfile;

  let accentColor = '#F97316'; // ElectricOrange
  if (perf.powerPercent >= 90) accentColor = '#F97316';
  else if (perf.powerPercent >= 70) accentColor = '#06B6D4'; // SkyCyan
  else if (perf.powerPercent >= 45) accentColor = '#10B981'; // TelemetryGreen
  else accentColor = '#F59E0B'; // WarmAmber

  return (
    <div
      style={{ borderColor: `${accentColor}40` }}
      className="bg-[#121824] border rounded-3xl p-6 relative overflow-hidden shadow-xl"
    >
      <div
        style={{
          background: `radial-gradient(circle at 90% 15%, ${accentColor}18 0%, transparent 60%)`,
        }}
        className="absolute inset-0 pointer-events-none"
      />

      <div className="relative z-10 space-y-4">
        {/* Header */}
        <div className="flex items-center justify-between">
          <div className="flex items-center space-x-3">
            <div
              style={{ backgroundColor: `${accentColor}20`, color: accentColor }}
              className="w-10 h-10 rounded-2xl flex items-center justify-center"
            >
              <Bolt className="w-5 h-5" />
            </div>
            <div>
              <h3 className="text-base font-bold text-white">Puissance & Performance</h3>
              <div style={{ color: accentColor }} className="text-xs font-semibold">
                {perf.modeLabel}
              </div>
            </div>
          </div>

          <div
            style={{ backgroundColor: `${accentColor}20`, borderColor: `${accentColor}50`, color: accentColor }}
            className="px-3 py-1 rounded-full border text-xs font-bold font-mono"
          >
            {perf.powerPercent}%
          </div>
        </div>

        {/* Hardware Specs summary */}
        <div className="bg-[#1A2234] border border-slate-800 rounded-2xl px-4 py-2.5 flex items-center justify-between">
          <div className="flex items-center space-x-2.5 text-xs text-slate-200">
            <Cpu className="w-4 h-4 text-cyan-400" />
            <span className="font-medium">{state.formattedHardwareSummary}</span>
          </div>
          {state.lastReactionLatencyMs > 0 && (
            <span className="text-xs font-bold text-emerald-400 font-mono">
              Clic : {state.lastReactionLatencyMs} ms
            </span>
          )}
        </div>

        {/* Slider */}
        <div className="space-y-1.5">
          <input
            type="range"
            min={MIN_POWER_PERCENT}
            max={MAX_POWER_PERCENT}
            step={1}
            value={perf.powerPercent}
            onChange={(e) => onPowerLevelChange(parseInt(e.target.value, 10))}
            className="w-full accent-orange-500 cursor-pointer h-2 bg-slate-800 rounded-lg appearance-none"
          />
          <div className="flex justify-between text-[11px] text-slate-400">
            <span>Éco batterie</span>
            <span>Instantané (~7 ms)</span>
          </div>
        </div>

        {/* Preset Chips */}
        <div className="flex flex-wrap gap-2">
          {[
            { val: 25, label: "Éco 25%" },
            { val: 55, label: "Normal 55%" },
            { val: 80, label: "Turbo 80%" },
            { val: 100, label: "Max ~7ms" },
          ].map((preset) => {
            const isSelected =
              preset.val === 25
                ? perf.powerPercent <= 35
                : preset.val === 55
                ? perf.powerPercent >= 36 && perf.powerPercent <= 68
                : preset.val === 80
                ? perf.powerPercent >= 69 && perf.powerPercent <= 94
                : perf.powerPercent >= 95;

            return (
              <button
                key={preset.val}
                onClick={() => onPowerLevelChange(preset.val)}
                style={{
                  backgroundColor: isSelected ? `${accentColor}25` : '#1A2234',
                  borderColor: isSelected ? accentColor : '#2A344A',
                  color: isSelected ? accentColor : '#94A3B8',
                }}
                className="px-3 py-1.5 rounded-xl border text-xs font-semibold transition-colors"
              >
                {preset.label}
              </button>
            );
          })}
        </div>

        {/* Telemetry Pills */}
        <div className="grid grid-cols-3 gap-2">
          <div className="bg-[#1A2234] border border-slate-800 rounded-xl p-2.5 space-y-0.5">
            <div className="text-[10px] text-slate-400 uppercase tracking-wide">Scan écran</div>
            <div className="text-xs font-bold text-cyan-400 font-mono">{perf.stepPollIntervalMs} ms</div>
          </div>
          <div className="bg-[#1A2234] border border-slate-800 rounded-xl p-2.5 space-y-0.5">
            <div className="text-[10px] text-slate-400 uppercase tracking-wide">Réaction clic</div>
            <div style={{ color: accentColor }} className="text-xs font-bold font-mono">
              {perf.stepTransitionDelayMs === 0 ? "~7 ms" : `${perf.estimatedClickReactionMs} ms`}
            </div>
          </div>
          <div className="bg-[#1A2234] border border-slate-800 rounded-xl p-2.5 space-y-0.5">
            <div className="text-[10px] text-slate-400 uppercase tracking-wide">CPU / OCR</div>
            <div className="text-xs font-bold text-emerald-400 font-mono">{perf.workerThreads}T • {perf.ocrThrottleMs}ms</div>
          </div>
        </div>

        <p className="text-xs text-slate-400 leading-relaxed">
          {perf.powerPercent >= 90
            ? "Priorité thread maximale • clic immédiat dès détection. L'attente serveur PR Social (4,5 s) reste préservée."
            : "Augmentez la puissance pour accélérer la détection, le scan couleur et la réactivité des clics jusqu'à ~7 ms."}
        </p>
      </div>
    </div>
  );
};
