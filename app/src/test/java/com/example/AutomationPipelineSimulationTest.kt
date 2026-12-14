package com.example

import com.example.automation.AutomationConfig
import com.example.automation.AutomationCoordinator
import com.example.automation.AutomationPhase
import com.example.automation.NodeBounds
import com.example.automation.NodeCalibrator
import com.example.automation.ScreenDecision
import com.example.automation.TaskEventStage
import com.example.automation.UiNodeSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Simulates the full autonomous browser -> task -> Instagram -> verification pipeline
 * plus real-world browser/OCR/DOM edge cases (Brave & Chrome).
 */
class AutomationPipelineSimulationTest {

  private val w = 1080
  private val h = 2400

  private fun node(
    id: Int,
    parentId: Int? = null,
    text: String? = null,
    desc: String? = null,
    viewId: String? = null,
    className: String = "android.view.View",
    left: Int = 40,
    top: Int = 500,
    right: Int = 1040,
    bottom: Int = 600,
    clickable: Boolean = true,
    enabled: Boolean = true,
    visible: Boolean = true,
    depth: Int = 5,
  ) =
    UiNodeSnapshot(
      id = id,
      parentId = parentId,
      viewIdResourceName = viewId,
      className = className,
      text = text,
      contentDescription = desc,
      bounds = NodeBounds(left, top, right, bottom),
      isClickable = clickable,
      isVisibleToUser = visible,
      isEnabled = enabled,
      depth = depth,
    )

  @Test
  fun `brave already on pr_social tasks while DOM loads never triggers NavigateToTasksUrl reload loop`() {
    val loadingFrames =
      listOf(
        // Frame 1: Brave just opened pr.social/tasks, WebView DOM still empty
        listOf(
          node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195),
        ),
        // Frame 2: Address bar shows bare pr.social (truncated or redirecting to /tasks) while loading
        listOf(
          node(1, text = "pr.social", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195),
        ),
        // Frame 3: Toolbar scrolled offscreen (url_bar absent) and only scrolled header/footer visible
        listOf(
          node(10, text = "Les mieux payées", top = 420, bottom = 490, clickable = false),
          node(11, text = "Mes tâches", top = 2180, bottom = 2280),
          node(12, text = "Portefeuille", top = 2180, bottom = 2280),
        ),
        // Frame 4: OCR-only frame (all viewIdResourceName = null) with no NavigateToTasksUrl trap
        listOf(
          node(20, text = "Mes tâches", viewId = null, className = "ocr.Line", top = 2180, bottom = 2260),
          node(21, text = "Portefeuille", viewId = null, className = "ocr.Line", top = 2180, bottom = 2260),
        ),
      )

    for (frame in loadingFrames) {
      val decision =
        NodeCalibrator.analyzeScreen(
          packageName = AutomationConfig.BRAVE_PACKAGE,
          nodes = frame,
          screenWidth = w,
          screenHeight = h,
          hasFollowedCurrentTask = false,
          expectedStage = null,
        )
      assertFalse(
        "Unexpected URL reload triggered on frame $frame -> $decision",
        decision is ScreenDecision.NavigateToTasksUrl,
      )
      assertTrue(decision is ScreenDecision.WaitingForScreen)
    }
  }

  @Test
  fun `chrome on new tab, search prompt, google, or pr_social wallet navigates cleanly to tasks`() {
    val offTargetFrames =
      listOf(
        listOf(
          node(1, text = "Rechercher ou saisir une URL", viewId = "com.android.chrome:id/url_bar", top = 110, bottom = 195),
        ),
        listOf(
          node(1, text = "google.com", viewId = "com.android.chrome:id/url_bar", top = 110, bottom = 195),
        ),
        listOf(
          node(1, text = "pr.social/wallet", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195),
          node(2, text = "Solde disponible", top = 450, bottom = 520, clickable = false),
        ),
        listOf(
          node(1, text = "Nouvel onglet", viewId = null, top = 120, bottom = 200, clickable = false),
        ),
      )

    for (frame in offTargetFrames) {
      val decision =
        NodeCalibrator.analyzeScreen(
          packageName = AutomationConfig.CHROME_PACKAGE,
          nodes = frame,
          screenWidth = w,
          screenHeight = h,
          hasFollowedCurrentTask = false,
          expectedStage = null,
        )
      assertTrue(
        "Expected NavigateToTasksUrl on off-target frame $frame, got $decision",
        decision is ScreenDecision.NavigateToTasksUrl,
      )
    }
  }

  @Test
  fun `pr_social login or cloudflare page is not reloaded endlessly`() {
    val loginFrame =
      listOf(
        node(1, text = "pr.social/login", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195),
        node(2, text = "Se connecter à votre compte", top = 600, bottom = 680, clickable = false),
        node(3, text = "Mot de passe", top = 800, bottom = 860, clickable = false),
        node(4, text = "Se connecter", top = 1000, bottom = 1100),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = loginFrame,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(decision is ScreenDecision.WaitingForScreen)
    assertTrue((decision as ScreenDecision.WaitingForScreen).reason.contains("Session pr.social"))
  }

  @Test
  fun `merged instagram task row whose handle contains non-ig keyword is still selected`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195),
        node(2, text = "Abonnement sur Instagram · @tiktok_fans_club · places : 90 $0.0020", top = 820, bottom = 920),
        node(3, text = "Abonnement sur TikTok · @other_creator", top = 1040, bottom = 1140),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(decision is ScreenDecision.TapSubscriptionTask)
    assertEquals(870, (decision as ScreenDecision.TapSubscriptionTask).tapY)
  }

  @Test
  fun `android resolver with non-clickable TextView promotes clickable button container`() {
    val nodes =
      listOf(
        node(1, text = "Ouvrir avec", top = 1400, bottom = 1480, clickable = false),
        node(2, text = "Instagram", top = 1560, bottom = 1650, clickable = false),
        node(10, parentId = null, left = 60, top = 1880, right = 520, bottom = 2010, clickable = true),
        node(11, parentId = 10, text = "Une seule fois", className = "android.widget.TextView", left = 100, top = 1910, right = 480, bottom = 1980, clickable = false),
        node(20, parentId = null, left = 560, top = 1880, right = 1020, bottom = 2010, clickable = true),
        node(21, parentId = 20, text = "Toujours", className = "android.widget.TextView", left = 600, top = 1910, right = 980, bottom = 1980, clickable = false),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = "com.android.intentresolver",
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.OPEN_PROFILE_LINK,
      )

    assertTrue(decision is ScreenDecision.TapOpenInInstagramPrompt)
    val tapPrompt = decision as ScreenDecision.TapOpenInInstagramPrompt
    assertEquals(10, tapPrompt.node.id)
    assertEquals(290, tapPrompt.tapX)
  }

  @Test
  fun `home feed is detected as feed screen while real profile is not`() {
    val homeFeed =
      listOf(
        node(1, text = "Instagram", top = 110, bottom = 190, clickable = false),
        node(2, text = "suivre", top = 540, bottom = 610, left = 600, right = 780),
        node(3, text = "Voir les 14 commentaires", top = 1600, bottom = 1660, clickable = false),
        node(4, text = "Reels", top = 2210, bottom = 2290),
      )
    assertTrue(NodeCalibrator.looksLikeInstagramFeedScreen(homeFeed, h))

    val realProfile =
      listOf(
        node(1, text = "target_creator", top = 110, bottom = 180, clickable = false),
        node(2, text = "publications", top = 420, bottom = 460, clickable = false),
        node(3, text = "abonnés", top = 420, bottom = 460, clickable = false),
        node(4, text = "Suivre", left = 50, top = 740, right = 510, bottom = 830),
        node(5, text = "Envoyer un message", left = 540, top = 740, right = 1030, bottom = 830),
        node(6, text = "Reels", top = 2210, bottom = 2290),
      )
    assertFalse(NodeCalibrator.looksLikeInstagramFeedScreen(realProfile, h))
  }

  @Test
  fun `full end-to-end 8-step multi-cycle simulation completes normal, resume, too-fast, and full-spots tasks`() {
    // Cycle 1: Normal task with Countdown -> Start -> Link -> Follow -> Return -> TooFast -> Reverify -> Verify wait -> Next
    val browserPkg = AutomationConfig.BRAVE_PACKAGE

    // 1. Browser still loading pr.social/tasks -> waits without reload
    val s1 =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195)),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(s1 is ScreenDecision.WaitingForScreen)

    // 2. Task list appears -> picks top IG subscription row
    val s2 =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195),
          node(2, text = "Abonnement sur Instagram", top = 760, bottom = 840),
          node(3, text = "Abonnement sur Instagram", top = 1040, bottom = 1120),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(s2 is ScreenDecision.TapSubscriptionTask)

    // 3a. Preview modal countdown -> must wait
    val s3Wait =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "@alpha_brand", top = 960, bottom = 1020, clickable = false),
          node(2, text = "Le lien apparaît une fois la tâche commencée", top = 1180, bottom = 1240, clickable = false),
          node(3, text = "Commencer dans 2s", top = 1940, bottom = 2060),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.START_TASK,
      )
    assertTrue(s3Wait is ScreenDecision.WaitingForScreen)

    // 3b. Countdown finishes -> clicks Commencer · $0.0025
    val s3Start =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "@alpha_brand", top = 960, bottom = 1020, clickable = false),
          node(2, text = "Le lien apparaît une fois la tâche commencée", top = 1180, bottom = 1240, clickable = false),
          node(3, text = "Commencer · $0.0025", top = 1940, bottom = 2060),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.START_TASK,
      )
    assertTrue(s3Start is ScreenDecision.TapStartTask)
    assertEquals("@alpha_brand", (s3Start as ScreenDecision.TapStartTask).targetHandle)
    assertEquals(0.0025, s3Start.rewardUsd ?: 0.0, 0.00001)

    // 4. Profile link unlocked -> clicks left third of https://www.instagram.com/alpha_brand
    val s4 =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "Ouvrez le profil et suivez-le", top = 1120, bottom = 1180, clickable = false),
          node(2, text = "https://www.instagram.com/alpha_brand", left = 80, right = 980, top = 1240, bottom = 1350),
          node(3, text = "Vérifier mon abonnement", top = 1940, bottom = 2060),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.OPEN_PROFILE_LINK,
      )
    assertTrue(s4 is ScreenDecision.TapProfileLink)

    // 5a. Native Instagram opens -> clicks Suivre (not suggestion card!)
    val s5Follow =
      NodeCalibrator.analyzeScreen(
        AutomationConfig.INSTAGRAM_PACKAGE,
        listOf(
          node(1, text = "alpha_brand", top = 120, bottom = 190, clickable = false),
          node(2, text = "publications", top = 420, bottom = 460, clickable = false),
          node(3, text = "abonnés", top = 420, bottom = 460, clickable = false),
          node(4, text = "Suivre", left = 45, right = 520, top = 740, bottom = 830),
          node(5, text = "Envoyer un message", left = 550, right = 1035, top = 740, bottom = 830),
          node(6, text = "Suggestions pour vous", top = 1520, bottom = 1580, clickable = false),
          node(7, text = "Suivre", left = 120, right = 420, top = 1800, bottom = 1880),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.FOLLOW_PROFILE,
      )
    assertTrue(s5Follow is ScreenDecision.TapFollowButton)
    assertEquals(4, (s5Follow as ScreenDecision.TapFollowButton).node.id)

    // 5b. Button changes to Abonné(e) -> FollowVerified
    val s5Verified =
      NodeCalibrator.analyzeScreen(
        AutomationConfig.INSTAGRAM_PACKAGE,
        listOf(
          node(1, text = "alpha_brand", top = 120, bottom = 190, clickable = false),
          node(2, text = "publications", top = 420, bottom = 460, clickable = false),
          node(3, text = "abonnés", top = 420, bottom = 460, clickable = false),
          node(4, text = "Abonné(e)", left = 45, right = 520, top = 740, bottom = 830),
          node(5, text = "Envoyer un message", left = 550, right = 1035, top = 740, bottom = 830),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.FOLLOW_PROFILE,
      )
    assertTrue(s5Verified is ScreenDecision.FollowVerified)

    // 6a. Back in Brave: "Un peu trop vite" -> detects isTooFastRetry = true + Revérifier
    val s6TooFast =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "Un peu trop vite ! Veuillez patienter quelques secondes", top = 1480, bottom = 1560, clickable = false),
          node(2, text = "Revérifier", top = 1940, bottom = 2060),
        ),
        w,
        h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.VERIFY_SUBSCRIPTION,
      )
    assertTrue(s6TooFast is ScreenDecision.TapVerifySubscription)
    assertTrue((s6TooFast as ScreenDecision.TapVerifySubscription).isTooFastRetry)

    // 7. Verification submitted ("En vérification") -> WaitAndTapNextTask (5s wait before Tâche suivante)
    val s7Next =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "En vérification", top = 1320, bottom = 1400, clickable = false),
          node(2, text = "La vérification prend généralement quelques secondes", top = 1420, bottom = 1480, clickable = false),
          node(3, text = "Tâche suivante", top = 1940, bottom = 2060),
        ),
        w,
        h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.POST_VERIFY_AND_NEXT,
      )
    assertTrue(s7Next is ScreenDecision.WaitAndTapNextTask)
    assertTrue((s7Next as ScreenDecision.WaitAndTapNextTask).isConfirmedVerification)

    // Cycle 2 edge cases: Active "Tâche en cours -> Continuer" resumes cleanly, then "Toutes les places sont prises" skips immediately
    val sResume =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195),
          node(2, text = "Tâche en cours", top = 360, bottom = 420, clickable = false),
          node(3, text = "Abonnement sur Instagram · @next_user · $0.0020", top = 430, bottom = 500, clickable = false),
          node(4, text = "Continuer", left = 720, right = 990, top = 420, bottom = 510),
          node(5, text = "Abonnement sur Instagram", top = 900, bottom = 980),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(sResume is ScreenDecision.TapResumeActiveTask)

    val sFullSkip =
      NodeCalibrator.analyzeScreen(
        browserPkg,
        listOf(
          node(1, text = "Toutes les places sont prises", top = 1360, bottom = 1440, clickable = false),
          node(2, text = "Tâche suivante", top = 1940, bottom = 2060),
        ),
        w,
        h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(sFullSkip is ScreenDecision.TapNextTaskImmediate)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun `coordinator togglePause keeps phase and isPaused consistent and skipped tasks do not increment cycle`() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    try {
      AutomationCoordinator.setAccessibilityEnabled(true)
      AutomationCoordinator.resetStats()
      AutomationCoordinator.startAutomation()
      assertTrue(AutomationCoordinator.state.value.isRunning)
      assertFalse(AutomationCoordinator.state.value.isPaused)
      assertEquals(AutomationPhase.OPENING_CHROME, AutomationCoordinator.state.value.phase)

      AutomationCoordinator.updatePhase(AutomationPhase.FOLLOWING_PROFILE, "@target_user")
      AutomationCoordinator.togglePause()
      assertTrue(AutomationCoordinator.state.value.isPaused)
      assertEquals(AutomationPhase.PAUSED, AutomationCoordinator.state.value.phase)

      AutomationCoordinator.togglePause()
      assertFalse(AutomationCoordinator.state.value.isPaused)
      assertEquals(AutomationPhase.FOLLOWING_PROFILE, AutomationCoordinator.state.value.phase)

      // Verify skipped task does not increment cycle count while verified task does
      AutomationCoordinator.setPendingRewardUsd(0.0025, resetPrevious = true)
      AutomationCoordinator.recordSkippedFullTask()
      assertEquals(1, AutomationCoordinator.state.value.skippedFullCount)
      assertEquals(0, AutomationCoordinator.state.value.currentCycleLoops)
      assertEquals(0.0, AutomationCoordinator.state.value.totalEarnedUsd, 0.00001)

      AutomationCoordinator.setPendingRewardUsd(0.0025, resetPrevious = true)
      AutomationCoordinator.recordVerifiedTask()
      assertEquals(1, AutomationCoordinator.state.value.verifiedCount)
      assertEquals(1, AutomationCoordinator.state.value.currentCycleLoops)
      assertEquals(0.0025, AutomationCoordinator.state.value.totalEarnedUsd, 0.00001)

      // Cycle cooldown & reset
      AutomationCoordinator.beginCooldownCycle()
      assertEquals(AutomationPhase.COOLDOWN_PAUSE, AutomationCoordinator.state.value.phase)
      AutomationCoordinator.finishCooldownCycle()
      assertEquals(0, AutomationCoordinator.state.value.currentCycleLoops)
      assertEquals(AutomationPhase.OPENING_CHROME, AutomationCoordinator.state.value.phase)

      // Stop leaves phase IDLE and not paused
      AutomationCoordinator.stopAutomation()
      assertFalse(AutomationCoordinator.state.value.isRunning)
      assertFalse(AutomationCoordinator.state.value.isPaused)
      assertEquals(AutomationPhase.IDLE, AutomationCoordinator.state.value.phase)
    } finally {
      Dispatchers.resetMain()
    }
  }

  @Test
  fun `brave webview DOM nodes reported with isVisibleToUser false inside viewport still trigger task tap`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 195, visible = true),
        node(2, text = "Tâches", left = 120, right = 400, top = 340, bottom = 410, clickable = false, visible = false),
        node(
          id = 10,
          left = 60,
          right = 1020,
          top = 920,
          bottom = 1120,
          clickable = true,
          visible = false,
        ),
        node(
          id = 11,
          parentId = 10,
          text = "Abonnement sur Instagram, @creator_one",
          left = 180,
          right = 760,
          top = 960,
          bottom = 1020,
          clickable = false,
          visible = false,
        ),
        node(12, text = "Accueil", left = 60, right = 210, top = 2180, bottom = 2260, clickable = false, visible = true),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue("Expected TapSubscriptionTask for in-viewport Brave DOM nodes, got $decision", decision is ScreenDecision.TapSubscriptionTask)
    val tap = decision as ScreenDecision.TapSubscriptionTask
    assertEquals(10, tap.node.id)
    assertTrue(tap.tapY in 920..1120)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun `coordinator attachService auto starts active running session and updatePhase ignores stale PAUSED when running`() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    try {
      var bridgeStarted = false
      val fakeBridge =
        object : AutomationCoordinator.ServiceControlBridge {
          override fun onStartRequested() {
            bridgeStarted = true
          }

          override fun onPauseToggled(paused: Boolean) = Unit

          override fun onStopRequested() = Unit

          override fun onOpenBrowserRequested() = Unit

          override fun onRefreshOverlayRequested() = Unit

          override fun onWatchdogPulse() = Unit
        }

      AutomationCoordinator.setAccessibilityEnabled(true)
      AutomationCoordinator.stopAutomation()
      AutomationCoordinator.startAutomation()
      assertTrue(AutomationCoordinator.state.value.isRunning)
      assertFalse(AutomationCoordinator.state.value.isPaused)

      // Calling attachService after startAutomation must automatically wake the bridge
      AutomationCoordinator.attachService(fakeBridge)
      assertTrue(bridgeStarted)

      // Calling updatePhase(PAUSED) while unpaused must never poison phase to PAUSED
      AutomationCoordinator.updatePhase(AutomationPhase.SELECTING_TASK)
      AutomationCoordinator.updatePhase(AutomationPhase.PAUSED)
      assertEquals(AutomationPhase.SELECTING_TASK, AutomationCoordinator.state.value.phase)

      AutomationCoordinator.detachService()
      AutomationCoordinator.stopAutomation()
    } finally {
      Dispatchers.resetMain()
    }
  }
}
