package com.example.automation

enum class AutomationPhase(val label: String) {
  IDLE("En attente"),
  OPENING_CHROME("Ouverture de Chrome"),
  SELECTING_TASK("Sélection d'une tâche d'abonnement"),
  STARTING_TASK("Clic sur « Commencer »"),
  OPENING_PROFILE_LINK("Ouverture du lien profil"),
  FOLLOWING_PROFILE("Clic sur « Suivre » (profil)"),
  VERIFYING_FOLLOWED("Vérification « Suivi(e) »"),
  RETURNING_TO_CHROME("Retour vers Chrome"),
  VERIFYING_SUBSCRIPTION("Clic sur « Vérifier mon abonnement »"),
  WAITING_POST_VERIFY("Attente 5 s avant tâche suivante"),
  CLICKING_NEXT_TASK("Clic sur « Tâche suivante »"),
  SKIPPING_FULL_TASK("Places prises → « Tâche suivante »"),
  COOLDOWN_PAUSE("Pause 35 min (50 boucles atteintes)"),
  PAUSED("En pause"),
  ERROR("Intervention requise"),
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
  val isOverlayPermissionGranted: Boolean = false,
  val phase: AutomationPhase = AutomationPhase.IDLE,
  val verifiedCount: Int = 0,
  val currentCycleLoops: Int = 0,
  val maxLoopsPerCycle: Int = AutomationConfig.DEFAULT_MAX_LOOPS_PER_CYCLE,
  val skippedFullCount: Int = 0,
  val totalCyclesCompleted: Int = 0,
  val cooldownRemainingMs: Long = 0L,
  val postVerifyRemainingMs: Long = 0L,
  val hasFollowedCurrentTask: Boolean = false,
  val activeTargetHandle: String? = null,
  val preferredBrowserPackage: String = AutomationConfig.CHROME_PACKAGE,
  val showOverlayWhenIdle: Boolean = true,
  val ocrEnabled: Boolean = true,
  val hudTelemetry: String = "Prêt — en attente de démarrage",
  val logs: List<AutomationLogEntry> = emptyList(),
)
