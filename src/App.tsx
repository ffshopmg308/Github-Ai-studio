import { useEffect, useState } from 'react';
import { BookOpen, ExternalLink, SlidersHorizontal } from 'lucide-react';
import { AutomationConfig } from './automation/config';
import { AutomationCoordinator } from './automation/coordinator';
import { AutomationState, LogLevel } from './automation/models';
import {
  AccessibilityBannerCard,
  BatteryOptimizationBannerCard,
  CalibratedPipelineCard,
  CalibrationSettingsCard,
  ControlActionBar,
  DeviceCompatibilityBannerCard,
  HeroTelemetryCard,
  LiveLogsCard,
  MetricsStrip,
  OverlayPermissionBannerCard,
} from './components/DashboardCards';
import { FloatingCounterOverlay } from './components/FloatingCounterOverlay';
import { PowerPerformanceCard } from './components/PowerPerformanceCard';
import { PrBotSplashOverlay } from './components/PrBotSplashOverlay';
import { TutorialScreen } from './components/TutorialScreen';

export function App() {
  const [state, setState] = useState<AutomationState>(() => AutomationCoordinator.getState());
  const [showSplash, setShowSplash] = useState(true);
  const [selectedTab, setSelectedTab] = useState<0 | 1>(0);

  useEffect(() => {
    return AutomationCoordinator.subscribe(setState);
  }, []);

  const browserName = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage);

  return (
    <div className="min-h-screen bg-[#0A0E17] text-[#F8FAFC] flex flex-col">
      {/* Top App Bar */}
      <header className="sticky top-0 z-30 border-b border-[#283248]/60 bg-[#0A0E17]/95 backdrop-blur-md">
        <div className="mx-auto flex max-w-[680px] items-center justify-between gap-4 px-4 py-3">
          <div className="min-w-0">
            <div className="flex items-center gap-2">
              <h1 className="font-display text-2xl font-bold tracking-tight text-[#F8FAFC] whitespace-nowrap">
                PR BOT
              </h1>
              {AutomationConfig.IS_BETA_RELEASE && (
                <span className="font-mono-tabular rounded-full border border-[#F59E0B]/55 bg-[#F59E0B]/15 px-2 py-0.5 text-[11px] font-bold text-[#F59E0B]">
                  BÊTA
                </span>
              )}
            </div>
            <p className="font-mono-tabular text-[11px] text-[#94A3B8] truncate">
              Pilote {browserName} • pr.social/tasks
            </p>
          </div>

          <button
            type="button"
            onClick={() => AutomationCoordinator.openBrowserPreview()}
            className="font-display flex shrink-0 items-center gap-1.5 rounded-xl bg-[#1A2234] px-3 py-2 text-sm font-semibold text-[#F8FAFC] transition hover:bg-[#243049] active:scale-[0.98]"
          >
            <ExternalLink className="h-[18px] w-[18px]" />
            <span className="whitespace-nowrap">{browserName}</span>
          </button>
        </div>
      </header>

      {/* Main Content */}
      <main className="flex-1 px-4 pb-24 pt-3">
        <div className="mx-auto flex w-full max-w-[680px] flex-col gap-3.5">
          {selectedTab === 1 ? (
            <TutorialScreen
              state={state}
              onOpenAccessibilitySettings={() => {
                AutomationCoordinator.enableAccessibility();
                setSelectedTab(0);
              }}
              onOpenOverlaySettings={() => {
                AutomationCoordinator.grantOverlayPermission();
                setSelectedTab(0);
              }}
              onOpenSystemSettings={() => {
                AutomationCoordinator.log(
                  LogLevel.INFO,
                  'Navigation 3 boutons & paramètres système vérifiés.',
                );
                setSelectedTab(0);
              }}
            />
          ) : (
            <>
              <DeviceCompatibilityBannerCard state={state} />

              <AccessibilityBannerCard
                isEnabled={state.isAccessibilityEnabled}
                onEnableClick={() => AutomationCoordinator.enableAccessibility()}
              />

              {AutomationConfig.isOverlayPermissionSupported(state.androidSdkInt) && (
                <OverlayPermissionBannerCard
                  isGranted={state.isOverlayPermissionGranted}
                  onEnableClick={() => AutomationCoordinator.grantOverlayPermission()}
                />
              )}

              {!state.isBatteryOptimizationIgnored && (
                <BatteryOptimizationBannerCard
                  isIgnored={state.isBatteryOptimizationIgnored}
                  onEnableClick={() => AutomationCoordinator.ignoreBatteryOptimization()}
                />
              )}

              <HeroTelemetryCard state={state} />

              <ControlActionBar
                state={state}
                onStart={() => AutomationCoordinator.startAutomation()}
                onTogglePause={() => AutomationCoordinator.togglePause()}
                onStop={() => AutomationCoordinator.stopAutomation()}
              />

              <MetricsStrip state={state} />

              <CalibratedPipelineCard currentPhase={state.phase} />

              <PowerPerformanceCard
                state={state}
                onPowerLevelChange={(percent) => AutomationCoordinator.setPowerLevelPercent(percent)}
              />

              <CalibrationSettingsCard
                state={state}
                onSelectBrowser={(pkg) => AutomationCoordinator.selectBrowser(pkg)}
                onSelectNavigationMode={(mode) => AutomationCoordinator.setNavigationReturnMode(mode)}
                onToggleInstagramLite={(enabled) =>
                  AutomationCoordinator.setUseInstagramLiteIfAvailable(enabled)
                }
                onToggleOverlay={(show) => AutomationCoordinator.setShowOverlayWhenIdle(show)}
                onToggleOcr={(enabled) => AutomationCoordinator.setOcrEnabled(enabled)}
                onToggleHumanMode={(enabled) => AutomationCoordinator.setHumanModeEnabled(enabled)}
                onAdjustLoops={(delta) => AutomationCoordinator.adjustMaxLoops(delta)}
                onResetStats={() => AutomationCoordinator.resetStats()}
              />

              <LiveLogsCard state={state} />

              <footer className="py-3 text-center">
                <p className="font-mono-tabular text-[11px] text-[#94A3B8]">
                  Développé par Joh Nah
                </p>
              </footer>
            </>
          )}
        </div>
      </main>

      {/* Bottom Navigation Bar */}
      <nav
        aria-label="Navigation principale"
        className="fixed bottom-0 left-0 right-0 z-30 border-t border-[#283248] bg-[#121826]/95 backdrop-blur-md"
      >
        <div className="mx-auto grid max-w-[680px] grid-cols-2">
          <button
            type="button"
            onClick={() => setSelectedTab(0)}
            className={`flex h-16 flex-col items-center justify-center gap-1 transition-colors ${
              selectedTab === 0 ? 'text-[#FF6B2C]' : 'text-[#94A3B8] hover:text-[#F8FAFC]'
            }`}
          >
            <div
              className={`rounded-full px-4 py-1 transition-colors ${
                selectedTab === 0 ? 'bg-[#FF6B2C]/15' : ''
              }`}
            >
              <SlidersHorizontal className="h-5 w-5" />
            </div>
            <span className="text-xs font-medium">Contrôle</span>
          </button>

          <button
            type="button"
            onClick={() => setSelectedTab(1)}
            className={`flex h-16 flex-col items-center justify-center gap-1 transition-colors ${
              selectedTab === 1 ? 'text-[#FF6B2C]' : 'text-[#94A3B8] hover:text-[#F8FAFC]'
            }`}
          >
            <div
              className={`rounded-full px-4 py-1 transition-colors ${
                selectedTab === 1 ? 'bg-[#FF6B2C]/15' : ''
              }`}
            >
              <BookOpen className="h-5 w-5" />
            </div>
            <span className="text-xs font-medium">Tutoriels</span>
          </button>
        </div>
      </nav>

      {/* Floating OSD Overlay */}
      {!showSplash && (
        <FloatingCounterOverlay
          state={state}
          onTogglePauseClick={() => {
            if (!state.isRunning) {
              AutomationCoordinator.startAutomation();
            } else {
              AutomationCoordinator.togglePause();
            }
          }}
          onStopClick={() => AutomationCoordinator.stopAutomation()}
          onCloseClick={() => AutomationCoordinator.closeOverlayFromHud()}
        />
      )}

      {/* Splash & Beta Disclaimer Overlay */}
      <PrBotSplashOverlay
        visible={showSplash}
        betaNoticeEnabled={AutomationConfig.IS_BETA_RELEASE}
        onSplashFinished={() => setShowSplash(false)}
      />
    </div>
  );
}

export default App;
