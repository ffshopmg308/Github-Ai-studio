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
  }

  fun init(context: Context) {
    if (initialized) return
    initialized = true
    val repo = AutomationRepository(context.applicationContext)
    repository = repo
    scope.launch {
      val saved = repo.settingsFlow.first()
      _state.update {
        it.copy(
          verifiedCount = saved.verifiedCount,
          currentCycleLoops = saved.currentCycleLoops,
          skippedFullCount = saved.skippedFullCount,
          totalCyclesCompleted = saved.totalCyclesCompleted,
          maxLoopsPerCycle = saved.maxLoopsPerCycle,
          preferredBrowserPackage = saved.preferredBrowserPackage,
          showOverlayWhenIdle = saved.showOverlayWhenIdle,
          ocrEnabled = saved.ocrEnabled,
        )
      }
    }
  }

  fun attachService(bridge: ServiceControlBridge) {
    serviceBridge = bridge
    _state.update { it.copy(isAccessibilityEnabled = true) }
    log(LogLevel.INFO, "Service d'accessibilité connecté.")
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
  }

  fun setAccessibilityEnabled(enabled: Boolean) {
    _state.update { it.copy(isAccessibilityEnabled = enabled) }
  }

  fun setOverlayPermissionGranted(granted: Boolean) {
    val changed = _state.value.isOverlayPermissionGranted != granted
    _state.update { it.copy(isOverlayPermissionGranted = granted) }
    if (changed) {
      serviceBridge?.onRefreshOverlayRequested()
    }
  }

  fun refreshOverlay() {
    serviceBridge?.onRefreshOverlayRequested()
  }

  fun startAutomation() {
    val current = _state.value
    if (!current.isAccessibilityEnabled) {
      log(LogLevel.WARNING, "Activez d'abord le service d'accessibilité Android.")
      return
    }
    _state.update {
      it.copy(
        isRunning = true,
        isPaused = false,
        hasFollowedCurrentTask = false,
        activeTargetHandle = null,
        phase = AutomationPhase.OPENING_CHROME,
      )
    }
    log(LogLevel.INFO, "Démarrage de l'automatisation (cycle max ${current.maxLoopsPerCycle} boucles).")
    serviceBridge?.onStartRequested()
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

  fun stopAutomation() {
    _state.update {
      it.copy(
        isRunning = false,
        isPaused = false,
        cooldownRemainingMs = 0L,
        postVerifyRemainingMs = 0L,
        hasFollowedCurrentTask = false,
        activeTargetHandle = null,
        phase = AutomationPhase.IDLE,
      )
    }
    log(LogLevel.INFO, "Automatisation arrêtée.")
    serviceBridge?.onStopRequested()
  }

  fun openBrowserTest() {
    serviceBridge?.onOpenBrowserRequested()
  }

  fun updatePhase(phase: AutomationPhase, handle: String? = _state.value.activeTargetHandle) {
    _state.update { it.copy(phase = phase, activeTargetHandle = handle) }
  }

  fun updateTelemetry(telemetry: String) {
    _state.update { it.copy(hudTelemetry = telemetry) }
  }

  fun setHasFollowedCurrentTask(followed: Boolean) {
    _state.update { it.copy(hasFollowedCurrentTask = followed) }
  }

  fun updatePostVerifyRemaining(remainingMs: Long) {
    _state.update { it.copy(postVerifyRemainingMs = remainingMs.coerceAtLeast(0L)) }
  }

  fun updateCooldownRemaining(remainingMs: Long) {
    _state.update { it.copy(cooldownRemainingMs = remainingMs.coerceAtLeast(0L)) }
  }

  fun recordVerifiedTask() {
    _state.update {
      it.copy(
        verifiedCount = it.verifiedCount + 1,
        currentCycleLoops = it.currentCycleLoops + 1,
      )
    }
    persistStats()
  }

  fun recordSkippedFullTask() {
    _state.update {
      it.copy(
        skippedFullCount = it.skippedFullCount + 1,
        currentCycleLoops = it.currentCycleLoops + 1,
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
  ) {
    _state.update {
      it.copy(
        maxLoopsPerCycle = maxLoopsPerCycle.coerceIn(1, 200),
        preferredBrowserPackage = preferredBrowserPackage,
        showOverlayWhenIdle = showOverlayWhenIdle,
        ocrEnabled = ocrEnabled,
      )
    }
    scope.launch {
      repository?.savePreferences(
        maxLoopsPerCycle = _state.value.maxLoopsPerCycle,
        preferredBrowserPackage = _state.value.preferredBrowserPackage,
        showOverlayWhenIdle = _state.value.showOverlayWhenIdle,
        ocrEnabled = _state.value.ocrEnabled,
      )
    }
  }

  fun resetStats() {
    _state.update {
      it.copy(
        verifiedCount = 0,
        currentCycleLoops = 0,
        skippedFullCount = 0,
        totalCyclesCompleted = 0,
      )
    }
    scope.launch { repository?.resetStats() }
    log(LogLevel.INFO, "Compteurs réinitialisés.")
  }

  fun log(level: LogLevel, message: String) {
    val entry =
      AutomationLogEntry(
        id = nextLogId++,
        timestampMs = System.currentTimeMillis(),
        level = level,
        message = message,
      )
    _state.update { state ->
      val updated = (listOf(entry) + state.logs).take(60)
      state.copy(logs = updated, hudTelemetry = message)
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
      )
    }
  }
}
