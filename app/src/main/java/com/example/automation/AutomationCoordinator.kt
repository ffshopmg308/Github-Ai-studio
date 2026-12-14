package com.example.automation

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
  private var initialLoadJob: Job? = null
  @Volatile private var prefsModifiedLocally = false
  @Volatile private var statsModifiedLocally = false
  @Volatile private var phaseBeforePause = AutomationPhase.SELECTING_TASK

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
    initialLoadJob =
      scope.launch {
        val saved = runCatching { repo.settingsFlow.first() }.getOrNull() ?: return@launch
        _state.update { current ->
          val lockPrefs = prefsModifiedLocally || current.isRunning
          current.copy(
            verifiedCount = if (statsModifiedLocally) current.verifiedCount else saved.verifiedCount,
            currentCycleLoops = if (statsModifiedLocally) current.currentCycleLoops else saved.currentCycleLoops,
            skippedFullCount = if (statsModifiedLocally) current.skippedFullCount else saved.skippedFullCount,
            totalCyclesCompleted = if (statsModifiedLocally) current.totalCyclesCompleted else saved.totalCyclesCompleted,
            totalEarnedUsd = if (statsModifiedLocally) current.totalEarnedUsd else saved.totalEarnedUsd,
            maxLoopsPerCycle = if (lockPrefs) current.maxLoopsPerCycle else saved.maxLoopsPerCycle,
            preferredBrowserPackage =
              if (lockPrefs) current.preferredBrowserPackage else saved.preferredBrowserPackage,
            showOverlayWhenIdle =
              if (lockPrefs) current.showOverlayWhenIdle else saved.showOverlayWhenIdle,
            ocrEnabled =
              when {
                !current.isOcrSupportedOnDevice -> false
                lockPrefs -> current.ocrEnabled
                else -> saved.ocrEnabled
              },
            humanModeEnabled = if (lockPrefs) current.humanModeEnabled else saved.humanModeEnabled,
            useInstagramLiteIfAvailable =
              if (lockPrefs) current.useInstagramLiteIfAvailable else saved.useInstagramLiteIfAvailable,
            navigationReturnMode =
              if (lockPrefs) current.navigationReturnMode else saved.navigationReturnMode,
            powerLevelPercent = if (lockPrefs) current.powerLevelPercent else saved.powerLevelPercent,
          )
        }
        serviceBridge?.onRefreshOverlayRequested()
        syncKeepAliveService()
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
    _state.update { it.copy(isAccessibilityEnabled = true) }
    log(LogLevel.INFO, "Service d'accessibilité connecté (${AutomationConfig.androidCompatibilitySummary()}).")
    syncKeepAliveService()
    val current = _state.value
    if (current.isRunning && !current.isPaused) {
      bridge.onStartRequested()
    }
  }

  fun detachService() {
    serviceBridge = null
    _state.update {
      it.copy(
        isAccessibilityEnabled = false,
        isRunning = false,
        isPaused = false,
        phase = AutomationPhase.IDLE,
      )
    }
    syncKeepAliveService()
  }

  fun setAccessibilityEnabled(enabled: Boolean) {
    _state.update { it.copy(isAccessibilityEnabled = enabled) }
    syncKeepAliveService()
  }

  fun setOverlayPermissionGranted(granted: Boolean) {
    val changed = _state.value.isOverlayPermissionGranted != granted
    _state.update { it.copy(isOverlayPermissionGranted = granted) }
    if (changed) {
      serviceBridge?.onRefreshOverlayRequested()
    }
  }

  fun setBatteryOptimizationIgnored(ignored: Boolean) {
    _state.update { it.copy(isBatteryOptimizationIgnored = ignored) }
  }

  fun refreshOverlay() {
    serviceBridge?.onRefreshOverlayRequested()
    syncKeepAliveService()
  }

  fun notifyWatchdogPulse() {
    serviceBridge?.onWatchdogPulse()
  }

  fun closeOverlayFromHud() {
    prefsModifiedLocally = true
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
    prefsModifiedLocally = true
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
    phaseBeforePause = AutomationPhase.OPENING_CHROME
    _state.update {
      it.copy(
        isRunning = true,
        isPaused = false,
        isHudClosedByUser = false,
        hasFollowedCurrentTask = false,
        pendingRewardUsd = 0.0,
        activeTargetHandle = null,
        phase = AutomationPhase.OPENING_CHROME,
      )
    }
    log(LogLevel.INFO, "Démarrage (boucle ${current.currentCycleLoops}/${current.maxLoopsPerCycle} tâches vérifiées).")
    syncKeepAliveService()
    val bridge = serviceBridge
    if (bridge != null) {
      bridge.onStartRequested()
    } else {
      log(LogLevel.WARNING, "Connexion au service d'accessibilité en cours…")
    }
  }

  fun togglePause() {
    var didToggle = false
    var nextPausedResult = false
    _state.update { current ->
      if (!current.isRunning) return@update current
      didToggle = true
      val nextPaused = !current.isPaused
      nextPausedResult = nextPaused
      if (nextPaused && current.phase != AutomationPhase.PAUSED && current.phase != AutomationPhase.ERROR) {
        phaseBeforePause = current.phase
      }
      val resumedPhase =
        if (phaseBeforePause == AutomationPhase.PAUSED ||
          phaseBeforePause == AutomationPhase.ERROR ||
          phaseBeforePause == AutomationPhase.IDLE
        ) {
          AutomationPhase.OPENING_CHROME
        } else {
          phaseBeforePause
        }
      current.copy(
        isPaused = nextPaused,
        phase = if (nextPaused) AutomationPhase.PAUSED else resumedPhase,
      )
    }
    if (!didToggle) return
    log(
      LogLevel.INFO,
      if (nextPausedResult) "Automatisation mise en pause." else "Reprise de l'automatisation.",
    )
    syncKeepAliveService()
    serviceBridge?.onPauseToggled(nextPausedResult)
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
    phaseBeforePause = AutomationPhase.IDLE
    _state.update {
      it.copy(
        isRunning = false,
        isPaused = false,
        cooldownRemainingMs = 0L,
        postVerifyRemainingMs = 0L,
        hasFollowedCurrentTask = false,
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

  fun updatePhase(phase: AutomationPhase, handle: String? = _state.value.activeTargetHandle) {
    if (phase == AutomationPhase.PAUSED || phase == AutomationPhase.ERROR) return
    phaseBeforePause = phase
    _state.update { current ->
      if (current.isPaused) {
        current.copy(activeTargetHandle = handle)
      } else {
        current.copy(phase = phase, activeTargetHandle = handle)
      }
    }
  }

  fun updateTelemetry(telemetry: String) {
    _state.update { it.copy(hudTelemetry = telemetry) }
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
    statsModifiedLocally = true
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
    statsModifiedLocally = true
    _state.update {
      it.copy(
        skippedFullCount = it.skippedFullCount + 1,
        pendingRewardUsd = 0.0,
      )
    }
    persistStats()
  }

  fun beginCooldownCycle() {
    statsModifiedLocally = true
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
    statsModifiedLocally = true
    _state.update {
      it.copy(
        currentCycleLoops = 0,
        cooldownRemainingMs = 0L,
        hasFollowedCurrentTask = false,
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
    prefsModifiedLocally = true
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
    statsModifiedLocally = true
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
    scope.launch {
      initialLoadJob?.join()
      runCatching { repository?.resetStats() }
    }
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
        val updated = (listOf(entry) + state.logs).take(60)
        state.copy(logs = updated, hudTelemetry = message)
      }
    }
  }

  private fun syncKeepAliveService() {
    val ctx = appContext ?: return
    KeepAliveForegroundService.syncWithState(ctx, _state.value)
  }

  private fun persistPreferences() {
    scope.launch {
      initialLoadJob?.join()
      val s = _state.value
      runCatching {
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
  }

  private fun persistStats() {
    scope.launch {
      initialLoadJob?.join()
      val snapshot = _state.value
      runCatching {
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
}
