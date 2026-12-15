package com.example.automation

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

object AutomationCoordinator {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private val _state = MutableStateFlow(AutomationState())
  val state: StateFlow<AutomationState> = _state.asStateFlow()

  private var appContext: Context? = null
  private var repository: AutomationRepository? = null
  private var serviceBridge: ServiceControlBridge? = null
  private var nextLogId = 1L
  private var initialized = false

  interface ServiceControlBridge {
    fun onStartRequested()
    fun onPauseToggled(paused: Boolean)
    fun onStopRequested()
    fun onOpenBrowserRequested()
    fun onRefreshOverlayRequested()
    fun onWatchdogPulse()
  }

  fun init(context: Context) {
    val appCtx = context.applicationContext
    appContext = appCtx
    val igLiteInstalled = AutomationConfig.isInstagramLiteInstalled(appCtx)
    val hw = PerformanceEngine.detectDeviceHardware(appCtx)
    _state.update {
      it.copy(
        isInstagramLiteInstalled = igLiteInstalled,
        cpuCores = hw.cpuCores,
        totalRamGb = hw.totalRamGb,
        isLowRamDevice = hw.isLowRamDevice,
      )
    }
    if (initialized) return
    initialized = true
    val repo = AutomationRepository(appCtx)
    repository = repo
    scope.launch {
      val saved = repo.settingsFlow.first()
      _state.update {
        it.copy(
          verifiedCount = saved.verifiedCount,
          currentCycleLoops = saved.currentCycleLoops,
          skippedFullCount = saved.skippedFullCount,
          totalCyclesCompleted = saved.totalCyclesCompleted,
          totalEarnedUsd = saved.totalEarnedUsd,
          maxLoopsPerCycle = saved.maxLoopsPerCycle,
          preferredBrowserPackage = saved.preferredBrowserPackage,
          showOverlayWhenIdle = saved.showOverlayWhenIdle,
          ocrEnabled = if (it.isOcrSupportedOnDevice) saved.ocrEnabled else false,
          humanModeEnabled = saved.humanModeEnabled,
          useInstagramLiteIfAvailable = saved.useInstagramLiteIfAvailable,
          navigationReturnMode = saved.navigationReturnMode,
          powerLevelPercent = saved.powerLevelPercent,
        )
      }
    }
  }

  fun refreshDeviceEnvironment(context: Context) {
    val appCtx = context.applicationContext
    val igLiteInstalled = AutomationConfig.isInstagramLiteInstalled(appCtx)
    val hw = PerformanceEngine.detectDeviceHardware(appCtx)
    _state.update {
      it.copy(
        isInstagramLiteInstalled = igLiteInstalled,
        cpuCores = hw.cpuCores,
        totalRamGb = hw.totalRamGb,
        isLowRamDevice = hw.isLowRamDevice,
      )
    }
  }

  fun attachService(bridge: ServiceControlBridge) {
    serviceBridge = bridge
    _state.update {
      it.copy(
        isAccessibilityEnabled = true,
        isServiceConnected = true,
      )
    }
    log(LogLevel.INFO, "Service d'accessibilité connecté (${AutomationConfig.androidCompatibilitySummary()}).")
    syncKeepAliveService()
  }

  fun detachService() {
    serviceBridge = null
    _state.update {
      it.copy(
        isAccessibilityEnabled = false,
        isServiceConnected = false,
        isRunning = false,
        isPaused = false,
        phase = AutomationPhase.IDLE,
      )
    }
    syncKeepAliveService()
  }

  fun setAccessibilityEnabled(enabled: Boolean) {
    _state.update {
      it.copy(
        isAccessibilityEnabled = enabled,
        isServiceConnected = if (!enabled) false else (serviceBridge != null),
      )
    }
    syncKeepAliveService()
  }

  fun setOverlayPermissionGranted(granted: Boolean) {
    val changed = _state.value.isOverlayPermissionGranted != granted
    _state.update { it.copy(isOverlayPermissionGranted = granted) }
    if (changed) {
      serviceBridge?.onRefreshOverlayRequested()
    }
  }

  fun setNotificationPermissionGranted(granted: Boolean) {
    _state.update { it.copy(isNotificationPermissionGranted = granted) }
  }

  fun setBatteryOptimizationIgnored(ignored: Boolean) {
    _state.update { it.copy(isBatteryOptimizationIgnored = ignored) }
  }

  fun setKeepAliveServiceActive(active: Boolean) {
    _state.update { it.copy(isKeepAliveServiceActive = active) }
  }

  fun refreshOverlay() {
    serviceBridge?.onRefreshOverlayRequested()
    syncKeepAliveService()
  }

  fun notifyWatchdogPulse() {
    serviceBridge?.onWatchdogPulse()
  }

  fun closeOverlayFromHud() {
    _state.update {
      it.copy(
        isHudClosedByUser = true,
        showOverlayWhenIdle = false,
      )
    }
    persistPreferences()
    serviceBridge?.onRefreshOverlayRequested()
    syncKeepAliveService()
    log(LogLevel.INFO, "Menu flottant fermé (réactivable depuis le tableau de bord).")
  }

  fun reopenOverlayFromDashboard() {
    _state.update {
      it.copy(
        isHudClosedByUser = false,
        showOverlayWhenIdle = true,
      )
    }
    persistPreferences()
    serviceBridge?.onRefreshOverlayRequested()
    syncKeepAliveService()
  }

  fun startAutomation() {
    val current = _state.value
    if (!current.isAccessibilityEnabled) {
      log(LogLevel.WARNING, "Activez d'abord le service d'accessibilité Android.")
      return
    }
    val bridge = serviceBridge
    if (bridge == null) {
      _state.update {
        it.copy(
          isRunning = false,
          isPaused = false,
          isServiceConnected = false,
          phase = AutomationPhase.ERROR,
        )
      }
      log(
        LogLevel.ERROR,
        "Service d'accessibilité activé mais non lié par Android — désactivez puis réactivez PR BOT dans Paramètres → Accessibilité.",
      )
      return
    }
    _state.update {
      it.copy(
        isRunning = true,
        isPaused = false,
        isServiceConnected = true,
        isHudClosedByUser = false,
        hasFollowedCurrentTask = false,
        activeTaskType = InstagramTaskType.FOLLOW_ACCOUNT,
        pendingRewardUsd = 0.0,
        activeTargetHandle = null,
        diagnosticTickCount = 0L,
        diagnosticLastDecision = "Démarrage…",
        phase = AutomationPhase.OPENING_CHROME,
      )
    }
    log(LogLevel.INFO, "Démarrage (boucle ${current.currentCycleLoops}/${current.maxLoopsPerCycle} tâches vérifiées).")
    syncKeepAliveService()
    bridge.onStartRequested()
  }

  fun togglePause() {
    val current = _state.value
    if (!current.isRunning) return
    val nextPaused = !current.isPaused
    _state.update {
      it.copy(
        isPaused = nextPaused,
        phase = if (nextPaused) AutomationPhase.PAUSED else it.phase,
      )
    }
    log(
      LogLevel.INFO,
      if (nextPaused) "Automatisation mise en pause." else "Reprise de l'automatisation.",
    )
    serviceBridge?.onPauseToggled(nextPaused)
  }

  fun pauseForAlert(reason: String) {
    _state.update {
      it.copy(
        isPaused = true,
        phase = AutomationPhase.ERROR,
      )
    }
    log(LogLevel.ERROR, reason)
    serviceBridge?.onPauseToggled(true)
  }

  fun stopAutomation() {
    _state.update {
      it.copy(
        isRunning = false,
        isPaused = false,
        cooldownRemainingMs = 0L,
        postVerifyRemainingMs = 0L,
        hasFollowedCurrentTask = false,
        activeTaskType = InstagramTaskType.FOLLOW_ACCOUNT,
        pendingRewardUsd = 0.0,
        activeTargetHandle = null,
        phase = AutomationPhase.IDLE,
      )
    }
    log(LogLevel.INFO, "Automatisation arrêtée.")
    syncKeepAliveService()
    serviceBridge?.onStopRequested()
  }

  fun openBrowserTest() {
    serviceBridge?.onOpenBrowserRequested()
  }

  fun updatePhase(
    phase: AutomationPhase,
    handle: String? = _state.value.activeTargetHandle,
    taskType: InstagramTaskType = _state.value.activeTaskType,
  ) {
    _state.update { it.copy(phase = phase, activeTargetHandle = handle, activeTaskType = taskType) }
  }

  fun setActiveTaskType(taskType: InstagramTaskType) {
    _state.update { it.copy(activeTaskType = taskType) }
  }

  fun updateTelemetry(telemetry: String) {
    _state.update { it.copy(hudTelemetry = telemetry) }
  }

  fun updateDiagnostics(
    windowPkg: String,
    windowCount: Int,
    nodeCount: Int,
    lastDecision: String,
  ) {
    val now = System.currentTimeMillis()
    _state.update {
      it.copy(
        diagnosticWindowPkg = windowPkg.ifBlank { "Aucune (null)" },
        diagnosticWindowCount = windowCount,
        diagnosticNodeCount = nodeCount,
        diagnosticLastDecision = lastDecision,
        diagnosticTickCount = it.diagnosticTickCount + 1L,
        diagnosticLastTickMs = now,
      )
    }
  }

  fun updateReactionLatency(latencyMs: Long) {
    _state.update { it.copy(lastReactionLatencyMs = latencyMs.coerceAtLeast(1L)) }
  }

  fun setHasFollowedCurrentTask(followed: Boolean) {
    _state.update { it.copy(hasFollowedCurrentTask = followed) }
  }

  fun clearPendingReward() {
    _state.update { it.copy(pendingRewardUsd = 0.0) }
  }

  fun setPendingRewardUsd(rewardUsd: Double?, resetPrevious: Boolean = false) {
    val sanitized = if (rewardUsd != null && rewardUsd in 0.0001..1.0) rewardUsd else 0.0
    _state.update { current ->
      when {
        resetPrevious -> current.copy(pendingRewardUsd = sanitized)
        current.pendingRewardUsd <= 0.0 && sanitized > 0.0 -> current.copy(pendingRewardUsd = sanitized)
        else -> current
      }
    }
  }

  fun updatePostVerifyRemaining(remainingMs: Long) {
    _state.update { it.copy(postVerifyRemainingMs = remainingMs.coerceAtLeast(0L)) }
  }

  fun updateCooldownRemaining(remainingMs: Long) {
    _state.update { it.copy(cooldownRemainingMs = remainingMs.coerceAtLeast(0L)) }
  }

  /**
   * Only verified tasks increment currentCycleLoops (1/50 -> 50/50).
   */
  fun recordVerifiedTask() {
    _state.update {
      val added = if (it.pendingRewardUsd > 0.0) it.pendingRewardUsd else 0.0
      it.copy(
        verifiedCount = it.verifiedCount + 1,
        currentCycleLoops = it.currentCycleLoops + 1,
        totalEarnedUsd = it.totalEarnedUsd + added,
        pendingRewardUsd = 0.0,
      )
    }
    persistStats()
  }

  /**
   * "Toutes les places sont prises" increments skippedFullCount only — NOT currentCycleLoops.
   */
  fun recordSkippedFullTask() {
    _state.update {
      it.copy(
        skippedFullCount = it.skippedFullCount + 1,
        pendingRewardUsd = 0.0,
      )
    }
    persistStats()
  }

  fun beginCooldownCycle() {
    _state.update {
      it.copy(
        totalCyclesCompleted = it.totalCyclesCompleted + 1,
        phase = AutomationPhase.COOLDOWN_PAUSE,
        cooldownRemainingMs = AutomationConfig.COOLDOWN_DURATION_MS,
      )
    }
    persistStats()
  }

  fun finishCooldownCycle() {
    _state.update {
      it.copy(
        currentCycleLoops = 0,
        cooldownRemainingMs = 0L,
        hasFollowedCurrentTask = false,
        activeTaskType = InstagramTaskType.FOLLOW_ACCOUNT,
        pendingRewardUsd = 0.0,
        activeTargetHandle = null,
        phase = AutomationPhase.OPENING_CHROME,
      )
    }
    persistStats()
  }

  fun updatePreferences(
    maxLoopsPerCycle: Int = _state.value.maxLoopsPerCycle,
    preferredBrowserPackage: String = _state.value.preferredBrowserPackage,
    showOverlayWhenIdle: Boolean = _state.value.showOverlayWhenIdle,
    ocrEnabled: Boolean = _state.value.ocrEnabled,
    humanModeEnabled: Boolean = _state.value.humanModeEnabled,
    useInstagramLiteIfAvailable: Boolean = _state.value.useInstagramLiteIfAvailable,
    navigationReturnMode: NavigationReturnMode = _state.value.navigationReturnMode,
    powerLevelPercent: Int = _state.value.powerLevelPercent,
  ) {
    val clampedPower =
      powerLevelPercent.coerceIn(PerformanceEngine.MIN_POWER_PERCENT, PerformanceEngine.MAX_POWER_PERCENT)
    _state.update {
      it.copy(
        maxLoopsPerCycle = maxLoopsPerCycle.coerceIn(1, 200),
        preferredBrowserPackage = preferredBrowserPackage,
        showOverlayWhenIdle = showOverlayWhenIdle,
        isHudClosedByUser = if (showOverlayWhenIdle) false else it.isHudClosedByUser,
        ocrEnabled = if (it.isOcrSupportedOnDevice) ocrEnabled else false,
        humanModeEnabled = humanModeEnabled,
        useInstagramLiteIfAvailable = useInstagramLiteIfAvailable,
        navigationReturnMode = navigationReturnMode,
        powerLevelPercent = clampedPower,
      )
    }
    persistPreferences()
  }

  fun resetStats() {
    _state.update {
      it.copy(
        verifiedCount = 0,
        currentCycleLoops = 0,
        skippedFullCount = 0,
        totalCyclesCompleted = 0,
        totalEarnedUsd = 0.0,
        pendingRewardUsd = 0.0,
      )
    }
    scope.launch { repository?.resetStats() }
    log(LogLevel.INFO, "Compteurs et gains réinitialisés.")
  }

  fun log(level: LogLevel, message: String) {
    val now = System.currentTimeMillis()
    _state.update { state ->
      val latest = state.logs.firstOrNull()
      if (latest != null && latest.message == message && (now - latest.timestampMs) < 4_000L) {
        state.copy(hudTelemetry = message)
      } else {
        val entry =
          AutomationLogEntry(
            id = nextLogId++,
            timestampMs = now,
            level = level,
            message = message,
          )
        val updated = (listOf(entry) + state.logs).take(250)
        state.copy(logs = updated, hudTelemetry = message)
      }
    }
  }

  fun clearLogs() {
    _state.update { it.copy(logs = emptyList()) }
    log(LogLevel.INFO, "Journal vidé.")
  }

  fun buildDiagnosticReport(): String {
    val s = _state.value
    val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
    val sb = StringBuilder()
    sb.appendLine("=== DIAGNOSTIC ${AutomationConfig.appDisplayTitle()} ===")
    sb.appendLine("Android: ${s.androidRelease} (API ${s.androidSdkInt}) • ${s.formattedHardwareSummary}")
    sb.appendLine("Navigateur cible: ${AutomationConfig.displayNameForPackage(s.preferredBrowserPackage)} (${s.preferredBrowserPackage})")
    sb.appendLine("Accessibilité activée: ${s.isAccessibilityEnabled} • Service lié: ${s.isServiceConnected}")
    sb.appendLine("Superposition OSD: ${s.isOverlayPermissionGranted} • Notifications: ${s.isNotificationPermissionGranted}")
    sb.appendLine("Batterie sans restriction: ${s.isBatteryOptimizationIgnored} • Service KeepAlive: ${s.isKeepAliveServiceActive}")
    sb.appendLine("OCR: ${s.effectiveOcrEnabled} (support=${s.isOcrSupportedOnDevice}) • IG Lite: ${s.isInstagramLiteInstalled}")
    sb.appendLine("État: running=${s.isRunning}, paused=${s.isPaused}, phase=${s.phase.name}")
    sb.appendLine("Moteur: ticks=${s.diagnosticTickCount}, fen=${s.diagnosticWindowPkg} (${s.diagnosticWindowCount}), nœuds=${s.diagnosticNodeCount}")
    sb.appendLine("Dernière décision: ${s.diagnosticLastDecision}")
    sb.appendLine("Info OSD: ${s.hudTelemetry}")
    sb.appendLine("=== JOURNAUX (${s.logs.size}) ===")
    s.logs.forEach { entry ->
      val ts = fmt.format(java.util.Date(entry.timestampMs))
      sb.appendLine("[$ts][${entry.level.name}] ${entry.message}")
    }
    return sb.toString()
  }

  private fun syncKeepAliveService() {
    val ctx = appContext ?: return
    KeepAliveForegroundService.syncWithState(ctx, _state.value)
  }

  private fun persistPreferences() {
    val s = _state.value
    scope.launch {
      repository?.savePreferences(
        maxLoopsPerCycle = s.maxLoopsPerCycle,
        preferredBrowserPackage = s.preferredBrowserPackage,
        showOverlayWhenIdle = s.showOverlayWhenIdle,
        ocrEnabled = s.ocrEnabled,
        humanModeEnabled = s.humanModeEnabled,
        useInstagramLiteIfAvailable = s.useInstagramLiteIfAvailable,
        navigationReturnMode = s.navigationReturnMode,
        powerLevelPercent = s.powerLevelPercent,
      )
    }
  }

  private fun persistStats() {
    val snapshot = _state.value
    scope.launch {
      repository?.saveStats(
        verifiedCount = snapshot.verifiedCount,
        currentCycleLoops = snapshot.currentCycleLoops,
        skippedFullCount = snapshot.skippedFullCount,
        totalCyclesCompleted = snapshot.totalCyclesCompleted,
        totalEarnedUsd = snapshot.totalEarnedUsd,
      )
    }
  }
}
