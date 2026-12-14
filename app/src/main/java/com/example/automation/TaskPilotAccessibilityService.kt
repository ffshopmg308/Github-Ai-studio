package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.provider.Browser
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class TaskPilotAccessibilityService :
  AccessibilityService(), AutomationCoordinator.ServiceControlBridge {

  private val scopeExceptionHandler =
    CoroutineExceptionHandler { _, throwable ->
      AutomationCoordinator.log(
        LogLevel.WARNING,
        "Récupération auto du moteur (${throwable.javaClass.simpleName}).",
      )
    }
  private val serviceScope =
    CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + scopeExceptionHandler)
  private val ocrRecognizer = OcrScreenRecognizer()
  private var overlay: FloatingCounterOverlay? = null
  private var automationLoopJob: Job? = null
  private var overlayObserverJob: Job? = null

  private var lastActionTimeMs = 0L
  private var lastDecisionKind: String? = null
  private var lastFollowTapTimeMs = 0L
  private var lastFollowTapY = -1
  private var preFollowedConfirmStreak = 0
  private var lastStartTapTimeMs = 0L
  private var hasConfirmedStartGreyOrStep4 = false
  private var awaitingProfileLinkAfterStart = false
  private var lastLinkTapTimeMs = 0L
  private var lastPromptTapTimeMs = 0L
  private var nextActionJitterMs = 0L
  private var awaitingInstagramUntilMs = 0L
  private var returningViaRecentsUntilMs = 0L
  private var recentsSwitchAttempts = 0
  private var lastScreenshotTimeMs = 0L
  private var waitingReasonCount = 0
  private var verifiedThisTask = false
  private var hasEnteredInstagramForTask = false
  private var firstEnteredInstagramMs = 0L
  private var hasClickedVerifyForTask = false
  private var verifyTapRetries = 0
  private var followReturnAttempts = 0
  private var lastUrlNavigateTimeMs = 0L
  private var activeDetectedBrowserPkg: String? = null
  private var currentEventStage = TaskEventStage.SELECT_TASK
  private var initialStageSynced = false
  private var returnBrowserSettlingUntilMs = 0L
  private var modalOpeningSettlingUntilMs = 0L
  private var nextTaskSettlingUntilMs = 0L
  private var lastSwipeUpTimeMs = 0L
  private var selectScrollSwipeCount = 0
  private var tooFastDetectedAtMs = 0L
  private var tooFastRetryCount = 0
  private var instagramProfileReadyAtMs = 0L
  private var followTapAttempts = 0
  private var followLinkReopenCount = 0
  private var ownAccountHandle: String? = null
  private var hasLeftBrowserAfterLinkTap = false
  private var sameTaskReopenCycles = 0
  private var lastTargetTaskKey: String? = null
  private var unexpectedWindowSinceMs = 0L
  private var brokenLinkRecoveryPending = false
  private var brokenLinkRecoveryRequestedAtMs = 0L
  private var confirmingBrokenTaskCancellationUntilMs = 0L
  private var lastTickHeartbeatMs = 0L
  private var lastStageProgressMs = 0L
  private var lastRecognitionDiagnosticMs = 0L
  private var lastEventWindowPkg: String? = null
  private var lastEventWindowTimeMs = 0L
  private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

  override fun onServiceConnected() {
    super.onServiceConnected()
    runCatching {
      serviceInfo =
        serviceInfo?.apply {
          flags =
            flags or
              AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
              AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
              AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
    }
    AutomationCoordinator.init(applicationContext)
    serviceScope.launch(Dispatchers.IO) { runCatching { ocrRecognizer.warmUp() } }

    overlay =
      FloatingCounterOverlay(
        serviceContext = this,
        onTogglePauseClick = {
          val state = AutomationCoordinator.state.value
          if (!state.isRunning) {
            AutomationCoordinator.startAutomation()
          } else {
            AutomationCoordinator.togglePause()
          }
        },
        onStopClick = {
          AutomationCoordinator.stopAutomation()
        },
        onCloseClick = {
          AutomationCoordinator.closeOverlayFromHud()
        },
      )

    AutomationCoordinator.attachService(this)
    KeepAliveForegroundService.syncWithState(applicationContext, AutomationCoordinator.state.value)
    runCatching { overlay?.ensureVisibleIfAllowed(AutomationCoordinator.state.value) }

    overlayObserverJob?.cancel()
    overlayObserverJob =
      serviceScope.launch {
        AutomationCoordinator.state.collectLatest { state ->
          runCatching { overlay?.update(state) }
        }
      }
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    val eventPkg = event?.packageName?.toString().orEmpty()
    if (
      eventPkg.isNotEmpty() &&
        eventPkg != packageName &&
        !eventPkg.contains("inputmethod") &&
        !eventPkg.contains("gboard") &&
        eventPkg != "com.android.systemui"
    ) {
      lastEventWindowPkg = eventPkg
      lastEventWindowTimeMs = System.currentTimeMillis()
    }
    val state = AutomationCoordinator.state.value
    val type = event?.eventType ?: return
    if (
      type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
        !state.isHudClosedByUser &&
        (state.isRunning || state.showOverlayWhenIdle)
    ) {
      runCatching { overlay?.ensureVisibleIfAllowed(state) }
    }
    if (!state.isRunning || state.isPaused) return
    val now = System.currentTimeMillis()
    val isStalled =
      state.phase != AutomationPhase.COOLDOWN_PAUSE &&
        lastTickHeartbeatMs > 0L &&
        (now - lastTickHeartbeatMs) > 12_000L
    if (automationLoopJob?.isActive != true || isStalled) {
      if (isStalled) {
        automationLoopJob?.cancel()
        automationLoopJob = null
      }
      startLoopIfNeeded()
    }
    if (
      type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
        type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
    ) {
      wakeSignal.trySend(Unit)
    }
  }

  override fun onInterrupt() {
    AutomationCoordinator.log(LogLevel.WARNING, "Service d'accessibilité interrompu.")
  }

  override fun onUnbind(intent: Intent?): Boolean {
    automationLoopJob?.cancel()
    overlayObserverJob?.cancel()
    runCatching { overlay?.hide() }
    KeepAliveForegroundService.stop(applicationContext)
    PowerDispatcherManager.shutdown()
    AutomationCoordinator.detachService()
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    automationLoopJob?.cancel()
    overlayObserverJob?.cancel()
    runCatching { overlay?.hide() }
    KeepAliveForegroundService.stop(applicationContext)
    PowerDispatcherManager.shutdown()
    AutomationCoordinator.detachService()
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onStartRequested() {
    val now = System.currentTimeMillis()
    resetPerTaskState()
    initialStageSynced = false
    lastActionTimeMs = 0L
    lastDecisionKind = null
    lastPromptTapTimeMs = 0L
    nextActionJitterMs = 0L
    activeDetectedBrowserPkg = null
    lastTickHeartbeatMs = now
    lastStageProgressMs = now
    AutomationCoordinator.refreshDeviceEnvironment(applicationContext)
    KeepAliveForegroundService.syncWithState(applicationContext, AutomationCoordinator.state.value)
    runCatching { overlay?.ensureVisibleIfAllowed(AutomationCoordinator.state.value) }

    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val currentPkg = runCatching { findTargetWindowRoot()?.packageName?.toString() }.getOrNull().orEmpty()
    if (AutomationConfig.isPackageInPreferredFamily(currentPkg, preferred)) {
      activeDetectedBrowserPkg = currentPkg
    } else {
      launchBrowserToTasksUrl()
    }
    startLoopIfNeeded()
  }

  override fun onPauseToggled(paused: Boolean) {
    KeepAliveForegroundService.syncWithState(applicationContext, AutomationCoordinator.state.value)
    if (!paused) {
      lastTickHeartbeatMs = System.currentTimeMillis()
      lastStageProgressMs = System.currentTimeMillis()
      if (AutomationCoordinator.state.value.phase != AutomationPhase.COOLDOWN_PAUSE) {
        initialStageSynced = false
        returnBrowserSettlingUntilMs = 0L
        nextTaskSettlingUntilMs = 0L
      }
      startLoopIfNeeded()
    }
  }

  override fun onStopRequested() {
    automationLoopJob?.cancel()
    automationLoopJob = null
    activeDetectedBrowserPkg = null
    resetPerTaskState()
    initialStageSynced = false
    lastPromptTapTimeMs = 0L
    nextActionJitterMs = 0L
  }

  override fun onOpenBrowserRequested() {
    launchBrowserToTasksUrl()
  }

  override fun onRefreshOverlayRequested() {
    runCatching { overlay?.reattachIfNeeded(AutomationCoordinator.state.value) }
  }

  override fun onWatchdogPulse() {
    val state = AutomationCoordinator.state.value
    if (!state.isHudClosedByUser && (state.isRunning || state.showOverlayWhenIdle)) {
      runCatching { overlay?.ensureVisibleIfAllowed(state) }
    }
    if (!state.isRunning || state.isPaused) return
    val now = System.currentTimeMillis()
    val stalledLoop =
      state.phase != AutomationPhase.COOLDOWN_PAUSE &&
        lastTickHeartbeatMs > 0L &&
        (now - lastTickHeartbeatMs) > 12_000L
    if (automationLoopJob?.isActive != true || stalledLoop) {
      if (stalledLoop) {
        AutomationCoordinator.log(LogLevel.WARNING, "Relance automatique du moteur (watchdog)…")
        automationLoopJob?.cancel()
        automationLoopJob = null
      }
      startLoopIfNeeded()
    }
    wakeSignal.trySend(Unit)
  }

  private fun advanceEventStage(next: TaskEventStage) {
    if (currentEventStage != next) {
      currentEventStage = next
      waitingReasonCount = 0
      lastStageProgressMs = System.currentTimeMillis()
    }
  }

  private fun resetPerTaskState() {
    verifiedThisTask = false
    hasEnteredInstagramForTask = false
    firstEnteredInstagramMs = 0L
    hasClickedVerifyForTask = false
    verifyTapRetries = 0
    followReturnAttempts = 0
    recentsSwitchAttempts = 0
    waitingReasonCount = 0
    lastDecisionKind = null
    lastFollowTapTimeMs = 0L
    lastFollowTapY = -1
    preFollowedConfirmStreak = 0
    lastStartTapTimeMs = 0L
    hasConfirmedStartGreyOrStep4 = false
    awaitingProfileLinkAfterStart = false
    lastLinkTapTimeMs = 0L
    awaitingInstagramUntilMs = 0L
    returningViaRecentsUntilMs = 0L
    returnBrowserSettlingUntilMs = 0L
    modalOpeningSettlingUntilMs = 0L
    nextTaskSettlingUntilMs = 0L
    lastSwipeUpTimeMs = 0L
    selectScrollSwipeCount = 0
    tooFastDetectedAtMs = 0L
    tooFastRetryCount = 0
    instagramProfileReadyAtMs = 0L
    followTapAttempts = 0
    followLinkReopenCount = 0
    hasLeftBrowserAfterLinkTap = false
    sameTaskReopenCycles = 0
    lastTargetTaskKey = null
    unexpectedWindowSinceMs = 0L
    brokenLinkRecoveryPending = false
    brokenLinkRecoveryRequestedAtMs = 0L
    confirmingBrokenTaskCancellationUntilMs = 0L
    currentEventStage = TaskEventStage.SELECT_TASK
    lastStageProgressMs = System.currentTimeMillis()
  }

  private fun startLoopIfNeeded() {
    if (automationLoopJob?.isActive == true) return
    lastTickHeartbeatMs = System.currentTimeMillis()
    automationLoopJob =
      serviceScope.launch {
        val initialPerf = AutomationCoordinator.state.value.performanceProfile
        delay(initialPerf.loopFloorDelayMs.coerceAtLeast(10L))
        while (isActive) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          val state = AutomationCoordinator.state.value
          if (!state.isRunning) break
          runCatching { overlay?.ensureVisibleIfAllowed(state) }

          if (state.isPaused) {
            delay(250L)
            continue
          }

          try {
            if (state.phase == AutomationPhase.COOLDOWN_PAUSE) {
              runCooldownTickLoop()
              continue
            }

            runSingleTick(state)
          } catch (ce: CancellationException) {
            throw ce
          } catch (t: Throwable) {
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Récupération d'erreur tick (${t.javaClass.simpleName}) — reprise auto…",
            )
            delay(350L)
            continue
          }

          val latestPerf = AutomationCoordinator.state.value.performanceProfile
          val pollDelay =
            if (System.currentTimeMillis() < returningViaRecentsUntilMs) latestPerf.recentsPollMs
            else latestPerf.stepPollIntervalMs
          val floorDelay = latestPerf.loopFloorDelayMs.coerceAtLeast(5L)
          delay(floorDelay)
          val remainingWait = (pollDelay - floorDelay).coerceAtLeast(5L)
          withTimeoutOrNull(remainingWait) {
            wakeSignal.receive()
          }
        }
      }
  }

  private suspend fun runCooldownTickLoop() {
    var remaining = AutomationCoordinator.state.value.cooldownRemainingMs
    if (remaining <= 0L) {
      remaining = AutomationConfig.COOLDOWN_DURATION_MS
    }
    var cooldownDeadlineMs = System.currentTimeMillis() + remaining
    AutomationCoordinator.log(
      LogLevel.INFO,
      "Cycle de ${AutomationCoordinator.state.value.maxLoopsPerCycle} tâches vérifiées terminé — Pause de 35 minutes.",
    )
    while (remaining > 0L) {
      lastTickHeartbeatMs = System.currentTimeMillis()
      lastStageProgressMs = lastTickHeartbeatMs
      val state = AutomationCoordinator.state.value
      if (!state.isRunning) return
      if (!state.isPaused) {
        remaining = (cooldownDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
        AutomationCoordinator.updateCooldownRemaining(remaining)
        if (remaining > 0L) {
          delay(minOf(1_000L, remaining))
        }
      } else {
        val pauseStart = System.currentTimeMillis()
        delay(400L)
        cooldownDeadlineMs += (System.currentTimeMillis() - pauseStart)
      }
    }
    AutomationCoordinator.finishCooldownCycle()
    AutomationCoordinator.log(LogLevel.SUCCESS, "Pause de 35 min terminée — Nouveau cycle lancé.")
    resetPerTaskState()
    initialStageSynced = false
    launchBrowserToTasksUrl()
    delay(2_000L)
  }

  private fun isHighSpecificityDecision(decision: ScreenDecision): Boolean =
    decision is ScreenDecision.TapResumeActiveTask ||
      decision is ScreenDecision.TapStartTask ||
      decision is ScreenDecision.TapProfileLink ||
      decision is ScreenDecision.TapOpenInInstagramPrompt ||
      decision is ScreenDecision.TapFollowButton ||
      decision is ScreenDecision.FollowVerified ||
      decision is ScreenDecision.TapRecentsBrowserCard ||
      decision is ScreenDecision.TapVerifySubscription ||
      decision is ScreenDecision.WaitAndTapNextTask ||
      decision is ScreenDecision.TapNextTaskImmediate ||
      decision is ScreenDecision.TapKeepTask ||
      decision is ScreenDecision.DismissWrongTaskModal ||
      decision is ScreenDecision.TapCancelUnfollowModal ||
      decision is ScreenDecision.DismissInstagramPopup ||
      decision is ScreenDecision.DismissBrowserBanner ||
      decision is ScreenDecision.InstagramProfileUnavailable ||
      decision is ScreenDecision.AlertInstagramBlockedOrLogin

  private fun refreshNextActionJitter(humanModeEnabled: Boolean, perf: PerformanceProfile) {
    nextActionJitterMs =
      if (humanModeEnabled && perf.humanJitterMaxMs > 0L) {
        Random.nextLong(0L, perf.humanJitterMaxMs + 1L)
      } else {
        0L
      }
  }

  private fun decisionKindKey(decision: ScreenDecision): String =
    when (decision) {
      is ScreenDecision.NavigateToTasksUrl -> "nav"
      is ScreenDecision.TapSubscriptionTask -> "sub"
      is ScreenDecision.TapResumeActiveTask -> "resume"
      is ScreenDecision.TapStartTask -> "start"
      is ScreenDecision.TapProfileLink -> "link"
      is ScreenDecision.TapOpenInInstagramPrompt -> "prompt"
      is ScreenDecision.TapFollowButton -> "follow"
      is ScreenDecision.FollowVerified -> "followed"
      is ScreenDecision.TapRecentsBrowserCard -> "recents"
      is ScreenDecision.TapVerifySubscription -> "verify"
      is ScreenDecision.WaitAndTapNextTask -> "wait_next"
      is ScreenDecision.TapNextTaskImmediate -> "skip_next"
      is ScreenDecision.TapKeepTask -> "keep"
      is ScreenDecision.DismissWrongTaskModal -> "dismiss"
      is ScreenDecision.TapCancelUnfollowModal -> "cancel_unfollow"
      is ScreenDecision.DismissInstagramPopup -> "dismiss_ig_popup"
      is ScreenDecision.DismissBrowserBanner -> "dismiss_browser_banner"
      is ScreenDecision.InstagramProfileUnavailable -> "ig_unavailable"
      is ScreenDecision.AlertInstagramBlockedOrLogin -> "alert"
      is ScreenDecision.WaitingForScreen -> "wait"
    }

  private fun getRealScreenDimensions(): Pair<Int, Int> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
      val bounds = wm?.currentWindowMetrics?.bounds
      if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
        return bounds.width() to bounds.height()
      }
    } else {
      val dm = DisplayMetrics()
      val displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
      val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
      @Suppress("DEPRECATION")
      display?.getRealMetrics(dm)
      if (dm.widthPixels > 0 && dm.heightPixels > 0) {
        return dm.widthPixels to dm.heightPixels
      }
    }
    val fallback = resources.displayMetrics
    return fallback.widthPixels to fallback.heightPixels
  }

  private suspend fun runSingleTick(state: AutomationState) {
    val now = System.currentTimeMillis()
    val perf = state.performanceProfile
    val workDispatcher = PowerDispatcherManager.dispatcherFor(perf)
    val (screenW, screenH) = getRealScreenDimensions()
    CalibrationCache.ensureScreenSize(screenW, screenH)

    // 0. Closed Event 5 (RETURN_TO_BROWSER): exclusively manage return from IG -> Browser without any risk of re-clicking Recents or browser edges!
    if (initialStageSynced && currentEventStage == TaskEventStage.RETURN_TO_BROWSER) {
      if (now < returningViaRecentsUntilMs) {
        val activePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (activePkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = now + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, activePkg, screenW, screenH, perf, workDispatcher)
        }
        return
      }
      if (now < returnBrowserSettlingUntilMs) {
        AutomationCoordinator.updateTelemetry("Stabilisation du navigateur avant vérification…")
        return
      }
    }

    if (now < modalOpeningSettlingUntilMs) {
      AutomationCoordinator.updateTelemetry("Ouverture de la fenêtre de tâche…")
      return
    }

    if (now < nextTaskSettlingUntilMs) {
      return
    }

    if (perf.stepTransitionDelayMs > 0L && (now - lastActionTimeMs) < perf.stepTransitionDelayMs) {
      return
    }

    val preferIgLite = state.useInstagramLiteIfAvailable && state.isInstagramLiteInstalled

    val root = findTargetWindowRoot()
    var precomputedOcrResult: OcrAnalysisResult? = null
    val pkg: String
    val captured: CapturedTree

    if (root == null) {
      val foregroundLikelyBrowser =
        (lastEventWindowPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
          (now - lastEventWindowTimeMs) < 12_000L) ||
          (activeDetectedBrowserPkg != null && lastEventWindowPkg == null)
      val canUseOcrFallback =
        state.effectiveOcrEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
      if (!canUseOcrFallback) {
        if (unexpectedWindowSinceMs == 0L) {
          unexpectedWindowSinceMs = now
        } else if (now - unexpectedWindowSinceMs >= 16_000L && now - lastUrlNavigateTimeMs >= 14_000L) {
          unexpectedWindowSinceMs = now
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Fenêtre perdue — retour automatique sur le navigateur…")
          if (!foregroundLikelyBrowser && (currentEventStage == TaskEventStage.SELECT_TASK || !initialStageSynced)) {
            launchBrowserToTasksUrl()
          } else {
            lastUrlNavigateTimeMs = now
            bringBrowserToFront(state.preferredBrowserPackage)
            nextTaskSettlingUntilMs = now + 900L
          }
        }
        return
      }

      val fallbackOcrCooldown = ocrRecognizer.effectiveCooldownMs(minOf(350L, perf.ocrThrottleMs))
      if (now - lastScreenshotTimeMs < fallbackOcrCooldown) {
        return
      }

      val fallbackPkg =
        when {
          initialStageSynced && currentEventStage == TaskEventStage.FOLLOW_PROFILE ->
            AutomationConfig.INSTAGRAM_PACKAGE
          else ->
            activeDetectedBrowserPkg
              ?: lastEventWindowPkg?.takeIf {
                it in AutomationConfig.SUPPORTED_BROWSER_PACKAGES ||
                  it in AutomationConfig.INSTAGRAM_PACKAGES
              }
              ?: resolveInstalledBrowserPackage(state.preferredBrowserPackage)
              ?: state.preferredBrowserPackage
        }

      lastScreenshotTimeMs = System.currentTimeMillis()
      val recentlyTappedFollow =
        lastFollowTapTimeMs > 0L && (now - lastFollowTapTimeMs) in 200L..16_000L
      val ocrOnly =
        withTimeoutOrNull(4_500L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = fallbackPkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = state.hasFollowedCurrentTask,
              preferInstagramLite = preferIgLite,
              isReturningViaRecents = false,
              preferredBrowserPackage = state.preferredBrowserPackage,
              recentlyTappedFollow = recentlyTappedFollow,
              lastFollowTapY = lastFollowTapY,
              isBrowserOnInstagramHint = initialStageSynced && currentEventStage == TaskEventStage.FOLLOW_PROFILE,
              isOnPrSocialHint = !initialStageSynced || currentEventStage != TaskEventStage.FOLLOW_PROFILE,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = if (initialStageSynced) currentEventStage else null,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }
        }

      // If OS screenshot API or ML Kit failed/timed out transiently, wait cleanly instead of forcing "Fenêtre perdue"!
      if (ocrOnly == null && ocrRecognizer.lastScreenshotErrorCode != 0) {
        return
      }

      if (ocrOnly == null || ocrOnly.recognizedLineCount == 0) {
        if (unexpectedWindowSinceMs == 0L) {
          unexpectedWindowSinceMs = now
        } else if (now - unexpectedWindowSinceMs >= 16_000L && now - lastUrlNavigateTimeMs >= 14_000L) {
          unexpectedWindowSinceMs = now
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Fenêtre perdue — retour automatique sur le navigateur…")
          if (!foregroundLikelyBrowser && (currentEventStage == TaskEventStage.SELECT_TASK || !initialStageSynced)) {
            launchBrowserToTasksUrl()
          } else {
            lastUrlNavigateTimeMs = now
            bringBrowserToFront(state.preferredBrowserPackage)
            nextTaskSettlingUntilMs = now + 900L
          }
        }
        return
      }

      val ocrNodes = ocrOnly.recognizedNodes
      val ocrDecision = ocrOnly.decision
      val ocrHasPrSocial = isOnPrSocialBrowserPage(ocrNodes, screenH)
      val ocrHasIg =
        !ocrHasPrSocial &&
          (isOnInstagramBrowserScreen(ocrNodes, screenH) ||
            NodeCalibrator.hasInstagramProfileStructure(ocrNodes, screenH) ||
            ocrDecision is ScreenDecision.TapFollowButton ||
            ocrDecision is ScreenDecision.FollowVerified)
      val ocrHasResolver = ocrDecision is ScreenDecision.TapOpenInInstagramPrompt
      val recognizedScreen =
        ocrHasPrSocial ||
          ocrHasIg ||
          ocrHasResolver ||
          ocrDecision !is ScreenDecision.WaitingForScreen

      if (!recognizedScreen) {
        if (unexpectedWindowSinceMs == 0L) {
          unexpectedWindowSinceMs = now
        } else {
          val lostTimeoutMs = if (foregroundLikelyBrowser) 22_000L else 14_000L
          if (now - unexpectedWindowSinceMs >= lostTimeoutMs && now - lastUrlNavigateTimeMs >= 14_000L) {
            unexpectedWindowSinceMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fenêtre perdue — retour automatique sur le navigateur…")
            if (!foregroundLikelyBrowser && (currentEventStage == TaskEventStage.SELECT_TASK || !initialStageSynced)) {
              launchBrowserToTasksUrl()
            } else {
              lastUrlNavigateTimeMs = now
              bringBrowserToFront(state.preferredBrowserPackage)
              nextTaskSettlingUntilMs = now + 900L
            }
          }
        }
        return
      }

      unexpectedWindowSinceMs = 0L
      val resolvedBrowserPkg =
        activeDetectedBrowserPkg
          ?: resolveInstalledBrowserPackage(state.preferredBrowserPackage)
          ?: state.preferredBrowserPackage
      pkg =
        when {
          ocrHasResolver -> "android"
          ocrHasPrSocial -> resolvedBrowserPkg
          ocrHasIg && !isOnInstagramBrowserScreen(ocrNodes, screenH) -> AutomationConfig.INSTAGRAM_PACKAGE
          else -> fallbackPkg
        }
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
        activeDetectedBrowserPkg = pkg
      }
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES || ocrHasResolver) {
        hasLeftBrowserAfterLinkTap = true
      }
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
      }
      captured = CapturedTree(snapshots = ocrNodes, rawNodes = emptyMap())
      precomputedOcrResult = ocrOnly
    } else {
      val rootPkg = root.packageName?.toString().orEmpty()
      val isResolverPkg =
        rootPkg == "android" ||
          rootPkg == "com.android.intentresolver" ||
          rootPkg == "com.huawei.android.internal.app" ||
          rootPkg == "com.miui.resolver" ||
          rootPkg.contains("resolver", ignoreCase = true) ||
          rootPkg.contains("chooser", ignoreCase = true)
      val isExpectedApp =
        rootPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES ||
          rootPkg in AutomationConfig.INSTAGRAM_PACKAGES ||
          isResolverPkg ||
          rootPkg == "com.android.systemui"
      if (isExpectedApp) {
        unexpectedWindowSinceMs = 0L
      } else {
        if (unexpectedWindowSinceMs == 0L) {
          unexpectedWindowSinceMs = now
        } else if (now - unexpectedWindowSinceMs >= 10_000L && now - lastUrlNavigateTimeMs >= 10_000L) {
          unexpectedWindowSinceMs = now
          lastUrlNavigateTimeMs = now
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Appli inattendue ($rootPkg) — retour sur le navigateur…")
          if (currentEventStage == TaskEventStage.SELECT_TASK || !initialStageSynced) {
            launchBrowserToTasksUrl()
          } else {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          nextTaskSettlingUntilMs = now + 900L
          return
        }
      }
      pkg = rootPkg
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
        activeDetectedBrowserPkg = pkg
      }
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES || isResolverPkg) {
        hasLeftBrowserAfterLinkTap = true
      }
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
      }
      captured = captureTree(root, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled)
    }

    val isOnPrSocial =
      pkg !in AutomationConfig.INSTAGRAM_PACKAGES &&
        isOnPrSocialBrowserPage(captured.snapshots, screenH)

    if (isOnPrSocial) {
      NodeCalibrator.extractOwnCompteHandle(captured.snapshots, screenH)?.let { own ->
        ownAccountHandle = own
      }
    }

    if (isOnPrSocial &&
      currentEventStage == TaskEventStage.SELECT_TASK &&
      state.phase == AutomationPhase.OPENING_CHROME
    ) {
      AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
    }

    val isBrowserOnIg =
      pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
        (!isOnPrSocial && isOnInstagramBrowserScreen(captured.snapshots, screenH))

    if (isBrowserOnIg) {
      hasLeftBrowserAfterLinkTap = true
      hasEnteredInstagramForTask = true
      if (firstEnteredInstagramMs == 0L) {
        firstEnteredInstagramMs = now
      }
    }

    // Check Event 5 completion / continuation using fresh foreground window & IG state
    if (initialStageSynced && currentEventStage == TaskEventStage.RETURN_TO_BROWSER) {
      val backSafelyInBrowser = pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES && !isBrowserOnIg
      if (backSafelyInBrowser) {
        returningViaRecentsUntilMs = 0L
        recentsSwitchAttempts = 0
        returnBrowserSettlingUntilMs = 0L
        advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      } else {
        if (now - lastActionTimeMs >= maxOf(900L, perf.returnSettlementMs * 3L)) {
          triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        } else {
          AutomationCoordinator.updateTelemetry("Retour sur le navigateur…")
        }
        return
      }
    }

    // Auto-close Event 3 (OPEN_PROFILE_LINK) and open Event 4 (FOLLOW_PROFILE) the moment Instagram appears!
    if (initialStageSynced &&
      currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
      (pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg)
    ) {
      awaitingInstagramUntilMs = 0L
      awaitingProfileLinkAfterStart = false
      advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
    }

    val expectedStageArg = if (initialStageSynced) currentEventStage else null

    val treeDecision =
      precomputedOcrResult?.decision
        ?: withContext(workDispatcher) {
          NodeCalibrator.analyzeScreen(
            packageName = pkg,
            nodes = captured.snapshots,
            screenWidth = screenW,
            screenHeight = screenH,
            hasFollowedCurrentTask = state.hasFollowedCurrentTask,
            preferInstagramLite = preferIgLite,
            expectedStage = expectedStageArg,
            knownOwnCompteHandle = ownAccountHandle,
          )
        }

    if (treeDecision is ScreenDecision.TapFollowButton) {
      hasEnteredInstagramForTask = true
      if (firstEnteredInstagramMs == 0L) {
        firstEnteredInstagramMs = now
      }
    }

    if (lastStartTapTimeMs > 0L) {
      val treeShowsGreyOrStep4 =
        treeDecision is ScreenDecision.TapProfileLink ||
          (treeDecision is ScreenDecision.WaitingForScreen &&
            (treeDecision.reason.contains("gris", ignoreCase = true) ||
              treeDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true))) ||
          NodeCalibrator.hasActiveStep4Markers(captured.snapshots)
      if (treeShowsGreyOrStep4) {
        hasConfirmedStartGreyOrStep4 = true
      }
    }

    var finalDecision = treeDecision

    val shouldUseOcr =
      precomputedOcrResult == null &&
        state.effectiveOcrEnabled &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES ||
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
          treeDecision is ScreenDecision.WaitingForScreen)

    val forceCriticalStartOrVerifyOcr =
      (treeDecision is ScreenDecision.TapStartTask ||
        treeDecision is ScreenDecision.TapVerifySubscription) &&
        (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(140L))

    val effectiveOcrThrottle = ocrRecognizer.effectiveCooldownMs(perf.ocrThrottleMs)
    if (shouldUseOcr && (forceCriticalStartOrVerifyOcr || (now - lastScreenshotTimeMs >= effectiveOcrThrottle))) {
      lastScreenshotTimeMs = System.currentTimeMillis()
      val recentlyTappedFollow =
        lastFollowTapTimeMs > 0L && (now - lastFollowTapTimeMs) in 200L..16_000L
      val ocrResult =
        withTimeoutOrNull(4_500L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = pkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = state.hasFollowedCurrentTask,
              preferInstagramLite = preferIgLite,
              isReturningViaRecents = false,
              preferredBrowserPackage = state.preferredBrowserPackage,
              recentlyTappedFollow = recentlyTappedFollow,
              lastFollowTapY = lastFollowTapY,
              isBrowserOnInstagramHint = isBrowserOnIg,
              isOnPrSocialHint = isOnPrSocial,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = expectedStageArg,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }
        }

      // Rate-limited trace: distinguish an empty Chromium accessibility tree from OCR failure.
      val diagnosticNow = System.currentTimeMillis()
      if ((treeDecision is ScreenDecision.WaitingForScreen ||
          ocrResult == null ||
          ocrResult.recognizedLineCount == 0) &&
        diagnosticNow - lastRecognitionDiagnosticMs >= 8_000L
      ) {
        lastRecognitionDiagnosticMs = diagnosticNow
        val treeTextCount = captured.snapshots.count {
          !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank()
        }
        val ocrSummary = ocrResult?.let {
          "OCR=${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}{it.recognizedLineCount} lignes/${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}{it.decision.javaClass.simpleName}"
        } ?: "OCR indisponible(code=${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}{ocrRecognizer.lastScreenshotErrorCode})"
        AutomationCoordinator.log(
          LogLevel.WARNING,
          "Diagnostic reconnaissance: app=${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}pkg, nœuds=${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}{captured.snapshots.size}, textes=${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}treeTextCount, arbre=${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}{treeDecision.javaClass.simpleName}, ${'
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
}ocrSummary",
        )
      }

      if (ocrResult != null) {
        val ocrDecision = ocrResult.decision
        if (lastStartTapTimeMs > 0L) {
          val ocrShowsGreyOrStep4 =
            ocrDecision is ScreenDecision.TapProfileLink ||
              (ocrDecision is ScreenDecision.WaitingForScreen &&
                (ocrDecision.reason.contains("gris", ignoreCase = true) ||
                  ocrDecision.reason.contains("Attente du lien profil Instagram", ignoreCase = true)))
          if (ocrShowsGreyOrStep4) {
            hasConfirmedStartGreyOrStep4 = true
          }
        }
        if (ocrDecision is ScreenDecision.TapFollowButton && !isOnPrSocial) {
          hasEnteredInstagramForTask = true
          if (firstEnteredInstagramMs == 0L) {
            firstEnteredInstagramMs = System.currentTimeMillis()
          }
        }
        val blockPrematureOcrFollowVerified =
          ocrDecision is ScreenDecision.FollowVerified &&
            (isOnPrSocial ||
              (treeDecision is ScreenDecision.TapFollowButton && lastFollowTapTimeMs == 0L) ||
              (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg))
        val ocrBlocksStaleStart =
          treeDecision is ScreenDecision.TapStartTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeBlocksStaleStart =
          ocrDecision is ScreenDecision.TapStartTask &&
            (treeDecision is ScreenDecision.TapProfileLink ||
              NodeCalibrator.hasActiveStep4Markers(captured.snapshots) ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                (treeDecision.reason.contains("gris", ignoreCase = true) ||
                  treeDecision.reason.contains("rebours", ignoreCase = true))))
        val ocrBlocksStaleVerify =
          treeDecision is ScreenDecision.TapVerifySubscription &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            ocrDecision.reason.contains("gris", ignoreCase = true)
        val treeBlocksStaleVerify =
          ocrDecision is ScreenDecision.TapVerifySubscription &&
            treeDecision is ScreenDecision.WaitingForScreen &&
            treeDecision.reason.contains("gris", ignoreCase = true)
        val ocrBlocksStaleSelect =
          treeDecision is ScreenDecision.TapSubscriptionTask &&
            ocrDecision is ScreenDecision.WaitingForScreen &&
            (ocrDecision.reason.contains("Tâche en cours", ignoreCase = true) ||
              ocrDecision.reason.contains("gris", ignoreCase = true) ||
              ocrDecision.reason.contains("rebours", ignoreCase = true) ||
              ocrDecision.reason.contains("Transition", ignoreCase = true))
        val treeActiveBanner =
          NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val treeBlocksStaleSelect =
          ocrDecision is ScreenDecision.TapSubscriptionTask &&
            ((treeActiveBanner.hasBanner && !treeActiveBanner.isNonInstagram) ||
              treeDecision is ScreenDecision.TapResumeActiveTask ||
              (treeDecision is ScreenDecision.WaitingForScreen &&
                treeDecision.reason.contains("Tâche en cours", ignoreCase = true)))
        when {
          blockPrematureOcrFollowVerified -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleStart -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleStart -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleVerify -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleVerify -> {
            finalDecision = treeDecision
          }
          ocrBlocksStaleSelect -> {
            finalDecision = ocrDecision
          }
          treeBlocksStaleSelect -> {
            finalDecision = treeDecision
          }
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision =
              when {
                ocrDecision is ScreenDecision.TapStartTask &&
                  treeDecision is ScreenDecision.TapStartTask ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.TapProfileLink &&
                  treeDecision is ScreenDecision.TapProfileLink ->
                  ocrDecision.copy(
                    targetHandle = treeDecision.targetHandle ?: ocrDecision.targetHandle,
                    rewardUsd = treeDecision.rewardUsd ?: ocrDecision.rewardUsd,
                  )
                ocrDecision is ScreenDecision.WaitAndTapNextTask &&
                  treeDecision is ScreenDecision.WaitAndTapNextTask ->
                  ocrDecision.copy(
                    isConfirmedVerification =
                      ocrDecision.isConfirmedVerification || treeDecision.isConfirmedVerification,
                  )
                ocrDecision is ScreenDecision.TapVerifySubscription &&
                  treeDecision is ScreenDecision.TapVerifySubscription ->
                  ocrDecision.copy(
                    isTooFastRetry = ocrDecision.isTooFastRetry || treeDecision.isTooFastRetry,
                  )
                else -> ocrDecision
              }
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
          }
          treeDecision is ScreenDecision.WaitingForScreen &&
            !(isBrowserOnIg && ocrDecision is ScreenDecision.NavigateToTasksUrl) -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapResumeActiveTask -> {
            finalDecision = ocrDecision
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
          }
        }
      }
    }

    // Startup sync: lock onto the real on-screen event on first concrete detection after Start/Resume
    if (!initialStageSynced) {
      when {
        pkg in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnIg -> {
          currentEventStage = TaskEventStage.FOLLOW_PROFILE
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapVerifySubscription -> {
          currentEventStage = TaskEventStage.VERIFY_SUBSCRIPTION
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.WaitAndTapNextTask -> {
          currentEventStage = TaskEventStage.POST_VERIFY_AND_NEXT
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapProfileLink -> {
          currentEventStage = TaskEventStage.OPEN_PROFILE_LINK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapStartTask ||
          (finalDecision is ScreenDecision.WaitingForScreen &&
            (finalDecision.reason.contains("gris", ignoreCase = true) ||
              finalDecision.reason.contains("rebours", ignoreCase = true))) -> {
          currentEventStage = TaskEventStage.START_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapResumeActiveTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
        finalDecision is ScreenDecision.TapSubscriptionTask -> {
          currentEventStage = TaskEventStage.SELECT_TASK
          initialStageSynced = true
        }
      }
    } else {
      // Closed-gate pre-action promotions (only forward along the pipeline)
      when {
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapStartTask ->
          advanceEventStage(TaskEventStage.START_TASK)
        currentEventStage == TaskEventStage.SELECT_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.START_TASK &&
          finalDecision is ScreenDecision.TapProfileLink ->
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
        currentEventStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (finalDecision is ScreenDecision.TapFollowButton || finalDecision is ScreenDecision.FollowVerified) ->
          advanceEventStage(TaskEventStage.FOLLOW_PROFILE)
        currentEventStage == TaskEventStage.VERIFY_SUBSCRIPTION &&
          finalDecision is ScreenDecision.WaitAndTapNextTask ->
          advanceEventStage(TaskEventStage.POST_VERIFY_AND_NEXT)
        currentEventStage == TaskEventStage.POST_VERIFY_AND_NEXT &&
          finalDecision is ScreenDecision.TapVerifySubscription ->
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
      }
    }

    val decisionReadyNs = System.nanoTime()
    val currentKind = decisionKindKey(finalDecision)
    val isActionable = finalDecision !is ScreenDecision.WaitingForScreen
    if (isActionable && currentKind == lastDecisionKind) {
      val baseSameCooldown =
        when (currentKind) {
          "start" -> maxOf(1_500L, perf.sameActionDebounceMs)
          "verify" -> maxOf(2_600L, perf.sameActionDebounceMs)
          "sub", "resume", "wait_next", "skip_next" -> maxOf(1_400L, perf.sameActionDebounceMs)
          "keep", "dismiss", "cancel_unfollow", "dismiss_ig_popup", "dismiss_browser_banner", "ig_unavailable" -> maxOf(1_200L, perf.sameActionDebounceMs)
          else -> perf.sameActionDebounceMs
        }
      val sameCooldown =
        baseSameCooldown +
          if (state.humanModeEnabled) nextActionJitterMs else 0L
      if (System.currentTimeMillis() - lastActionTimeMs < sameCooldown) {
        return
      }
    }

    fun executeActionClick(
      snapshot: UiNodeSnapshot,
      tapX: Int,
      tapY: Int,
      rawNodes: Map<Int, AccessibilityNodeInfo> = captured.rawNodes,
      allowDodgeRight: Boolean = true,
    ): Boolean {
      val tapped =
        performCalibratedClick(
          rawNodes = rawNodes,
          snapshot = snapshot,
          tapX = tapX,
          tapY = tapY,
          screenW = screenW,
          screenH = screenH,
          allowDodgeRight = allowDodgeRight,
        )
      if (tapped) {
        lastStageProgressMs = System.currentTimeMillis()
        val latencyMs = ((System.nanoTime() - decisionReadyNs) / 1_000_000L).coerceAtLeast(1L)
        AutomationCoordinator.updateReactionLatency(latencyMs)
      }
      return tapped
    }

    if (now < confirmingBrokenTaskCancellationUntilMs && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val confirmCancelBtn = NodeCalibrator.findConfirmCancelTaskButton(captured.snapshots, screenW, screenH)
      if (confirmCancelBtn != null) {
        val confirmed = executeActionClick(confirmCancelBtn, confirmCancelBtn.bounds.centerX, confirmCancelBtn.bounds.centerY)
        if (confirmed) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "✓ Annulation de la tâche bloquée confirmée")
          return
        }
      }
      if (!NodeCalibrator.hasCancelConfirmationMarkers(captured.snapshots) &&
        (confirmingBrokenTaskCancellationUntilMs - now) < 5_500L
      ) {
        confirmingBrokenTaskCancellationUntilMs = 0L
      }
    }

    if (brokenLinkRecoveryPending && isOnPrSocial && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      val brokenBtn = NodeCalibrator.findBrokenLinkButton(captured.snapshots, screenW, screenH)
      if (brokenBtn != null) {
        val clickedBroken = executeActionClick(brokenBtn, brokenBtn.bounds.centerX, brokenBtn.bounds.centerY)
        if (clickedBroken) {
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 900L
          lastDecisionKind = "skip_next"
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.WARNING, "⏭ Lien Instagram invalide/bloqué — signalement automatique")
          return
        }
      }
      if (sameTaskReopenCycles >= 3) {
        val cancelBtn = NodeCalibrator.findCancelTaskButton(captured.snapshots, screenW, screenH)
        if (cancelBtn != null) {
          val clickedCancel = executeActionClick(cancelBtn, cancelBtn.bounds.centerX, cancelBtn.bounds.centerY)
          if (clickedCancel) {
            val clickedAt = System.currentTimeMillis()
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            confirmingBrokenTaskCancellationUntilMs = clickedAt + 7_500L
            nextTaskSettlingUntilMs = clickedAt + 700L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = clickedAt
            AutomationCoordinator.log(LogLevel.WARNING, "⏭ Tâche bloquée annulée — passage à la suivante")
            return
          }
        }
      }
      val elapsedSinceRequest = now - brokenLinkRecoveryRequestedAtMs
      if (!NodeCalibrator.hasActiveStep4Markers(captured.snapshots) && elapsedSinceRequest > 5_500L) {
        brokenLinkRecoveryPending = false
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs || isOnPrSocial) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 9_000L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        launchBrowserToTasksUrl()
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapSubscriptionTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.clearPendingReward()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          modalOpeningSettlingUntilMs = clickedAt + 420L
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Tâche IG sélectionnée")
        }
      }

      is ScreenDecision.TapResumeActiveTask -> {
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          modalOpeningSettlingUntilMs = clickedAt + 420L
          if (state.hasFollowedCurrentTask && hasEnteredInstagramForTask) {
            initialStageSynced = true
            advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          } else {
            // Resumed modal may open at Step 3 (Commencer) or Step 4 (Link) — sync dynamically on next frame
            initialStageSynced = false
            advanceEventStage(TaskEventStage.SELECT_TASK)
          }
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Reprise « Tâche en cours » (Continuer)")
        }
      }

      is ScreenDecision.TapStartTask -> {
        if (lastStartTapTimeMs > 0L) {
          val sinceStartMs = now - lastStartTapTimeMs
          if (NodeCalibrator.hasActiveStep4Markers(captured.snapshots)) {
            hasConfirmedStartGreyOrStep4 = true
            AutomationCoordinator.updateTelemetry("Tâche en cours — attente du lien www.instagram.com…")
            return
          }
          if (hasConfirmedStartGreyOrStep4 && sinceStartMs < 15_000L) {
            AutomationCoordinator.updateTelemetry("« Commencer » cliqué/gris — attente du lien www.instagram.com…")
            return
          }
          if (sinceStartMs < 6_500L) {
            AutomationCoordinator.updateTelemetry("Attente validation « Commencer » (${(sinceStartMs / 1_000L) + 1}s)…")
            return
          }
        }
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          resetPerTaskState()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = true)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.START_TASK)
          lastStartTapTimeMs = clickedAt
          awaitingProfileLinkAfterStart = true
          hasConfirmedStartGreyOrStep4 = false
          CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val handleInfo = finalDecision.targetHandle?.let { " $it" }.orEmpty()
          val rewardInfo = finalDecision.rewardUsd?.let { String.format(java.util.Locale.US, " ($%.4f)", it) }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Clic « Commencer »$handleInfo$rewardInfo")
        }
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        val minLinkWait =
          if (!hasLeftBrowserAfterLinkTap && lastLinkTapTimeMs > 0L) {
            maxOf(4_500L, perf.sameActionDebounceMs * 6L)
          } else {
            maxOf(2_400L, perf.sameActionDebounceMs * 4L)
          }
        if (now - lastLinkTapTimeMs < minLinkWait) return
        val taskKey = finalDecision.targetHandle ?: state.activeTargetHandle ?: "${finalDecision.tapY}"
        if (lastTargetTaskKey != taskKey) {
          sameTaskReopenCycles = 0
          lastTargetTaskKey = taskKey
        }
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd, resetPrevious = false)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        val tapped =
          executeActionClick(
            snapshot = finalDecision.node,
            tapX = finalDecision.tapX,
            tapY = finalDecision.tapY,
            allowDodgeRight = false,
          )
        if (tapped) {
          CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          hasLeftBrowserAfterLinkTap = false
          awaitingProfileLinkAfterStart = false
          hasConfirmedStartGreyOrStep4 = true
          lastLinkTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          val handleInfo = (finalDecision.targetHandle ?: state.activeTargetHandle)?.let { " $it" }.orEmpty()
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture du profil$handleInfo")
        }
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        val minPromptWait = maxOf(900L, perf.sameActionDebounceMs * 2L)
        if (now - lastPromptTapTimeMs < minPromptWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          initialStageSynced = true
          lastPromptTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          refreshNextActionJitter(state.humanModeEnabled, perf)
          awaitingInstagramUntilMs = clickedAt + 12_000L
          AutomationCoordinator.log(LogLevel.INFO, "→ Ouverture dans ${finalDecision.promptLabel}")
        }
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        hasLeftBrowserAfterLinkTap = true
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        awaitingProfileLinkAfterStart = false
        preFollowedConfirmStreak = 0

        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        // Reopen at most ONCE if an obviously stale previous profile stayed on screen; never loop endlessly (handles may have been renamed).
        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          instagramProfileReadyAtMs = 0L
          if (elapsedInIg >= 3_500L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Ancien profil affiché (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Redirection vers @$expectedHandle en cours…")
          return
        }

        val hasProfileStructure =
          finalDecision.node.className == "color.InstagramFollow" ||
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
            expectedHandleVisible ||
            isBrowserOnIg

        val looksLikeFeedScreen =
          expectedHandle != null &&
            !expectedHandleVisible &&
            NodeCalibrator.looksLikeInstagramFeedScreen(captured.snapshots, screenH)

        if (looksLikeFeedScreen || (!hasProfileStructure && elapsedInIg >= 5_500L)) {
          if (followLinkReopenCount < 1) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Fil d'actualité / hors profil détecté — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente du profil @$expectedHandle…")
          return
        }

        if (!hasProfileStructure && elapsedInIg < 4_500L) {
          instagramProfileReadyAtMs = 0L
          AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
          return
        }

        if (expectedHandle != null && !expectedHandleVisible && elapsedInIg < 2_200L) {
          AutomationCoordinator.updateTelemetry("Attente affichage de @$expectedHandle…")
          return
        }

        if (instagramProfileReadyAtMs == 0L) {
          instagramProfileReadyAtMs = now
        }
        val settleSinceReady = now - instagramProfileReadyAtMs
        if (settleSinceReady < 480L) {
          AutomationCoordinator.updateTelemetry("Stabilisation du profil Instagram…")
          return
        }

        if (followTapAttempts >= 4) {
          sameTaskReopenCycles++
          followTapAttempts = 0
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » bloqué 3× — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Suivre » sans réaction — réouverture du profil…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          return
        }

        val minFollowWait = maxOf(3_200L, perf.sameActionDebounceMs * 4L)
        if (lastFollowTapTimeMs > 0L && now - lastFollowTapTimeMs < minFollowWait) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          followTapAttempts++
          CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
          lastFollowTapTimeMs = System.currentTimeMillis()
          lastFollowTapY = finalDecision.tapY
          lastDecisionKind = currentKind
          lastActionTimeMs = lastFollowTapTimeMs
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (followTapAttempts > 1) "→ Nouvel essai sur « Suivre » (#$followTapAttempts)"
            else "→ Clic sur « Suivre »",
          )
        }
      }

      is ScreenDecision.FollowVerified -> {
        // Safety guard: never treat pr.social or a pre-link state as followed!
        if ((isOnPrSocial && pkg !in AutomationConfig.INSTAGRAM_PACKAGES) ||
          (!hasEnteredInstagramForTask && pkg !in AutomationConfig.INSTAGRAM_PACKAGES)
        ) {
          preFollowedConfirmStreak = 0
          AutomationCoordinator.updateTelemetry("Attente ouverture du profil Instagram…")
          return
        }
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        val expectedHandle = state.activeTargetHandle?.trim()?.removePrefix("@")?.lowercase()
        val visibleHandle = NodeCalibrator.detectVisibleInstagramHandle(captured.snapshots, screenW, screenH)
        val expectedHandleVisible =
          expectedHandle == null ||
            NodeCalibrator.containsExpectedInstagramHandle(captured.snapshots, expectedHandle, screenH)

        if (expectedHandle != null &&
          !expectedHandleVisible &&
          visibleHandle != null &&
          visibleHandle != expectedHandle &&
          !visibleHandle.contains(expectedHandle) &&
          !expectedHandle.contains(visibleHandle) &&
          followLinkReopenCount < 1
        ) {
          preFollowedConfirmStreak = 0
          if (elapsedInIg >= 3_800L) {
            followLinkReopenCount++
            sameTaskReopenCycles++
            hasEnteredInstagramForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            lastFollowTapTimeMs = 0L
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram incorrect (@$visibleHandle) — réouverture du lien…")
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            bringBrowserToFront(state.preferredBrowserPackage)
            return
          }
          AutomationCoordinator.updateTelemetry("Attente redirection vers @$expectedHandle…")
          return
        }

        // If Follow was NOT tapped by us during this task, guard against stale previous IG profile screens
        // or premature matches before the target profile actually finishes loading.
        if (lastFollowTapTimeMs == 0L) {
          if (lastLinkTapTimeMs == 0L && pkg !in AutomationConfig.INSTAGRAM_PACKAGES && !isBrowserOnIg) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Attente ouverture du lien Instagram…")
            return
          }
          val hasProfileLoaded =
            NodeCalibrator.hasInstagramProfileStructure(captured.snapshots, screenH) ||
              expectedHandleVisible ||
              isBrowserOnIg
          if (!hasProfileLoaded && elapsedInIg < 6_000L) {
            preFollowedConfirmStreak = 0
            AutomationCoordinator.updateTelemetry("Chargement du profil Instagram…")
            return
          }
          preFollowedConfirmStreak++
          val elapsedSinceLink = if (lastLinkTapTimeMs > 0L) now - lastLinkTapTimeMs else elapsedInIg
          val minIgWait = if (expectedHandle != null && !expectedHandleVisible) 4_800L else 4_200L
          val minStreak = if (expectedHandle != null && !expectedHandleVisible) 5 else 4
          if (preFollowedConfirmStreak < minStreak || elapsedInIg < minIgWait || elapsedSinceLink < 4_200L) {
            val remSec = ((maxOf(minIgWait - elapsedInIg, 4_200L - elapsedSinceLink)).coerceAtLeast(0L) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("Vérification du profil sur Instagram (${remSec}s)…")
            return
          }
        }
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        awaitingProfileLinkAfterStart = false
        followReturnAttempts = 0
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        AutomationCoordinator.log(LogLevel.SUCCESS, "✓ Suivi confirmé (${finalDecision.matchedLabel})")

        // Keep Instagram in foreground long enough after tapping Follow so the follow request completes cleanly
        val minFollowDwell =
          if (lastFollowTapTimeMs > 0L) {
            val targetAt = lastFollowTapTimeMs + maxOf(1_500L, perf.postVerifyFollowDelayMs * 4L)
            (targetAt - System.currentTimeMillis()).coerceAtLeast(perf.postVerifyFollowDelayMs)
          } else {
            perf.postVerifyFollowDelayMs
          }
        var dwellRemaining = minFollowDwell
        while (dwellRemaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning || cur.isPaused) return
          val step = minOf(250L, dwellRemaining)
          delay(step)
          dwellRemaining -= step
        }

        // Close Event 4 (FOLLOW_PROFILE) definitively and open Event 5 (RETURN_TO_BROWSER)
        initialStageSynced = true
        advanceEventStage(TaskEventStage.RETURN_TO_BROWSER)
        triggerReturnToBrowserFromStage5(state, pkg, screenW, screenH, perf, workDispatcher)
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapRecentsBrowserCard -> {
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          returningViaRecentsUntilMs = 0L
          recentsSwitchAttempts = 0
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          AutomationCoordinator.log(LogLevel.INFO, "→ Retour sur ${finalDecision.browserName}")
        }
      }

      is ScreenDecision.TapVerifySubscription -> {
        // Safety guard: never click Verify unless Instagram profile follow genuinely happened!
        val actuallyVisitedIg = hasEnteredInstagramForTask &&
          (lastLinkTapTimeMs > 0L || lastFollowTapTimeMs > 0L || state.hasFollowedCurrentTask)
        if (!state.hasFollowedCurrentTask || awaitingProfileLinkAfterStart || !actuallyVisitedIg) {
          tooFastDetectedAtMs = 0L
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          preFollowedConfirmStreak = 0
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          AutomationCoordinator.updateTelemetry(
            if (awaitingProfileLinkAfterStart) {
              "Attente du clic sur www.instagram.com avant vérification…"
            } else {
              "Suivi non effectué — ouverture du lien Instagram requise…"
            },
          )
          return
        }
        waitingReasonCount = 0
        followReturnAttempts = 0

        if (finalDecision.isTooFastRetry) {
          if (tooFastRetryCount >= 4 || verifyTapRetries >= 7) {
            sameTaskReopenCycles++
            AutomationCoordinator.log(
              LogLevel.WARNING,
              if (sameTaskReopenCycles >= 3) "⚠ « Revérifier » bloqué — signalement lien cassé…"
              else "⚠ « Revérifier » épuisé — réouverture du profil Instagram…",
            )
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            hasEnteredInstagramForTask = false
            hasLeftBrowserAfterLinkTap = false
            hasClickedVerifyForTask = false
            firstEnteredInstagramMs = 0L
            instagramProfileReadyAtMs = 0L
            followTapAttempts = 0
            followReturnAttempts = 0
            preFollowedConfirmStreak = 0
            lastFollowTapTimeMs = 0L
            verifyTapRetries = 0
            tooFastDetectedAtMs = 0L
            tooFastRetryCount = 0
            if (sameTaskReopenCycles >= 3) {
              brokenLinkRecoveryPending = true
              brokenLinkRecoveryRequestedAtMs = now
            }
            advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
            return
          }
          if (tooFastDetectedAtMs == 0L) {
            tooFastDetectedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ « Un peu trop vite » détecté — pause avant « Revérifier »")
          }
          val requiredWaitMs = 5_500L + (tooFastRetryCount * 2_000L)
          val waitedMs = now - tooFastDetectedAtMs
          if (waitedMs < requiredWaitMs) {
            val remSec = ((requiredWaitMs - waitedMs) / 1000L) + 1L
            AutomationCoordinator.updateTelemetry("« Un peu trop vite » — « Revérifier » dans ${remSec}s…")
            return
          }
        } else {
          tooFastDetectedAtMs = 0L
          if (verifyTapRetries == 0 && lastLinkTapTimeMs > 0L) {
            val elapsedSinceLink = now - lastLinkTapTimeMs
            val minTotalBeforeVerifyMs = 6_200L
            if (elapsedSinceLink < minTotalBeforeVerifyMs) {
              val remSec = ((minTotalBeforeVerifyMs - elapsedSinceLink) / 1000L) + 1L
              AutomationCoordinator.updateTelemetry("Attente anti « trop vite » (${remSec}s)…")
              return
            }
          }
        }

        if (verifyTapRetries >= 7) {
          sameTaskReopenCycles++
          AutomationCoordinator.log(
            LogLevel.WARNING,
            if (sameTaskReopenCycles >= 3) "⚠ Vérification bloquée — signalement lien cassé…"
            else "⚠ Vérification bloquée — reprise du lien Instagram",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          hasClickedVerifyForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          followTapAttempts = 0
          followReturnAttempts = 0
          preFollowedConfirmStreak = 0
          lastFollowTapTimeMs = 0L
          verifyTapRetries = 0
          tooFastDetectedAtMs = 0L
          tooFastRetryCount = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          return
        }
        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          AutomationCoordinator.setPendingRewardUsd(
            NodeCalibrator.extractRewardUsd(captured.snapshots, screenH),
            resetPrevious = false,
          )
        }
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          verifyTapRetries++
          if (finalDecision.isTooFastRetry) {
            tooFastRetryCount++
            tooFastDetectedAtMs = 0L
          }
          hasClickedVerifyForTask = true
          CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(
            LogLevel.INFO,
            if (finalDecision.isTooFastRetry) "→ Clic « Revérifier » (#$tooFastRetryCount)"
            else "→ Clic « Vérifier mon abonnement »",
          )
        }
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
          lastTickHeartbeatMs = System.currentTimeMillis()
          lastStageProgressMs = lastTickHeartbeatMs
          val cur = AutomationCoordinator.state.value
          if (!cur.isRunning) return
          if (!cur.isPaused) {
            AutomationCoordinator.updatePostVerifyRemaining(remaining)
            delay(250L)
            remaining -= 250L
          } else {
            delay(350L)
          }
        }
        AutomationCoordinator.updatePostVerifyRemaining(0L)

        var nextTapX = finalDecision.tapX
        var nextTapY = finalDecision.tapY
        var nextNode = finalDecision.node
        var nextRawNodes = captured.rawNodes

        var freshRoot = findTargetWindowRoot()
        if (freshRoot == null) {
          delay(450L)
          freshRoot = findTargetWindowRoot()
        }
        val freshCaptured = freshRoot?.let { captureTree(it, screenHeight = screenH, enhancedCompatibility = !state.effectiveOcrEnabled) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              preferInstagramLite = preferIgLite,
              expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
              knownOwnCompteHandle = ownAccountHandle,
            )
          }

        var freshOcrDecision: ScreenDecision? = null
        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (
          freshTreeDecision !is ScreenDecision.TapNextTaskImmediate &&
            freshTreeDecision !is ScreenDecision.TapVerifySubscription &&
            state.effectiveOcrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            withTimeoutOrNull(4_500L) {
              ocrRecognizer.captureAndAnalyze(
                service = this@TaskPilotAccessibilityService,
                packageName = freshRoot?.packageName?.toString().orEmpty(),
                screenWidth = screenW,
                screenHeight = screenH,
                hasFollowedCurrentTask = true,
                preferInstagramLite = preferIgLite,
                recentlyTappedFollow = false,
                isOnPrSocialHint = true,
                ignoreOverlayRect = overlay?.getOverlayBounds(),
                expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
                knownOwnCompteHandle = ownAccountHandle,
              )
            }
          freshOcrDecision = freshOcr?.decision
          if (freshOcrDecision is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = freshOcrDecision.tapX
            nextTapY = freshOcrDecision.tapY
            nextNode = freshOcrDecision.node
          }
        }

        // If verification reverted back to "Vérifier mon abonnement", reopen Event 6 and retry instead of counting or skipping
        if (freshTreeDecision is ScreenDecision.TapVerifySubscription ||
          freshOcrDecision is ScreenDecision.TapVerifySubscription
        ) {
          advanceEventStage(TaskEventStage.VERIFY_SUBSCRIPTION)
          AutomationCoordinator.updateTelemetry("Vérification à relancer — nouvel essai…")
          return
        }

        // If PR Social switched to failure / unavailable ("Toutes les places...", "Échoué", etc.) during the 5s wait, DO NOT credit!
        val postWaitFailed =
          (freshTreeDecision as? ScreenDecision.TapNextTaskImmediate)
            ?: (freshOcrDecision as? ScreenDecision.TapNextTaskImmediate)
        if (postWaitFailed != null) {
          AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
          val skippedTapped =
            executeActionClick(
              postWaitFailed.node,
              postWaitFailed.tapX,
              postWaitFailed.tapY,
              freshCaptured?.rawNodes ?: nextRawNodes,
            )
          if (skippedTapped) {
            CalibrationCache.recordNextTask(postWaitFailed.tapX, postWaitFailed.tapY)
            AutomationCoordinator.recordSkippedFullTask()
            AutomationCoordinator.setHasFollowedCurrentTask(false)
            resetPerTaskState()
            nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
            lastDecisionKind = "skip_next"
            lastActionTimeMs = System.currentTimeMillis()
            refreshNextActionJitter(state.humanModeEnabled, perf)
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "Vérification non créditée — passage à la tâche suivante sans compter de gain.",
            )
          }
          return
        }

        if (AutomationCoordinator.state.value.pendingRewardUsd <= 0.0) {
          val fallbackReward =
            NodeCalibrator.extractRewardUsd(freshCaptured?.snapshots ?: captured.snapshots, screenH)
          AutomationCoordinator.setPendingRewardUsd(fallbackReward, resetPrevious = false)
        }

        val confirmedAfterWait =
          finalDecision.isConfirmedVerification ||
            (freshTreeDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (freshOcrDecision as? ScreenDecision.WaitAndTapNextTask)?.isConfirmedVerification == true ||
            (hasClickedVerifyForTask && hasEnteredInstagramForTask)

        if (!verifiedThisTask) {
          if (confirmedAfterWait && hasEnteredInstagramForTask) {
            verifiedThisTask = true
            AutomationCoordinator.recordVerifiedTask()
            val updatedState = AutomationCoordinator.state.value
            AutomationCoordinator.log(
              LogLevel.SUCCESS,
              "✓ Tâche vérifiée • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
            )
          } else {
            AutomationCoordinator.clearPendingReward()
            AutomationCoordinator.log(
              LogLevel.WARNING,
              "⚠ Gain non confirmé — tâche suivante",
            )
          }
        }

        val freshNextStillVisible =
          freshTreeDecision is ScreenDecision.WaitAndTapNextTask ||
            freshOcrDecision is ScreenDecision.WaitAndTapNextTask
        val modalAlreadyClosed =
          freshCaptured != null && !NodeCalibrator.hasPrSocialModalMarkers(freshCaptured.snapshots)

        if (!freshNextStillVisible && (modalAlreadyClosed || (freshCaptured == null && freshOcrDecision == null))) {
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 300L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          checkCycleLimitReached()
          return
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        val tappedNext = executeActionClick(nextNode, nextTapX, nextTapY, nextRawNodes)
        if (tappedNext) {
          CalibrationCache.recordNextTask(nextTapX, nextTapY)
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.INFO, "→ Passage à la tâche suivante")
          checkCycleLimitReached()
        }
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
          AutomationCoordinator.recordSkippedFullTask()
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          resetPerTaskState()
          nextTaskSettlingUntilMs = System.currentTimeMillis() + 500L
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "⏭ Places prises → suivante (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle})",
          )
        }
      }

      is ScreenDecision.TapKeepTask -> {
        if (now < confirmingBrokenTaskCancellationUntilMs) {
          return
        }
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          lastDecisionKind = currentKind
          lastActionTimeMs = System.currentTimeMillis()
          refreshNextActionJitter(state.humanModeEnabled, perf)
          AutomationCoordinator.log(LogLevel.WARNING, "→ Maintien de la tâche (évite l'annulation)")
        }
      }

      is ScreenDecision.DismissWrongTaskModal -> {
        waitingReasonCount = 0
        AutomationCoordinator.clearPendingReward()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        resetPerTaskState()
        nextTaskSettlingUntilMs = System.currentTimeMillis() + 400L
        val closeNode = finalDecision.node
        val dismissed =
          if (closeNode != null) {
            executeActionClick(closeNode, finalDecision.tapX, finalDecision.tapY)
          } else {
            performBack3Button()
          }
        if (!dismissed) {
          performBack3Button()
        }
        lastDecisionKind = currentKind
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled, perf)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "⏭ Tâche non-Instagram ignorée (${finalDecision.detectedLabel})",
        )
      }

      is ScreenDecision.TapCancelUnfollowModal -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastFollowTapTimeMs = clickedAt
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 900L
          AutomationCoordinator.log(LogLevel.WARNING, "🛡 Pop-up « Se désabonner » évitée (clic « Annuler »)")
        }
      }

      is ScreenDecision.DismissInstagramPopup -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 650L
          AutomationCoordinator.log(LogLevel.INFO, "→ Pop-up Instagram fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.DismissBrowserBanner -> {
        waitingReasonCount = 0
        val tapped = executeActionClick(finalDecision.node, finalDecision.tapX, finalDecision.tapY)
        if (tapped) {
          val clickedAt = System.currentTimeMillis()
          lastDecisionKind = currentKind
          lastActionTimeMs = clickedAt
          nextTaskSettlingUntilMs = clickedAt + 550L
          AutomationCoordinator.log(LogLevel.INFO, "→ Bannière navigateur fermée (${finalDecision.label})")
        }
      }

      is ScreenDecision.InstagramProfileUnavailable -> {
        waitingReasonCount = 0
        hasEnteredInstagramForTask = true
        if (firstEnteredInstagramMs == 0L) {
          firstEnteredInstagramMs = now
        }
        val elapsedInIg = now - firstEnteredInstagramMs
        if (elapsedInIg < 2_400L) {
          AutomationCoordinator.updateTelemetry("Vérification de la disponibilité du profil…")
          return
        }
        sameTaskReopenCycles++
        if (followLinkReopenCount < 1 && sameTaskReopenCycles <= 1) {
          followLinkReopenCount++
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil indisponible — réessai d'ouverture du lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else {
          brokenLinkRecoveryPending = true
          brokenLinkRecoveryRequestedAtMs = now
          hasEnteredInstagramForTask = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          lastFollowTapTimeMs = 0L
          AutomationCoordinator.log(LogLevel.WARNING, "⚠ ${finalDecision.reason} Retour pour signaler le lien…")
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        }
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        if (
          finalDecision.reason.contains("recherche de « Continuer »", ignoreCase = true) &&
            waitingReasonCount >= 2
        ) {
          val hudBounds = overlay?.getOverlayBounds()
          if (hudBounds != null && hudBounds.top < (screenH * 0.48f).toInt()) {
            overlay?.nudgeAwayFromTargetY((screenH * 0.22f).toInt(), screenH)
          }
        }
        val isOnInstagramScreen =
          pkg in AutomationConfig.INSTAGRAM_PACKAGES ||
            isOnInstagramBrowserScreen(captured.snapshots, screenH)
        val isOnPrSocialScreen =
          isOnPrSocial ||
            captured.snapshots.any {
              val t = it.text?.lowercase().orEmpty()
              t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
            }
        val activeBanner = NodeCalibrator.inspectActiveTaskBanner(captured.snapshots, screenH)
        val stallElapsedMs = if (lastStageProgressMs > 0L) now - lastStageProgressMs else 0L

        if (
          currentEventStage == TaskEventStage.START_TASK &&
            lastStartTapTimeMs == 0L &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            now >= modalOpeningSettlingUntilMs &&
            stallElapsedMs >= 2_400L
        ) {
          waitingReasonCount = 0
          lastDecisionKind = null
          lastActionTimeMs = 0L
          advanceEventStage(TaskEventStage.SELECT_TASK)
          AutomationCoordinator.log(LogLevel.INFO, "↻ Réouverture de la tâche…")
          wakeSignal.trySend(Unit)
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 22_000L &&
            now >= awaitingInstagramUntilMs &&
            now - lastUrlNavigateTimeMs >= 18_000L
        ) {
          lastStageProgressMs = now
          waitingReasonCount = 0
          selectScrollSwipeCount = 0
          AutomationCoordinator.log(LogLevel.INFO, "↻ Actualisation automatique de pr.social/tasks…")
          launchBrowserToTasksUrl()
          nextTaskSettlingUntilMs = now + 1_200L
        } else if (
          currentEventStage == TaskEventStage.FOLLOW_PROFILE &&
            lastFollowTapTimeMs == 0L &&
            ((followLinkReopenCount < 1 && stallElapsedMs >= 11_000L) ||
              (followLinkReopenCount >= 1 && stallElapsedMs >= 16_000L))
        ) {
          followLinkReopenCount++
          sameTaskReopenCycles++
          lastStageProgressMs = now
          waitingReasonCount = 0
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
            AutomationCoordinator.log(LogLevel.WARNING, "⚠ Profil Instagram injoignable — signalement lien cassé…")
          } else {
            AutomationCoordinator.log(LogLevel.WARNING, "↻ Profil Instagram non chargé — réouverture du lien…")
          }
          advanceEventStage(TaskEventStage.OPEN_PROFILE_LINK)
          bringBrowserToFront(state.preferredBrowserPackage)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage != TaskEventStage.SELECT_TASK &&
            stallElapsedMs >= 28_000L &&
            now >= awaitingInstagramUntilMs
        ) {
          sameTaskReopenCycles++
          if (sameTaskReopenCycles >= 3) {
            brokenLinkRecoveryPending = true
            brokenLinkRecoveryRequestedAtMs = now
          }
          lastStageProgressMs = now
          waitingReasonCount = 0
          initialStageSynced = false
          awaitingProfileLinkAfterStart = false
          returningViaRecentsUntilMs = 0L
          hasEnteredInstagramForTask = false
          hasLeftBrowserAfterLinkTap = false
          firstEnteredInstagramMs = 0L
          instagramProfileReadyAtMs = 0L
          preFollowedConfirmStreak = 0
          followTapAttempts = 0
          followReturnAttempts = 0
          AutomationCoordinator.log(LogLevel.WARNING, "↻ Blocage détecté (${currentEventStage.name}) — resynchronisation auto…")
          if (pkg !in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
          advanceEventStage(TaskEventStage.SELECT_TASK)
          nextTaskSettlingUntilMs = now + 700L
        } else if (
          currentEventStage == TaskEventStage.SELECT_TASK &&
            waitingReasonCount >= 6 &&
            now >= awaitingInstagramUntilMs &&
            now - lastSwipeUpTimeMs >= 2_800L &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
            (!activeBanner.hasBanner || activeBanner.isNonInstagram) &&
            !NodeCalibrator.hasPrSocialModalMarkers(captured.snapshots) &&
            !finalDecision.reason.contains("Aucune tâche", ignoreCase = true) &&
            !finalDecision.reason.contains("Session pr.social", ignoreCase = true) &&
            !finalDecision.reason.contains("Cloudflare", ignoreCase = true)
        ) {
          if (selectScrollSwipeCount % 2 == 0) {
            performSwipeUp(screenW, screenH)
          } else {
            performSwipeDown(screenW, screenH)
          }
          selectScrollSwipeCount++
          lastSwipeUpTimeMs = System.currentTimeMillis()
          nextTaskSettlingUntilMs = lastSwipeUpTimeMs + 500L
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private suspend fun triggerReturnToBrowserFromStage5(
    state: AutomationState,
    pkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    followReturnAttempts++
    AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
    val isInExternalIgApp = pkg in AutomationConfig.INSTAGRAM_PACKAGES
    val useRecentsSwitch =
      isInExternalIgApp &&
        followReturnAttempts == 1 &&
        (state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS ||
          pkg == AutomationConfig.INSTAGRAM_LITE_PACKAGE)

    if (useRecentsSwitch) {
      val openedRecents = openRecents3Button()
      if (openedRecents) {
        returningViaRecentsUntilMs = System.currentTimeMillis() + 2_600L
        recentsSwitchAttempts = 0
        val browserLabel = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
        AutomationCoordinator.log(LogLevel.INFO, "→ Retour $browserLabel (Récents)")
        delay(maxOf(220L, perf.returnSettlementMs))
        val recentsPkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (recentsPkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          returningViaRecentsUntilMs = 0L
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(350L, perf.returnSettlementMs * 2L)
        } else {
          handleRecentsReturnTick(state, recentsPkg, screenW, screenH, perf, workDispatcher)
        }
      } else {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (isInExternalIgApp && state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK && followReturnAttempts == 1) {
      val backed = performBack3Button()
      delay(maxOf(220L, perf.returnSettlementMs))
      val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
      if (!backed || currentPkg in AutomationConfig.INSTAGRAM_PACKAGES) {
        bringBrowserToFront(state.preferredBrowserPackage)
        returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
      }
    } else if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      // Instagram opened inside a browser tab (not external IG app): Back exits IG tab back to pr.social/tasks!
      if (followReturnAttempts <= 2) {
        val backed = performBack3Button()
        delay(maxOf(260L, perf.returnSettlementMs * 2L))
        if (!backed) {
          launchBrowserToTasksUrl()
        } else {
          returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
        }
      } else {
        launchBrowserToTasksUrl()
      }
    } else {
      // NEVER send GLOBAL_ACTION_BACK once Recents/Browser transition is underway — Back inside Brave/Chrome closes the PR Social modal!
      bringBrowserToFront(state.preferredBrowserPackage)
      returnBrowserSettlingUntilMs = System.currentTimeMillis() + maxOf(380L, perf.returnSettlementMs * 2L)
    }
    lastActionTimeMs = System.currentTimeMillis()
  }

  private suspend fun handleRecentsReturnTick(
    state: AutomationState,
    activePkg: String,
    screenW: Int,
    screenH: Int,
    perf: PerformanceProfile,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher,
  ) {
    recentsSwitchAttempts++
    val candidateSnapshots = mutableListOf<UiNodeSnapshot>()
    val candidateRawNodes = mutableMapOf<Int, AccessibilityNodeInfo>()

    val primaryRoot = rootInActiveWindow ?: findTargetWindowRoot(includeSystemUi = true)
    if (primaryRoot != null) {
      val captured = captureTree(primaryRoot, enhancedCompatibility = true)
      candidateSnapshots.addAll(captured.snapshots)
      candidateRawNodes.putAll(captured.rawNodes)
    }

    // Also inspect all visible launcher/system windows if primary root didn't yield the browser card
    var treeCard =
      NodeCalibrator.findBrowserInRecents(
        nodes = candidateSnapshots,
        preferredBrowserPackage = state.preferredBrowserPackage,
        screenWidth = screenW,
        screenHeight = screenH,
      )

    if (treeCard == null) {
      val extraRoots =
        runCatching {
          windows
            ?.mapNotNull { runCatching { it.root }.getOrNull() }
            ?.filter {
              val p = runCatching { it.packageName?.toString() }.getOrNull()
              it != primaryRoot && p != packageName
            }
            .orEmpty()
        }.getOrDefault(emptyList())
      for (winRoot in extraRoots) {
        val extraCaptured = captureTree(winRoot, enhancedCompatibility = true)
        val match =
          NodeCalibrator.findBrowserInRecents(
            nodes = extraCaptured.snapshots,
            preferredBrowserPackage = state.preferredBrowserPackage,
            screenWidth = screenW,
            screenHeight = screenH,
          )
        if (match != null) {
          treeCard = match
          candidateRawNodes.putAll(extraCaptured.rawNodes)
          break
        }
      }
    }

    val now = System.currentTimeMillis()
    val chosenDecision =
      if (treeCard != null) {
        treeCard
      } else if (
        state.effectiveOcrEnabled &&
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          (now - lastScreenshotTimeMs >= ocrRecognizer.effectiveCooldownMs(minOf(550L, perf.ocrThrottleMs)))
      ) {
        lastScreenshotTimeMs = now
        withTimeoutOrNull(3_000L) {
          withContext(workDispatcher) {
            ocrRecognizer.captureAndAnalyze(
              service = this@TaskPilotAccessibilityService,
              packageName = activePkg,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = true,
              isReturningViaRecents = true,
              preferredBrowserPackage = state.preferredBrowserPackage,
              pixelScanStridePx = perf.pixelScanStridePx,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
              expectedStage = TaskEventStage.RETURN_TO_BROWSER,
            )?.decision as? ScreenDecision.TapRecentsBrowserCard
          }
        }
      } else {
        null
      }

    if (chosenDecision != null) {
      performCalibratedClick(
        rawNodes = candidateRawNodes,
        snapshot = chosenDecision.node,
        tapX = chosenDecision.tapX,
        tapY = chosenDecision.tapY,
        screenW = screenW,
        screenH = screenH,
      )
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
      AutomationCoordinator.log(
        LogLevel.INFO,
        "→ Retour sur ${chosenDecision.browserName}",
      )
      return
    }

    if (recentsSwitchAttempts >= 2) {
      returningViaRecentsUntilMs = 0L
      recentsSwitchAttempts = 0
      val clickedAt = System.currentTimeMillis()
      returnBrowserSettlingUntilMs = clickedAt + maxOf(420L, perf.returnSettlementMs * 2L)
      AutomationCoordinator.log(
        LogLevel.INFO,
        "Bascule directe vers ${AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)}.",
      )
      bringBrowserToFront(state.preferredBrowserPackage)
      lastDecisionKind = "recents"
      lastActionTimeMs = clickedAt
    }
  }

  private fun openRecents3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_RECENTS)) return true
    return clickSystemNavButton(listOf("recent_apps", "recents", "récents", "aperçu"))
  }

  private fun performBack3Button(): Boolean {
    if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
    return clickSystemNavButton(listOf("back", "retour"))
  }

  private fun clickSystemNavButton(keywords: List<String>): Boolean {
    val sysWindow =
      runCatching {
        windows?.firstOrNull { win ->
          runCatching { win.root?.packageName?.toString() == "com.android.systemui" }.getOrDefault(false)
        }?.root
      }.getOrNull() ?: return false

    val captured = captureTree(sysWindow, enhancedCompatibility = true)
    val navBtn =
      captured.snapshots.firstOrNull { node ->
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = NodeCalibrator.normalize(node.contentDescription)
        val txt = NodeCalibrator.normalize(node.text)
        keywords.any { kw -> id.contains(kw) || desc.contains(kw) || txt.contains(kw) } &&
          node.isVisibleToUser &&
          node.bounds.isValid()
      } ?: return false

    val raw = captured.rawNodes[navBtn.id]
    if (runCatching { raw?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)) {
      return true
    }
    val (w, h) = getRealScreenDimensions()
    return dispatchTap(navBtn.bounds.centerX, navBtn.bounds.centerY, w, h)
  }

  private fun isOnPrSocialBrowserPage(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (NodeCalibrator.hasPrSocialModalMarkers(snapshots)) return true
    val hasIgUrlBar =
      snapshots.any {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          (l.contains("instagram.com") || l.contains("ig.me"))
      }
    if (hasIgUrlBar) return false
    if (NodeCalibrator.hasInstagramProfileStructure(snapshots, screenH)) return false
    return snapshots.any {
      val l = NodeCalibrator.normalize(it.text ?: it.contentDescription)
      l.contains("pr.social") ||
        l.contains(".social/tasks") ||
        (l.contains("abonnement sur instagram") && it.bounds.top < (screenH * 0.85f).toInt()) ||
        l.contains("j'aime sur instagram") ||
        l.contains("j’aime sur instagram") ||
        l.contains("les mieux payées") ||
        l.contains("les mieux payees") ||
        l.contains("mes tâches") ||
        l.contains("mes taches") ||
        l.contains("portefeuille") ||
        l.contains("associer un compte") ||
        l.contains("autres réseaux") ||
        l.contains("autres reseaux") ||
        l.contains("aucune tâche disponible") ||
        l.contains("aucune tache disponible") ||
        l.contains("tâche en cours") ||
        l.contains("tache en cours")
    }
  }

  private fun isOnInstagramBrowserScreen(
    snapshots: List<UiNodeSnapshot>,
    screenH: Int,
  ): Boolean {
    if (isOnPrSocialBrowserPage(snapshots, screenH)) return false
    return snapshots.any {
      (it.bounds.top < (screenH * 0.18f).toInt() || it.bounds.bottom > (screenH * 0.85f).toInt()) &&
        (it.text?.contains("instagram.com", ignoreCase = true) == true ||
          it.text?.contains("ig.me", ignoreCase = true) == true)
    }
  }

  private fun findTargetWindowRoot(includeSystemUi: Boolean = false): AccessibilityNodeInfo? {
    val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
    val winBounds = Rect()

    fun packageAllowed(root: AccessibilityNodeInfo?): String? {
      val pkg = runCatching { root?.packageName?.toString() }.getOrNull().orEmpty()
      if (pkg.isBlank() || pkg == packageName ||
        pkg.contains("inputmethod", ignoreCase = true) ||
        pkg.contains("gboard", ignoreCase = true) ||
        (!includeSystemUi && pkg == "com.android.systemui")
      ) return null
      return pkg
    }

    fun scoreRoot(root: AccessibilityNodeInfo, pkg: String, active: Boolean, appWindow: Boolean): Int {
      runCatching { root.refresh() }
      var score = 0
      if (active) score += 18
      if (appWindow) score += 8
      if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) score += 16
      if (pkg in AutomationConfig.INSTAGRAM_PACKAGES) score += 14
      val rootChildren = runCatching { root.childCount }.getOrDefault(0)
      score += minOf(rootChildren, 8)
      // Score the actual accessible content, not only the browser's active toolbar window.
      val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
      queue.add(root to 0)
      var visited = 0
      var textNodes = 0
      var webViewNodes = 0
      var taskPageSignals = 0
      while (queue.isNotEmpty() && visited < 420) {
        val (node, depth) = queue.removeFirst()
        visited++
        runCatching {
          val text = node.text?.toString().orEmpty()
          val description = node.contentDescription?.toString().orEmpty()
          if (text.isNotBlank() || description.isNotBlank()) textNodes++
          val visibleCopy = "$text $description".lowercase()
          if (listOf("pr.social", "commencer", "tâches", "tasks", "s'abonner", "suivre", "suivi(e)", "vérifier").any { visibleCopy.contains(it) }) {
            taskPageSignals++
          }
          if (node.className?.toString()?.contains("WebView", ignoreCase = true) == true) webViewNodes++
          if (depth < 14) {
            for (i in 0 until node.childCount) {
              node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
          }
        }
      }
      score += minOf(textNodes, 30) * 2
      score += minOf(webViewNodes, 3) * 10
      score += minOf(taskPageSignals, 8) * 18
      return score
    }

    // rootInActiveWindow can be just the browser chrome/address bar. Keep it as a
    // candidate, but compare it with every retrievable application window.
    val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
    packageAllowed(activeRoot)?.let { pkg ->
      candidates.add(activeRoot!! to scoreRoot(activeRoot, pkg, active = true, appWindow = true))
    }

    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    for (win in allWindows) {
      val root = runCatching { win.root }.getOrNull() ?: continue
      val pkg = packageAllowed(root) ?: continue
      val hasUsableBounds = runCatching {
        win.getBoundsInScreen(winBounds)
        !winBounds.isEmpty && winBounds.width() > 50 && winBounds.height() > 50
      }.getOrDefault(true)
      if (!hasUsableBounds) continue
      val appWindow = win.type == AccessibilityWindowInfo.TYPE_APPLICATION
      candidates.add(root to scoreRoot(root, pkg, win.isActive, appWindow))
    }

    return candidates.maxByOrNull { it.second }?.first
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun launchBrowserToTasksUrl() {
    val now = System.currentTimeMillis()
    lastUrlNavigateTimeMs = now
    unexpectedWindowSinceMs = 0L
    nextTaskSettlingUntilMs = maxOf(nextTaskSettlingUntilMs, now + 1_400L)
    AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
          }
        runCatching { startActivity(fallback) }
      }
  }

  private fun bringBrowserToFront(preferred: String) {
    val targetPkg = resolveInstalledBrowserPackage(preferred) ?: return
    val launchIntent =
      packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
    if (launchIntent != null) {
      runCatching { startActivity(launchIntent) }
    }
  }

  private fun resolveInstalledBrowserPackage(preferred: String): String? {
    return AutomationConfig.resolveBrowserPackage(applicationContext, preferred)
  }

  private fun performCalibratedClick(
    rawNodes: Map<Int, AccessibilityNodeInfo>,
    snapshot: UiNodeSnapshot,
    tapX: Int,
    tapY: Int,
    screenW: Int,
    screenH: Int,
    allowDodgeRight: Boolean = true,
  ): Boolean {
    if (screenW <= 0 || screenH <= 0 || tapX <= 0 || tapX >= screenW || tapY <= 0 || tapY >= screenH) {
      return false
    }
    // Safety guard: dodge HUD horizontally on wide buttons, or fall back to direct ACTION_CLICK underneath HUD
    var safeX = tapX
    val hudBounds = overlay?.getOverlayBounds()
    if (hudBounds != null && hudBounds.contains(safeX, tapY)) {
      val b = snapshot.bounds
      val candidateLeft = (b.left + (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      val candidateRight = (b.right - (b.width * 0.18f).toInt()).coerceIn((screenW * 0.05f).toInt(), (screenW * 0.95f).toInt())
      safeX =
        when {
          b.isValid() && !hudBounds.contains(candidateLeft, tapY) -> candidateLeft
          allowDodgeRight && b.isValid() && !hudBounds.contains(candidateRight, tapY) -> candidateRight
          else -> {
            val rawClickWorked = performRawNodeClick(rawNodes[snapshot.id])
            if (!rawClickWorked) {
              overlay?.nudgeAwayFromTargetY(tapY, screenH)
              AutomationCoordinator.log(
                LogLevel.INFO,
                "↺ Déplacement auto du panneau OSD hors du bouton",
              )
            }
            return rawClickWorked
          }
        }
    }

    // Prefer the semantic accessibility click. dispatchGesture() returning true only
    // means Android accepted the gesture for dispatch, not that the target activated.
    if (performRawNodeClick(rawNodes[snapshot.id])) return true
    return dispatchTap(safeX, tapY, screenW, screenH)
  }

  private fun performRawNodeClick(rawNode: AccessibilityNodeInfo?): Boolean {
    var clickableTarget: AccessibilityNodeInfo? = rawNode ?: return false
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 4) {
      clickableTarget = runCatching { clickableTarget.parent }.getOrNull()
      hops++
    }
    return runCatching {
      clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }.getOrDefault(false)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val curState = AutomationCoordinator.state.value
    val humanMode = curState.humanModeEnabled
    val perf = curState.performanceProfile
    val maxJitterX = (screenW * 0.005f).toInt().coerceIn(2, 7)
    val maxJitterY = (screenH * 0.0022f).toInt().coerceIn(1, 4)
    val jitterX = if (humanMode) Random.nextInt(-maxJitterX, maxJitterX + 1) else 0
    val jitterY = if (humanMode) Random.nextInt(-maxJitterY, maxJitterY + 1) else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val maxSafeBottomY = (screenH * 0.978f).toInt().coerceAtLeast(2)
    val clampedY = (y + jitterY).coerceIn(2, maxSafeBottomY)
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        perf.tapGestureDurationMs,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    val callback =
      object : AccessibilityService.GestureResultCallback() {
        override fun onCancelled(gestureDescription: GestureDescription?) {
          lastActionTimeMs = 0L
          lastDecisionKind = null
        }
      }
    return runCatching { dispatchGesture(gesture, callback, null) }.getOrDefault(false)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private fun performSwipeDown(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.34f)
        lineTo(screenW * 0.5f, screenH * 0.70f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    runCatching { dispatchGesture(gesture, null, null) }
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(
    root: AccessibilityNodeInfo,
    screenHeight: Int = 0,
    enhancedCompatibility: Boolean = false,
  ): CapturedTree {
    // Always refresh the root snapshot so Chromium/Brave WebViews expose freshly rendered DOM subtrees even when native toolbars exist
    runCatching { root.refresh() }
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0
    val maxDepthVisibilityBypass = 48
    val maxNodes = 5_500

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter >= maxNodes) return
      val rect = Rect()
      val readOk =
        runCatching {
          node.getBoundsInScreen(rect)
          val visible = node.isVisibleToUser
          val farOffscreen =
            screenHeight > 0 &&
              (rect.bottom < -250 || rect.top > screenHeight + 250)
          if (!visible && (depth > maxDepthVisibilityBypass || farOffscreen)) return@runCatching false

          val clsName = node.className?.toString()
          val initialChildCount = node.childCount
          if (
            initialChildCount == 0 &&
              depth in 1..14 &&
              (clsName?.contains("WebView", ignoreCase = true) == true ||
                (rect.width() > 300 && rect.height() > 300))
          ) {
            runCatching {
              node.refresh()
              node.getBoundsInScreen(rect)
            }
          }

          val primaryText = node.text?.toString()
          val descFallback =
            node.contentDescription?.toString()
              ?: if (enhancedCompatibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
                  ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.paneTitle?.toString() else null
              } else {
                null
              }

          val id = counter++
          snapshots.add(
            UiNodeSnapshot(
              id = id,
              parentId = parentId,
              viewIdResourceName = node.viewIdResourceName,
              className = clsName,
              text = primaryText,
              contentDescription = descFallback,
              bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
              isClickable = node.isClickable,
              isVisibleToUser = node.isVisibleToUser,
              isEnabled = node.isEnabled,
              depth = depth,
            ),
          )
          rawMap[id] = node
          val childCount = node.childCount
          for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            traverse(child, id, depth + 1)
          }
          true
        }.getOrDefault(false)
      if (!readOk) return
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
