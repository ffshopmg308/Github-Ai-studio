import { useEffect, useState } from 'react';
import {
  AlertTriangle,
  ArrowRight,
  Bug,
  CheckCircle2,
  LogOut,
  RotateCcw,
} from 'lucide-react';
import { AutomationConfig } from '../automation/config';

interface PrBotSplashOverlayProps {
  visible: boolean;
  betaNoticeEnabled?: boolean;
  onSplashFinished: () => void;
}

export function PrBotSplashOverlay({
  visible,
  betaNoticeEnabled = AutomationConfig.IS_BETA_RELEASE,
  onSplashFinished,
}: PrBotSplashOverlayProps) {
  const [showBetaGate, setShowBetaGate] = useState(false);
  const [declined, setDeclined] = useState(false);
  const [logoVisible, setLogoVisible] = useState(false);
  const [titleVisible, setTitleVisible] = useState(false);
  const [barVisible, setBarVisible] = useState(false);
  const [messageVisible, setMessageVisible] = useState(false);
  const [buttonVisible, setButtonVisible] = useState(false);

  useEffect(() => {
    if (!visible) return;
    const t1 = window.setTimeout(() => setLogoVisible(true), 60);
    const t2 = window.setTimeout(() => setTitleVisible(true), 320);
    const t3 = window.setTimeout(() => setBarVisible(true), 560);
    const t4 = window.setTimeout(() => setMessageVisible(true), 820);
    const t5 = window.setTimeout(() => setButtonVisible(true), 1060);
    return () => {
      window.clearTimeout(t1);
      window.clearTimeout(t2);
      window.clearTimeout(t3);
      window.clearTimeout(t4);
      window.clearTimeout(t5);
    };
  }, [visible]);

  if (!visible) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex flex-col items-center justify-between bg-[#0A0E17] px-6 py-8 overflow-y-auto"
      role="dialog"
      aria-modal="true"
      aria-label="Accueil PR BOT"
    >
      {/* Radial orange glow */}
      <div
        className="pointer-events-none fixed inset-0 overflow-hidden"
        aria-hidden="true"
      >
        <div
          className="animate-glow-pulse absolute left-1/2 top-[38%] h-[420px] w-[420px] -translate-x-1/2 -translate-y-1/2 rounded-full"
          style={{
            background:
              'radial-gradient(circle, rgba(255,107,44,0.24) 0%, rgba(255,107,44,0) 70%)',
          }}
        />
      </div>

      {/* Top spacer */}
      <div className="h-4 shrink-0" />

      {/* Center hero */}
      <div className="relative z-10 flex flex-col items-center text-center">
        <div
          className={`h-[110px] w-[110px] overflow-hidden rounded-[30px] border-[1.5px] border-[#FF6B2C]/80 shadow-[0_0_32px_rgba(255,107,44,0.22)] transition-all duration-700 ${
            logoVisible ? 'scale-100 opacity-100' : 'scale-50 opacity-0'
          }`}
        >
          <img
            src="/assets/prbot-icon.jpg"
            alt="PR BOT"
            className="h-full w-full object-cover"
          />
        </div>

        <h1
          className={`font-display mt-6 text-[42px] font-bold tracking-[3.5px] text-[#F8FAFC] transition-all duration-700 ${
            titleVisible ? 'translate-y-0 opacity-100' : 'translate-y-6 opacity-0'
          }`}
        >
          PR BOT
        </h1>

        <div className="mt-2.5 flex justify-center">
          <div
            className={`h-[3.5px] rounded-full bg-gradient-to-r from-[#FF6B2C] to-[#F59E0B] transition-all duration-700 ${
              barVisible ? 'w-[108px] opacity-100' : 'w-0 opacity-0'
            }`}
          />
        </div>

        <p
          className={`mt-3.5 text-sm text-[#94A3B8] transition-opacity duration-700 ${
            titleVisible ? 'opacity-100' : 'opacity-0'
          }`}
        >
          Automatisation Chrome &amp; Instagram
        </p>

        {betaNoticeEnabled && (
          <div
            className={`mt-3 inline-flex items-center gap-1.5 rounded-full border border-[#F59E0B]/55 bg-[#F59E0B]/15 px-3 py-1 transition-opacity duration-700 ${
              titleVisible ? 'opacity-100' : 'opacity-0'
            }`}
          >
            <AlertTriangle className="h-3.5 w-3.5 text-[#F59E0B]" />
            <span className="font-mono-tabular text-[11px] font-bold tracking-[0.8px] text-[#F59E0B]">
              VERSION BÊTA • v{AutomationConfig.VERSION_NAME}
            </span>
          </div>
        )}
      </div>

      {/* Bottom CTA block */}
      <div className="relative z-10 mt-8 flex w-full max-w-[460px] flex-col items-center gap-4 pb-2">
        <p
          className={`text-center text-[15px] font-semibold text-[#EF4444] transition-all duration-700 ${
            messageVisible ? 'translate-y-0 opacity-100' : 'translate-y-4 opacity-0'
          }`}
        >
          Nomeko gratosy pr lesany de mba manomeza gratosy
        </p>

        <button
          type="button"
          disabled={!buttonVisible || showBetaGate}
          onClick={() => {
            if (betaNoticeEnabled) {
              setShowBetaGate(true);
            } else {
              onSplashFinished();
            }
          }}
          className={`font-display flex h-[54px] w-full items-center justify-center gap-2 rounded-2xl bg-[#FF6B2C] px-5 text-base font-bold text-white shadow-lg shadow-[#FF6B2C]/20 transition-all duration-500 hover:bg-[#ff7d47] active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-50 ${
            buttonVisible ? 'scale-100 opacity-100' : 'scale-95 opacity-0'
          }`}
        >
          <span>Entrer dans le bot</span>
          <ArrowRight className="h-5 w-5" />
        </button>

        <p
          className={`font-display text-sm font-semibold tracking-[0.6px] text-[#94A3B8] transition-opacity duration-700 ${
            buttonVisible ? 'opacity-100' : 'opacity-0'
          }`}
        >
          Développé par Joh Nah
        </p>
      </div>

      {/* Beta Disclaimer Modal */}
      {betaNoticeEnabled && showBetaGate && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-[#0A0E17]/90 p-4 backdrop-blur-sm">
          <div className="w-full max-w-[460px] max-h-[90vh] overflow-y-auto rounded-[24px] border border-[#F59E0B]/50 bg-[#121826] p-6 shadow-2xl">
            <div className="flex flex-col gap-4">
              <div className="inline-flex w-fit items-center gap-1.5 rounded-full border border-[#F59E0B]/50 bg-[#F59E0B]/15 px-3 py-1.5">
                <AlertTriangle className="h-4 w-4 text-[#F59E0B]" />
                <span className="font-mono-tabular text-[11px] font-bold tracking-[0.7px] text-[#F59E0B]">
                  VERSION BÊTA • v{AutomationConfig.VERSION_NAME}
                </span>
              </div>

              <h2 className="font-display text-2xl font-bold text-[#F8FAFC]">
                Version Bêta — Avertissement
              </h2>

              <p className="text-[15px] leading-relaxed text-[#F8FAFC]/90">
                Vous êtes sur une version bêta de PR BOT. Des bugs, ralentissements ou erreurs
                d&apos;automatisation peuvent encore survenir pendant les tests.
              </p>

              <div className="flex items-start gap-2.5 rounded-[14px] border border-[#283248] bg-[#1A2234] p-3.5">
                <Bug className="mt-0.5 h-5 w-5 shrink-0 text-[#FF6B2C]" />
                <p className="text-[13.5px] leading-snug text-[#94A3B8]">
                  Pour accéder au bot, confirmez que vous comprenez et acceptez ces conditions de
                  version bêta.
                </p>
              </div>

              {declined ? (
                <div className="flex flex-col gap-3 rounded-xl border border-[#EF4444]/40 bg-[#EF4444]/10 p-4 text-center">
                  <p className="text-sm font-medium text-[#FCA5A5]">
                    Accès refusé. Vous avez choisi de quitter la version bêta de PR BOT.
                  </p>
                  <button
                    type="button"
                    onClick={() => {
                      setDeclined(false);
                      setShowBetaGate(false);
                    }}
                    className="inline-flex h-11 items-center justify-center gap-2 rounded-xl border border-[#283248] bg-[#1A2234] px-4 text-sm font-semibold text-[#F8FAFC] hover:bg-[#243049]"
                  >
                    <RotateCcw className="h-4 w-4" />
                    <span>Revenir à l&apos;accueil</span>
                  </button>
                </div>
              ) : (
                <div className="flex flex-col gap-2.5 pt-1">
                  <button
                    type="button"
                    onClick={() => {
                      setShowBetaGate(false);
                      onSplashFinished();
                    }}
                    className="font-display flex h-[52px] w-full items-center justify-center gap-2 rounded-[14px] bg-[#FF6B2C] px-4 text-base font-bold text-white transition hover:bg-[#ff7d47] active:scale-[0.98]"
                  >
                    <CheckCircle2 className="h-5 w-5" />
                    <span>Accepter et entrer</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => setDeclined(true)}
                    className="font-display flex h-[50px] w-full items-center justify-center gap-2 rounded-[14px] border border-[#EF4444]/65 px-4 text-base font-semibold text-[#EF4444] transition hover:bg-[#EF4444]/10 active:scale-[0.98]"
                  >
                    <LogOut className="h-5 w-5" />
                    <span>Refuser et sortir</span>
                  </button>
                </div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
