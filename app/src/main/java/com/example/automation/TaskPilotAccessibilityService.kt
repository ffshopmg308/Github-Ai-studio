package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class TaskPilotAccessibilityService :
  AccessibilityService(), AutomationCoordinator.ServiceControlBridge {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val ocrRecognizer = OcrScreenRecognizer()
  private var overlay: FloatingCounterOverlay? = null
  private var automationLoopJob: Job? = null
  private var overlayObserverJob: Job? = null

  private var lastActionTimeMs = 0L
  private var lastFollowTapTimeMs = 0L
  private var lastLinkTapTimeMs = 0L
  private var lastPromptTapTimeMs = 0L
  private var nextActionJitterMs = 0L
  private var awaitingInstagramUntilMs = 0L
  private var lastScreenshotTimeMs = 0L
  private var waitingReasonCount = 0
  private var verifiedThisTask = false
  private var verifyTapRetries = 0
  private var followReturnAttempts = 0
  private var lastUrlNavigateTimeMs = 0L
  private var activeDetectedBrowserPkg: String? = null

  override fun onServiceConnected() {
    super.onServiceConnected()
    AutomationCoordinator.init(applicationContext)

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

    overlayObserverJob?.cancel()
    overlayObserverJob =
      serviceScope.launch {
        AutomationCoordinator.state.collectLatest { state ->
          overlay?.update(state)
        }
      }
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    // Event-driven wake-up is complemented by our deterministic polling loop
  }

  override fun onInterrupt() {
    AutomationCoordinator.log(LogLevel.WARNING, "Service d'accessibilité interrompu.")
  }

  override fun onDestroy() {
    automationLoopJob?.cancel()
    overlayObserverJob?.cancel()
    overlay?.hide()
    AutomationCoordinator.detachService()
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onStartRequested() {
    verifiedThisTask = false
    verifyTapRetries = 0
    followReturnAttempts = 0
    waitingReasonCount = 0
    lastFollowTapTimeMs = 0L
    lastLinkTapTimeMs = 0L
    lastPromptTapTimeMs = 0L
    nextActionJitterMs = 0L
    awaitingInstagramUntilMs = 0L
    activeDetectedBrowserPkg = null

    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
    if (AutomationConfig.isPackageInPreferredFamily(currentPkg, preferred)) {
      activeDetectedBrowserPkg = currentPkg
    } else {
      launchBrowserToTasksUrl()
    }
    startLoopIfNeeded()
  }

  override fun onPauseToggled(paused: Boolean) {
    if (!paused) {
      startLoopIfNeeded()
    }
  }

  override fun onStopRequested() {
    automationLoopJob?.cancel()
    automationLoopJob = null
    activeDetectedBrowserPkg = null
    verifiedThisTask = false
    verifyTapRetries = 0
    followReturnAttempts = 0
    lastFollowTapTimeMs = 0L
    lastPromptTapTimeMs = 0L
    nextActionJitterMs = 0L
  }

  override fun onOpenBrowserRequested() {
    launchBrowserToTasksUrl()
  }

  override fun onRefreshOverlayRequested() {
    overlay?.reattachIfNeeded(AutomationCoordinator.state.value)
  }

  private fun startLoopIfNeeded() {
    if (automationLoopJob?.isActive == true) return
    automationLoopJob =
      serviceScope.launch {
        delay(800L)
        while (isActive) {
          val state = AutomationCoordinator.state.value
          if (!state.isRunning) break
          if (state.isPaused) {
            delay(400L)
            continue
          }

          if (state.phase == AutomationPhase.COOLDOWN_PAUSE) {
            runCooldownTickLoop()
            continue
          }

          runSingleTick(state)
          delay(AutomationConfig.STEP_POLL_INTERVAL_MS)
        }
      }
  }

  private suspend fun runCooldownTickLoop() {
    var remaining = AutomationCoordinator.state.value.cooldownRemainingMs
    if (remaining <= 0L) {
      remaining = AutomationConfig.COOLDOWN_DURATION_MS
    }
    AutomationCoordinator.log(
      LogLevel.INFO,
      "Cycle de ${AutomationCoordinator.state.value.maxLoopsPerCycle} boucles terminé — Pause de 35 minutes.",
    )
    while (remaining > 0L) {
      val state = AutomationCoordinator.state.value
      if (!state.isRunning) return
      if (!state.isPaused) {
        delay(1_000L)
        remaining = (remaining - 1_000L).coerceAtLeast(0L)
        AutomationCoordinator.updateCooldownRemaining(remaining)
      } else {
        delay(400L)
      }
    }
    AutomationCoordinator.finishCooldownCycle()
    AutomationCoordinator.log(LogLevel.SUCCESS, "Pause de 35 min terminée — Nouveau cycle lancé.")
    verifiedThisTask = false
    verifyTapRetries = 0
    launchBrowserToTasksUrl()
    delay(2_000L)
  }

  private fun isHighSpecificityDecision(decision: ScreenDecision): Boolean =
    decision is ScreenDecision.TapStartTask ||
      decision is ScreenDecision.TapProfileLink ||
      decision is ScreenDecision.TapOpenInInstagramPrompt ||
      decision is ScreenDecision.TapFollowButton ||
      decision is ScreenDecision.FollowVerified ||
      decision is ScreenDecision.TapVerifySubscription ||
      decision is ScreenDecision.WaitAndTapNextTask ||
      decision is ScreenDecision.TapNextTaskImmediate ||
      decision is ScreenDecision.AlertInstagramBlockedOrLogin

  private fun refreshNextActionJitter(humanModeEnabled: Boolean) {
    nextActionJitterMs =
      if (humanModeEnabled) Random.nextLong(0L, AutomationConfig.HUMAN_JITTER_MAX_MS + 1L)
      else 0L
  }

  private suspend fun runSingleTick(state: AutomationState) {
    val now = System.currentTimeMillis()
    val requiredCooldown =
      AutomationConfig.ACTION_COOLDOWN_MS +
        if (state.humanModeEnabled) nextActionJitterMs else 0L
    if (now - lastActionTimeMs < requiredCooldown) {
      return
    }

    val root = findTargetWindowRoot() ?: return
    val pkg = root.packageName?.toString().orEmpty()
    if (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
      activeDetectedBrowserPkg = pkg
    }

    val displayMetrics = resources.displayMetrics
    val screenW = displayMetrics.widthPixels
    val screenH = displayMetrics.heightPixels

    val captured = captureTree(root)
    val treeDecision =
      NodeCalibrator.analyzeScreen(
        packageName = pkg,
        nodes = captured.snapshots,
        screenWidth = screenW,
        screenHeight = screenH,
        hasFollowedCurrentTask = state.hasFollowedCurrentTask,
      )

    var finalDecision = treeDecision
    var detectionSource = "Arbre"

    val shouldUseOcr =
      state.ocrEnabled &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        (pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES ||
          pkg == AutomationConfig.INSTAGRAM_PACKAGE ||
          treeDecision is ScreenDecision.WaitingForScreen)

    if (shouldUseOcr && (now - lastScreenshotTimeMs >= 950L)) {
      lastScreenshotTimeMs = System.currentTimeMillis()
      val recentlyTappedFollow =
        lastFollowTapTimeMs > 0L && (now - lastFollowTapTimeMs) in 700L..16_000L
      val ocrResult =
        ocrRecognizer.captureAndAnalyze(
          service = this,
          packageName = pkg,
          screenWidth = screenW,
          screenHeight = screenH,
          hasFollowedCurrentTask = state.hasFollowedCurrentTask,
          recentlyTappedFollow = recentlyTappedFollow,
          ignoreOverlayRect = overlay?.getOverlayBounds(),
        )

      if (ocrResult != null) {
        val ocrDecision = ocrResult.decision
        when {
          isHighSpecificityDecision(ocrDecision) -> {
            finalDecision = ocrDecision
            detectionSource = "OCR"
          }
          isHighSpecificityDecision(treeDecision) -> {
            finalDecision = treeDecision
            detectionSource = "Arbre"
          }
          ocrDecision is ScreenDecision.TapSubscriptionTask -> {
            finalDecision = ocrDecision
            detectionSource = "OCR"
          }
          treeDecision is ScreenDecision.WaitingForScreen -> {
            finalDecision = ocrDecision
            detectionSource = "OCR"
          }
        }
      }
    }

    when (finalDecision) {
      is ScreenDecision.NavigateToTasksUrl -> {
        if (now < awaitingInstagramUntilMs) {
          return
        }
        waitingReasonCount = 0
        if (now - lastUrlNavigateTimeMs < 5_000L) return
        lastUrlNavigateTimeMs = now
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_CHROME)
        val pasted =
          finalDecision.urlBarNode?.let { urlSnapshot ->
            captured.rawNodes[urlSnapshot.id]?.let { rawUrlBar ->
              pasteUrlIntoChromeBar(rawUrlBar, screenW, screenH)
            }
          } ?: false
        if (!pasted) {
          launchBrowserToTasksUrl()
        }
        lastActionTimeMs = System.currentTimeMillis()
        AutomationCoordinator.log(LogLevel.INFO, "Navigation vers pr.social/tasks…")
      }

      is ScreenDecision.TapSubscriptionTask -> {
        waitingReasonCount = 0
        verifiedThisTask = false
        verifyTapRetries = 0
        followReturnAttempts = 0
        lastFollowTapTimeMs = 0L
        awaitingInstagramUntilMs = 0L
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
        performCalibratedClick(captured.rawNodes, finalDecision.node, finalDecision.tapX, finalDecision.tapY, screenW, screenH)
        lastActionTimeMs = System.currentTimeMillis()
        AutomationCoordinator.log(
          LogLevel.INFO,
          "[$detectionSource] Tâche sélectionnée (${finalDecision.tapX}, ${finalDecision.tapY}).",
        )
      }

      is ScreenDecision.TapStartTask -> {
        waitingReasonCount = 0
        verifiedThisTask = false
        verifyTapRetries = 0
        followReturnAttempts = 0
        lastFollowTapTimeMs = 0L
        awaitingInstagramUntilMs = 0L
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd)
        AutomationCoordinator.updatePhase(AutomationPhase.STARTING_TASK, finalDecision.targetHandle)
        performCalibratedClick(captured.rawNodes, finalDecision.node, finalDecision.tapX, finalDecision.tapY, screenW, screenH)
        CalibrationCache.recordStart(finalDecision.tapX, finalDecision.tapY)
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled)
        val handleInfo = finalDecision.targetHandle?.let { " ($it)" }.orEmpty()
        AutomationCoordinator.log(
          LogLevel.INFO,
          "[$detectionSource] Clic « Commencer »$handleInfo (${finalDecision.tapX}, ${finalDecision.tapY}).",
        )
      }

      is ScreenDecision.TapProfileLink -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        if (now - lastLinkTapTimeMs < 4_500L) return
        AutomationCoordinator.setPendingRewardUsd(finalDecision.rewardUsd)
        AutomationCoordinator.updatePhase(
          AutomationPhase.OPENING_PROFILE_LINK,
          finalDecision.targetHandle ?: state.activeTargetHandle,
        )
        performCalibratedClick(captured.rawNodes, finalDecision.node, finalDecision.tapX, finalDecision.tapY, screenW, screenH)
        CalibrationCache.recordProfileLink(finalDecision.tapX, finalDecision.tapY)
        val clickedAt = System.currentTimeMillis()
        lastLinkTapTimeMs = clickedAt
        lastActionTimeMs = clickedAt
        refreshNextActionJitter(state.humanModeEnabled)
        awaitingInstagramUntilMs = clickedAt + 14_000L
        AutomationCoordinator.log(
          LogLevel.INFO,
          "[$detectionSource] Lien Instagram tapé (${finalDecision.tapX}, ${finalDecision.tapY}) — attente d'Instagram…",
        )
      }

      is ScreenDecision.TapOpenInInstagramPrompt -> {
        waitingReasonCount = 0
        if (now - lastPromptTapTimeMs < 2_500L) return
        AutomationCoordinator.updatePhase(AutomationPhase.OPENING_PROFILE_LINK)
        performCalibratedClick(captured.rawNodes, finalDecision.node, finalDecision.tapX, finalDecision.tapY, screenW, screenH)
        val clickedAt = System.currentTimeMillis()
        lastPromptTapTimeMs = clickedAt
        lastActionTimeMs = clickedAt
        refreshNextActionJitter(state.humanModeEnabled)
        awaitingInstagramUntilMs = clickedAt + 14_000L
        AutomationCoordinator.log(
          LogLevel.INFO,
          "[$detectionSource] Pop-up « ${finalDecision.promptLabel} » confirmé → ouverture Instagram.",
        )
      }

      is ScreenDecision.TapFollowButton -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        if (now - lastFollowTapTimeMs < 2_500L) return
        AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE)
        performCalibratedClick(captured.rawNodes, finalDecision.node, finalDecision.tapX, finalDecision.tapY, screenW, screenH)
        CalibrationCache.recordFollow(finalDecision.tapX, finalDecision.tapY)
        lastFollowTapTimeMs = System.currentTimeMillis()
        lastActionTimeMs = lastFollowTapTimeMs
        refreshNextActionJitter(state.humanModeEnabled)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "[$detectionSource] Clic calibré « Suivre » (${finalDecision.tapX}, ${finalDecision.tapY}).",
        )
      }

      is ScreenDecision.FollowVerified -> {
        waitingReasonCount = 0
        awaitingInstagramUntilMs = 0L
        followReturnAttempts++
        AutomationCoordinator.setHasFollowedCurrentTask(true)
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_FOLLOWED)
        if (followReturnAttempts == 1) {
          AutomationCoordinator.log(
            LogLevel.SUCCESS,
            "[$detectionSource] Statut vérifié : « ${finalDecision.matchedLabel} » confirmé.",
          )
        }
        delay(500L)
        AutomationCoordinator.updatePhase(AutomationPhase.RETURNING_TO_CHROME)
        if (followReturnAttempts >= 3 && pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES) {
          AutomationCoordinator.log(LogLevel.INFO, "Retour direct vers pr.social/tasks…")
          launchBrowserToTasksUrl()
        } else {
          val backed = performGlobalAction(GLOBAL_ACTION_BACK)
          delay(1_050L)
          val currentPkg = findTargetWindowRoot()?.packageName?.toString().orEmpty()
          if (!backed || currentPkg == AutomationConfig.INSTAGRAM_PACKAGE) {
            bringBrowserToFront(state.preferredBrowserPackage)
          }
        }
        lastActionTimeMs = System.currentTimeMillis()
      }

      is ScreenDecision.TapVerifySubscription -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        if (verifyTapRetries >= 3) {
          AutomationCoordinator.log(
            LogLevel.WARNING,
            "Échec répété de « Vérifier mon abonnement » — réinitialisation étape.",
          )
          AutomationCoordinator.setHasFollowedCurrentTask(false)
          verifyTapRetries = 0
          return
        }
        verifyTapRetries++
        AutomationCoordinator.updatePhase(AutomationPhase.VERIFYING_SUBSCRIPTION)
        performCalibratedClick(captured.rawNodes, finalDecision.node, finalDecision.tapX, finalDecision.tapY, screenW, screenH)
        CalibrationCache.recordVerify(finalDecision.tapX, finalDecision.tapY)
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled)
        AutomationCoordinator.log(
          LogLevel.INFO,
          "[$detectionSource] Clic « Vérifier mon abonnement » (${finalDecision.tapX}, ${finalDecision.tapY}).",
        )
      }

      is ScreenDecision.WaitAndTapNextTask -> {
        waitingReasonCount = 0
        if (!verifiedThisTask) {
          verifiedThisTask = true
          AutomationCoordinator.recordVerifiedTask()
          val updatedState = AutomationCoordinator.state.value
          AutomationCoordinator.log(
            LogLevel.SUCCESS,
            "Abonnement vérifié ! Total : ${updatedState.verifiedCount} • Gains : ${updatedState.formattedEarningsUsd} (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle}).",
          )
        }

        AutomationCoordinator.updatePhase(AutomationPhase.WAITING_POST_VERIFY)
        var remaining = AutomationConfig.POST_VERIFY_WAIT_MS
        while (remaining > 0L) {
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

        val freshRoot = findTargetWindowRoot()
        val freshCaptured = freshRoot?.let { captureTree(it) }
        val freshTreeDecision =
          freshCaptured?.let {
            NodeCalibrator.analyzeScreen(
              packageName = freshRoot.packageName?.toString().orEmpty(),
              nodes = it.snapshots,
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = false,
            )
          }

        if (freshTreeDecision is ScreenDecision.WaitAndTapNextTask && freshCaptured != null) {
          nextTapX = freshTreeDecision.tapX
          nextTapY = freshTreeDecision.tapY
          nextNode = freshTreeDecision.node
          nextRawNodes = freshCaptured.rawNodes
        } else if (state.ocrEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          lastScreenshotTimeMs = System.currentTimeMillis()
          val freshOcr =
            ocrRecognizer.captureAndAnalyze(
              service = this,
              packageName = freshRoot?.packageName?.toString().orEmpty(),
              screenWidth = screenW,
              screenHeight = screenH,
              hasFollowedCurrentTask = false,
              recentlyTappedFollow = false,
              ignoreOverlayRect = overlay?.getOverlayBounds(),
            )
          val ocrNext = freshOcr?.decision
          if (ocrNext is ScreenDecision.WaitAndTapNextTask) {
            nextTapX = ocrNext.tapX
            nextTapY = ocrNext.tapY
            nextNode = ocrNext.node
          }
        }

        AutomationCoordinator.updatePhase(AutomationPhase.CLICKING_NEXT_TASK)
        performCalibratedClick(nextRawNodes, nextNode, nextTapX, nextTapY, screenW, screenH)
        CalibrationCache.recordNextTask(nextTapX, nextTapY)

        AutomationCoordinator.setHasFollowedCurrentTask(false)
        verifiedThisTask = false
        verifyTapRetries = 0
        followReturnAttempts = 0
        lastFollowTapTimeMs = 0L
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled)
        AutomationCoordinator.log(LogLevel.INFO, "Clic sur « Tâche suivante » ($nextTapX, $nextTapY).")

        checkCycleLimitReached()
      }

      is ScreenDecision.TapNextTaskImmediate -> {
        waitingReasonCount = 0
        followReturnAttempts = 0
        lastFollowTapTimeMs = 0L
        AutomationCoordinator.updatePhase(AutomationPhase.SKIPPING_FULL_TASK)
        performCalibratedClick(captured.rawNodes, finalDecision.node, finalDecision.tapX, finalDecision.tapY, screenW, screenH)
        CalibrationCache.recordNextTask(finalDecision.tapX, finalDecision.tapY)
        AutomationCoordinator.recordSkippedFullTask()
        AutomationCoordinator.setHasFollowedCurrentTask(false)
        verifiedThisTask = false
        verifyTapRetries = 0
        lastActionTimeMs = System.currentTimeMillis()
        refreshNextActionJitter(state.humanModeEnabled)
        val updatedState = AutomationCoordinator.state.value
        AutomationCoordinator.log(
          LogLevel.WARNING,
          "[$detectionSource] « Toutes les places sont prises » → clic « Tâche suivante » (${updatedState.currentCycleLoops}/${updatedState.maxLoopsPerCycle}).",
        )
        checkCycleLimitReached()
      }

      is ScreenDecision.AlertInstagramBlockedOrLogin -> {
        waitingReasonCount = 0
        AutomationCoordinator.pauseForAlert(finalDecision.reason)
      }

      is ScreenDecision.WaitingForScreen -> {
        waitingReasonCount++
        AutomationCoordinator.updateTelemetry(finalDecision.reason)
        val isOnInstagramScreen =
          pkg == AutomationConfig.INSTAGRAM_PACKAGE ||
            captured.snapshots.any {
              it.bounds.top < (screenH * 0.16f).toInt() &&
                (it.text?.contains("instagram.com", ignoreCase = true) == true ||
                  it.text?.contains("ig.me", ignoreCase = true) == true)
            }
        val isOnPrSocialScreen =
          captured.snapshots.any {
            val t = it.text?.lowercase().orEmpty()
            t.contains("pr.social") || t.contains("abonnement sur instagram") || t.contains("tâches")
          }
        if (
          waitingReasonCount == 8 &&
            now >= awaitingInstagramUntilMs &&
            !isOnInstagramScreen &&
            isOnPrSocialScreen &&
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES
        ) {
          performSwipeUp(screenW, screenH)
          waitingReasonCount = 0
        } else if (waitingReasonCount >= 18) {
          waitingReasonCount = 0
          AutomationCoordinator.log(LogLevel.INFO, finalDecision.reason)
        }
      }
    }
  }

  private fun findTargetWindowRoot(): AccessibilityNodeInfo? {
    val active = rootInActiveWindow
    val activePkg = active?.packageName?.toString().orEmpty()
    if (
      active != null &&
        activePkg != packageName &&
        activePkg != "com.android.systemui"
    ) {
      return active
    }

    val allWindows = windows ?: return active
    val preferredWindow =
      allWindows
        .filter { win ->
          win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
            win.root != null &&
            win.root?.packageName?.toString() != packageName
        }
        .maxByOrNull { win ->
          val pkg = win.root?.packageName?.toString().orEmpty()
          when {
            pkg == AutomationConfig.INSTAGRAM_PACKAGE -> 3
            pkg in AutomationConfig.SUPPORTED_BROWSER_PACKAGES -> 2
            win.isActive -> 1
            else -> 0
          }
        }
    return preferredWindow?.root ?: active
  }

  private fun checkCycleLimitReached() {
    val current = AutomationCoordinator.state.value
    if (current.currentCycleLoops >= current.maxLoopsPerCycle) {
      AutomationCoordinator.beginCooldownCycle()
    }
  }

  private fun pasteUrlIntoChromeBar(
    urlBar: AccessibilityNodeInfo,
    screenW: Int,
    screenH: Int,
  ): Boolean {
    return runCatching {
      urlBar.performAction(AccessibilityNodeInfo.ACTION_CLICK)
      val args = Bundle().apply {
        putCharSequence(
          AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
          AutomationConfig.TARGET_TASKS_URL,
        )
      }
      val textSet = urlBar.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
      if (!textSet) return false

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        urlBar.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
      } else {
        dispatchTap(screenW / 2, (screenH * 0.14f).toInt(), screenW, screenH)
      }
      true
    }.getOrDefault(false)
  }

  private fun launchBrowserToTasksUrl() {
    val preferred = AutomationCoordinator.state.value.preferredBrowserPackage
    val targetPkg = resolveInstalledBrowserPackage(preferred)
    val browserName = AutomationConfig.displayNameForPackage(targetPkg ?: preferred)
    AutomationCoordinator.log(LogLevel.INFO, "Ouverture de $browserName → pr.social/tasks")

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (targetPkg != null) {
          setPackage(targetPkg)
        }
      }
    runCatching { startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
  ) {
    val dispatched = dispatchTap(tapX, tapY, screenW, screenH)
    if (dispatched) return

    val rawNode = rawNodes[snapshot.id] ?: return
    var clickableTarget: AccessibilityNodeInfo? = rawNode
    var hops = 0
    while (clickableTarget != null && !clickableTarget.isClickable && hops < 3) {
      clickableTarget = clickableTarget.parent
      hops++
    }
    clickableTarget?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
  }

  private fun dispatchTap(x: Int, y: Int, screenW: Int, screenH: Int): Boolean {
    val humanMode = AutomationCoordinator.state.value.humanModeEnabled
    val jitterX =
      if (humanMode) Random.nextInt(-AutomationConfig.TAP_JITTER_X_PX, AutomationConfig.TAP_JITTER_X_PX + 1)
      else 0
    val jitterY =
      if (humanMode) Random.nextInt(-AutomationConfig.TAP_JITTER_Y_PX, AutomationConfig.TAP_JITTER_Y_PX + 1)
      else 0
    val clampedX = (x + jitterX).coerceIn(2, (screenW - 2).coerceAtLeast(2))
    val clampedY = (y + jitterY).coerceIn(2, (screenH - 2).coerceAtLeast(2))
    val path = Path().apply { moveTo(clampedX.toFloat(), clampedY.toFloat()) }
    val stroke =
      GestureDescription.StrokeDescription(
        path,
        0L,
        AutomationConfig.TAP_GESTURE_DURATION_MS,
      )
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    return dispatchGesture(gesture, null, null)
  }

  private fun performSwipeUp(screenW: Int, screenH: Int) {
    val path =
      Path().apply {
        moveTo(screenW * 0.5f, screenH * 0.68f)
        lineTo(screenW * 0.5f, screenH * 0.34f)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    dispatchGesture(gesture, null, null)
  }

  private data class CapturedTree(
    val snapshots: List<UiNodeSnapshot>,
    val rawNodes: Map<Int, AccessibilityNodeInfo>,
  )

  private fun captureTree(root: AccessibilityNodeInfo): CapturedTree {
    val snapshots = mutableListOf<UiNodeSnapshot>()
    val rawMap = mutableMapOf<Int, AccessibilityNodeInfo>()
    var counter = 0

    fun traverse(node: AccessibilityNodeInfo, parentId: Int?, depth: Int) {
      if (counter > 3500) return
      val rect = Rect()
      node.getBoundsInScreen(rect)
      val visible = node.isVisibleToUser

      if (!visible && depth > 5) return

      val id = counter++
      snapshots.add(
        UiNodeSnapshot(
          id = id,
          parentId = parentId,
          viewIdResourceName = node.viewIdResourceName,
          className = node.className?.toString(),
          text = node.text?.toString(),
          contentDescription = node.contentDescription?.toString(),
          bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
          isClickable = node.isClickable,
          isVisibleToUser = visible,
          isEnabled = node.isEnabled,
          depth = depth,
        ),
      )
      rawMap[id] = node
      val childCount = node.childCount
      for (i in 0 until childCount) {
        val child = node.getChild(i) ?: continue
        traverse(child, id, depth + 1)
      }
    }

    traverse(root, null, 0)
    return CapturedTree(snapshots, rawMap)
  }
}
