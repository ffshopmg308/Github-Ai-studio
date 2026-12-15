package com.example.automation

import android.os.Build

enum class AutomationPhase(val label: String) {
  IDLE("En attente"),
  OPENING_CHROME("Ouverture du navigateur"),
  SELECTING_TASK("Sélection d'une tâche d'abonnement"),
  STARTING_TASK("Clic sur « Commencer »"),
  OPENING_PROFILE_LINK("Ouverture du lien profil"),
  FOLLOWING_PROFILE("Clic sur « Suivre » (profil)"),
  VERIFYING_FOLLOWED("Vérification « Suivi(e) »"),
  RETURNING_TO_CHROME("Retour via Récents / 3 boutons"),
  VERIFYING_SUBSCRIPTION("Clic sur « Vérifier mon abonnement »"),
  WAITING_POST_VERIFY("Attente 5 s avant tâche suivante"),
  CLICKING_NEXT_TASK("Clic sur « Tâche suivante »"),
  SKIPPING_FULL_TASK("Places prises → « Tâche suivante »"),
  COOLDOWN_PAUSE("Pause 35 min (50 boucles atteintes)"),
  PAUSED("En pause"),
  ERROR("Intervention requise"),
}

enum class TaskEventStage(val stepIndex: Int, val label: String) {
  SELECT_TASK(1, "Sélection tâche IG"),
  START_TASK(2, "Clic « Commencer »"),
  OPEN_PROFILE_LINK(3, "Ouverture du lien IG"),
  FOLLOW_PROFILE(4, "Suivi sur Instagram"),
  RETURN_TO_BROWSER(5, "Retour au navigateur"),
  VERIFY_SUBSCRIPTION(6, "Vérification abonnement"),
  POST_VERIFY_AND_NEXT(7, "Attente 5 s & suivante"),
}

enum class NavigationReturnMode(val label: String, val description: String) {
  THREE_BUTTON_RECENTS(
    label = "Navigation 3 boutons (Récents)",
    description = "Ouvre les Applis récentes (bouton ▢) et clique Brave/Chrome",
  ),
  THREE_BUTTON_BACK(
    label = "Navigation 3 boutons (Retour)",
    description = "Utilise le bouton Retour (◁) puis ramène le navigateur si besoin",
  ),
}

enum class InstagramTaskType {
  FOLLOW_ACCOUNT,
  LIKE_POST,
}

enum class LogLevel {
  INFO,
  SUCCESS,
  WARNING,
  ERROR,
}

data class AutomationLogEntry(
  val id: Long,
  val timestampMs: Long,
  val level: LogLevel,
  val message: String,
)

data class AutomationState(
  val isRunning: Boolean = false,
  val isPaused: Boolean = false,
  val isAccessibilityEnabled: Boolean = false,
  val isServiceConnected: Boolean = false,
  val isOverlayPermissionGranted: Boolean = false,
  val isNotificationPermissionGranted: Boolean = true,
  val isBatteryOptimizationIgnored: Boolean = false,
  val isKeepAliveServiceActive: Boolean = false,
  val androidSdkInt: Int = Build.VERSION.SDK_INT,
  val androidRelease: String = Build.VERSION.RELEASE ?: "?",
  val isOcrSupportedOnDevice: Boolean = AutomationConfig.isOcrSupportedOnDevice(),
  val isInstagramLiteInstalled: Boolean = false,
  val useInstagramLiteIfAvailable: Boolean = true,
  val navigationReturnMode: NavigationReturnMode = NavigationReturnMode.THREE_BUTTON_RECENTS,
  val phase: AutomationPhase = AutomationPhase.IDLE,
  val verifiedCount: Int = 0,
  val currentCycleLoops: Int = 0,
  val maxLoopsPerCycle: Int = AutomationConfig.DEFAULT_MAX_LOOPS_PER_CYCLE,
  val skippedFullCount: Int = 0,
  val totalCyclesCompleted: Int = 0,
  val totalEarnedUsd: Double = 0.0,
  val pendingRewardUsd: Double = 0.0,
  val cooldownRemainingMs: Long = 0L,
  val postVerifyRemainingMs: Long = 0L,
  val hasFollowedCurrentTask: Boolean = false,
  val activeTaskType: InstagramTaskType = InstagramTaskType.FOLLOW_ACCOUNT,
  val activeTargetHandle: String? = null,
  val preferredBrowserPackage: String = AutomationConfig.CHROME_PACKAGE,
  val showOverlayWhenIdle: Boolean = true,
  val ocrEnabled: Boolean = AutomationConfig.isOcrSupportedOnDevice(),
  val humanModeEnabled: Boolean = true,
  val powerLevelPercent: Int = PerformanceEngine.DEFAULT_POWER_PERCENT,
  val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
  val totalRamGb: Double = 0.0,
  val isLowRamDevice: Boolean = false,
  val lastReactionLatencyMs: Long = 0L,
  val isHudClosedByUser: Boolean = false,
  val hudTelemetry: String = "Prêt — en attente de démarrage",
  val diagnosticWindowPkg: String = "—",
  val diagnosticWindowCount: Int = 0,
  val diagnosticNodeCount: Int = 0,
  val diagnosticLastDecision: String = "—",
  val diagnosticTickCount: Long = 0L,
  val diagnosticLastTickMs: Long = 0L,
  val logs: List<AutomationLogEntry> = emptyList(),
) {
  val formattedEarningsUsd: String
    get() = String.format(java.util.Locale.US, "$%.4f", totalEarnedUsd)

  val successRatePercent: Int
    get() {
      val total = verifiedCount + skippedFullCount
      return if (total <= 0) 100 else ((verifiedCount * 100f) / total).toInt().coerceIn(0, 100)
    }

  val effectiveOcrEnabled: Boolean
    get() = isOcrSupportedOnDevice && ocrEnabled

  val performanceProfile: PerformanceProfile
    get() = PerformanceEngine.computeProfile(powerLevelPercent, cpuCores)

  val formattedHardwareSummary: String
    get() =
      if (totalRamGb > 0.0) {
        String.format(java.util.Locale.US, "%d cœurs CPU • %.1f Go RAM", cpuCores, totalRamGb)
      } else {
        "$cpuCores cœurs CPU"
      }
}
