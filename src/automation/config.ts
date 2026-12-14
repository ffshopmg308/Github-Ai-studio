export const AutomationConfig = {
  IS_BETA_RELEASE: true,
  VERSION_NAME: '0.1.3',
  TARGET_TASKS_URL: 'https://pr.social/tasks',
  CHROME_PACKAGE: 'com.android.chrome',
  BRAVE_PACKAGE: 'com.brave.browser',
  BRAVE_BETA_PACKAGE: 'com.brave.browser_beta',
  BRAVE_NIGHTLY_PACKAGE: 'com.brave.browser_nightly',
  INSTAGRAM_PACKAGE: 'com.instagram.android',
  INSTAGRAM_LITE_PACKAGE: 'com.instagram.lite',

  INSTAGRAM_PACKAGES: new Set(['com.instagram.android', 'com.instagram.lite']),
  CHROME_VARIANTS: ['com.android.chrome', 'com.chrome.beta', 'com.chrome.dev'] as readonly string[],
  BRAVE_VARIANTS: ['com.brave.browser', 'com.brave.browser_beta', 'com.brave.browser_nightly'] as readonly string[],
  SUPPORTED_BROWSER_PACKAGES: new Set([
    'com.android.chrome',
    'com.chrome.beta',
    'com.chrome.dev',
    'com.brave.browser',
    'com.brave.browser_beta',
    'com.brave.browser_nightly',
    'com.microsoft.emmx',
    'org.mozilla.firefox',
  ]),

  DEFAULT_MAX_LOOPS_PER_CYCLE: 50,
  COOLDOWN_DURATION_MS: 35 * 60 * 1000, // 35 minutes
  POST_VERIFY_WAIT_MS: 4500, // ~4.5 seconds post-verify wait
  ACTION_COOLDOWN_MS: 650,
  HUMAN_JITTER_MAX_MS: 280,
  STEP_POLL_INTERVAL_MS: 450,
  TAP_GESTURE_DURATION_MS: 50,

  isAndroid71OrHigher(sdkInt = 35): boolean {
    return sdkInt >= 25;
  },

  isOcrSupportedOnDevice(sdkInt = 35): boolean {
    return sdkInt >= 30;
  },

  isOverlayPermissionSupported(sdkInt = 35): boolean {
    return sdkInt >= 26;
  },

  androidCompatibilitySummary(sdkInt = 35, release = '15'): string {
    return this.isOcrSupportedOnDevice(sdkInt)
      ? `Android ${release} (API ${sdkInt}) • Mode Complet (Arbre + OCR + Couleur)`
      : `Android ${release} (API ${sdkInt}) • Mode Compatibilité 7.1–10 (Arbre avancé)`;
  },

  isPackageInPreferredFamily(packageName: string, preferred: string): boolean {
    if (preferred === this.BRAVE_PACKAGE) {
      return this.BRAVE_VARIANTS.includes(packageName);
    }
    return this.CHROME_VARIANTS.includes(packageName);
  },

  displayNameForPackage(packageName: string | null | undefined): string {
    if (!packageName) return 'Navigateur';
    if (this.BRAVE_VARIANTS.includes(packageName)) return 'Brave';
    if (this.CHROME_VARIANTS.includes(packageName)) return 'Chrome';
    if (packageName === this.INSTAGRAM_LITE_PACKAGE) return 'Instagram Lite';
    if (packageName === this.INSTAGRAM_PACKAGE) return 'Instagram';
    return 'Navigateur';
  },
} as const;
