package com.example

import com.example.automation.AutomationConfig
import com.example.automation.NodeBounds
import com.example.automation.NodeCalibrator
import com.example.automation.ScreenDecision
import com.example.automation.TaskEventStage
import com.example.automation.UiNodeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeCalibratorTest {

  private val w = 1080
  private val h = 2400

  private fun node(
    id: Int,
    text: String? = null,
    desc: String? = null,
    viewId: String? = null,
    left: Int = 50,
    top: Int = 500,
    right: Int = 1030,
    bottom: Int = 600,
    clickable: Boolean = true,
  ) =
    UiNodeSnapshot(
      id = id,
      parentId = null,
      viewIdResourceName = viewId,
      className = "android.widget.Button",
      text = text,
      contentDescription = desc,
      bounds = NodeBounds(left, top, right, bottom),
      isClickable = clickable,
      isVisibleToUser = true,
      isEnabled = true,
      depth = 2,
    )

  @Test
  fun `step 2 selects top subscription task from list`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.android.chrome:id/url_bar", top = 120, bottom = 220),
        node(2, text = "Abonnement sur Instagram", top = 1050, bottom = 1130),
        node(3, text = "Abonnement sur Instagram", top = 1260, bottom = 1340),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapSubscriptionTask)
    assertEquals(1090, (decision as ScreenDecision.TapSubscriptionTask).tapY)
  }

  @Test
  fun `step 3 taps Commencer button`() {
    val nodes =
      listOf(
        node(1, text = "@kerim03_celik", top = 980, bottom = 1040, clickable = false),
        node(2, text = "Commencer · $0.0028", top = 1950, bottom = 2080),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapStartTask)
    assertEquals("@kerim03_celik", (decision as ScreenDecision.TapStartTask).targetHandle)
  }

  @Test
  fun `step 4 taps left-center of instagram link avoiding copy button`() {
    val nodes =
      listOf(
        node(1, text = "www.instagram.com...", left = 80, top = 1320, right = 980, bottom = 1440),
        node(2, text = "Vérifier mon abonnement", top = 1850, bottom = 1980),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapProfileLink)
    val tap = decision as ScreenDecision.TapProfileLink
    assertTrue("Tap X ${tap.tapX} must stay on left side away from copy button", tap.tapX < 450)
  }

  @Test
  fun `step 5 picks primary Suivre button and ignores bottom Suggestions Suivre buttons`() {
    val nodes =
      listOf(
        node(1, text = "publications", left = 340, top = 460, right = 540, bottom = 500, clickable = false),
        node(2, text = "followers", left = 600, top = 460, right = 780, bottom = 500, clickable = false),
        node(3, text = "suivi(e)s", left = 820, top = 460, right = 1000, bottom = 500, clickable = false),
        node(4, text = "Suivre", left = 35, top = 610, right = 480, bottom = 700),
        node(5, text = "Envoyer un message", left = 495, top = 610, right = 940, bottom = 700),
        node(6, text = "Suggestions", left = 40, top = 770, right = 300, bottom = 820, clickable = false),
        node(7, text = "Suivre", left = 60, top = 1280, right = 420, bottom = 1370),
        node(8, text = "Suivre", left = 460, top = 1280, right = 820, bottom = 1370),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    val follow = decision as ScreenDecision.TapFollowButton
    assertEquals(4, follow.node.id)
    assertEquals(655, follow.tapY)
  }

  @Test
  fun `step 6 verifies Suivre became Suivi(e) without confusing stats label`() {
    val nodes =
      listOf(
        node(1, text = "publications", left = 340, top = 460, right = 540, bottom = 500, clickable = false),
        node(2, text = "130\nsuivi(e)s", left = 820, top = 420, right = 1000, bottom = 500, clickable = false),
        node(3, text = "Suivi(e) ", left = 35, top = 610, right = 480, bottom = 700),
        node(4, text = "Envoyer un message", left = 495, top = 610, right = 940, bottom = 700),
        node(5, text = "Suggestions", left = 40, top = 770, right = 300, bottom = 820, clickable = false),
        node(6, text = "Suivre", left = 60, top = 1280, right = 420, bottom = 1370),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.FollowVerified)
  }

  @Test
  fun `step 7 clicks Verifier mon abonnement once follow is verified`() {
    val nodes =
      listOf(
        node(1, text = "www.instagram.com...", left = 80, top = 1320, right = 980, bottom = 1440),
        node(2, text = "Vérifier mon abonnement", top = 1850, bottom = 1980),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
      )

    assertTrue(decision is ScreenDecision.TapVerifySubscription)
  }

  @Test
  fun `step 8 waits 5s then clicks Tache suivante on En verification screen`() {
    val nodes =
      listOf(
        node(1, text = "En vérification", top = 1320, bottom = 1390, clickable = false),
        node(2, text = "Tâche suivante", top = 1800, bottom = 1930),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
      )

    assertTrue(decision is ScreenDecision.WaitAndTapNextTask)
  }

  @Test
  fun `special case clicks Tache suivante immediately when Toutes les places sont prises`() {
    val nodes =
      listOf(
        node(1, text = "Toutes les places sont prises", top = 1760, bottom = 1860, clickable = false),
        node(2, text = "Tâche suivante", top = 1940, bottom = 2070),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapNextTaskImmediate)
  }

  @Test
  fun `step 3 taps Commencer · $0_0043 in Brave even with 100 background task items`() {
    val nodes = mutableListOf<UiNodeSnapshot>()
    nodes.add(node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200))
    var id = 2
    for (i in 0 until 100) {
      nodes.add(
        node(
          id = id++,
          text = "Abonnement sur Instagram",
          top = 1000 + (i % 5) * 180,
          bottom = 1080 + (i % 5) * 180,
        ),
      )
    }
    nodes.add(node(id++, text = "@adarpoonawalla", top = 980, bottom = 1040, clickable = false))
    nodes.add(node(id++, text = "Le lien apparaît une fois la tâche commencée.", top = 1480, bottom = 1540, clickable = false))
    val btnId = id++
    nodes.add(
      UiNodeSnapshot(
        id = btnId,
        parentId = null,
        viewIdResourceName = null,
        className = "android.widget.Button",
        text = null,
        contentDescription = null,
        bounds = NodeBounds(45, 1940, 1035, 2080),
        isClickable = true,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 4,
      ),
    )
    nodes.add(
      UiNodeSnapshot(
        id = id,
        parentId = btnId,
        viewIdResourceName = null,
        className = "android.widget.TextView",
        text = "Commencer · $0.0043",
        contentDescription = null,
        bounds = NodeBounds(290, 1985, 790, 2035),
        isClickable = false,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 5,
      ),
    )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapStartTask)
    val tap = decision as ScreenDecision.TapStartTask
    assertEquals(2010, tap.tapY)
    assertEquals("@adarpoonawalla", tap.targetHandle)
  }

  @Test
  fun `does not bounce back to pr social while Brave is opening instagram link`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/adarpoonawalla", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Chargement…", top = 600, bottom = 660, clickable = false),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `never clicks Verifier mon abonnement when link not matched and follow not yet completed`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Confirmez votre abonnement", top = 1600, bottom = 1680, clickable = false),
        node(3, text = "Vérifier mon abonnement", top = 1940, bottom = 2080),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `step 5 detects tight OCR Suivre label in Instagram header`() {
    val nodes =
      listOf(
        node(1, text = "12 publications", left = 340, top = 460, right = 560, bottom = 500, clickable = false),
        node(2, text = "340 followers", left = 600, top = 460, right = 790, bottom = 500, clickable = false),
        UiNodeSnapshot(
          id = 3,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "Suivre",
          contentDescription = null,
          bounds = NodeBounds(190, 625, 305, 675), // 115px tight OCR text box
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
        node(4, text = "Envoyer un message", left = 495, top = 610, right = 940, bottom = 700),
        node(5, text = "Suggestions", left = 40, top = 770, right = 300, bottom = 820, clickable = false),
        node(6, text = "Suivre", left = 60, top = 1280, right = 420, bottom = 1370),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(3, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `step 5 detects Suivre in Brave web profile with long bio pushing buttons to 54 percent height`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/ann.applesweet", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "522\npublications", left = 320, top = 560, right = 520, bottom = 640, clickable = false),
        node(3, text = "90,8 k\nfollowers", left = 560, top = 560, right = 740, bottom = 640, clickable = false),
        node(4, text = "2 047\nsuivi(e)s", left = 790, top = 560, right = 970, bottom = 640, clickable = false),
        UiNodeSnapshot(
          id = 5,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "Suivre",
          contentDescription = null,
          bounds = NodeBounds(185, 1300, 295, 1345),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
        node(6, text = "Contacter", left = 455, top = 1280, right = 880, bottom = 1370),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(5, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `step 6 detects Suivi(e) v with chevron in Brave and ignores bottom Suggestions pour vous Suivre`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/vanillaswingers", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "114 publications", left = 320, top = 560, right = 540, bottom = 640, clickable = false),
        node(3, text = "288 k followers", left = 560, top = 560, right = 760, bottom = 640, clickable = false),
        node(4, text = "18 suivi(e)s", left = 800, top = 560, right = 970, bottom = 640, clickable = false),
        UiNodeSnapshot(
          id = 5,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "Suivi(e) v",
          contentDescription = null,
          bounds = NodeBounds(170, 1155, 340, 1205),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
        node(6, text = "Contacter", left = 485, top = 1135, right = 875, bottom = 1225),
        node(7, text = "Suggestions pour vous", left = 40, top = 1310, right = 450, bottom = 1360, clickable = false),
        node(8, text = "Suivre", left = 60, top = 1850, right = 420, bottom = 1930),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.FollowVerified)
  }

  @Test
  fun `step 5 detects centered full-width OCR Suivre when no Contacter button exists`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/noahjt0_", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "0 publications", left = 320, top = 560, right = 520, bottom = 640, clickable = false),
        node(3, text = "440 followers", left = 560, top = 560, right = 740, bottom = 640, clickable = false),
        node(4, text = "246 suivi(e)s", left = 790, top = 560, right = 970, bottom = 640, clickable = false),
        UiNodeSnapshot(
          id = 5,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "Suivre",
          contentDescription = null,
          bounds = NodeBounds(425, 1020, 560, 1068), // centered inside full-width button
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
        node(6, text = "Suggestions pour vous", left = 40, top = 1850, right = 450, bottom = 1900, clickable = false),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(5, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `step 6 detects centered full-width OCR Suivi(e) v when no Contacter button exists`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/noahjt0_", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "0 publications", left = 320, top = 560, right = 520, bottom = 640, clickable = false),
        node(3, text = "440 followers", left = 560, top = 560, right = 740, bottom = 640, clickable = false),
        node(4, text = "246 suivi(e)s", left = 790, top = 560, right = 970, bottom = 640, clickable = false),
        UiNodeSnapshot(
          id = 5,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "Suivi(e) v",
          contentDescription = null,
          bounds = NodeBounds(400, 1020, 585, 1068),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.FollowVerified)
  }

  @Test
  fun `extractRewardUsd reads task reward in modal and ignores top balance`() {
    val nodes =
      listOf(
        node(1, text = "$0.16", top = 280, bottom = 330, clickable = false), // top balance bar < 30%
        node(2, text = "Commencer · $0.0043", top = 1950, bottom = 2080),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapStartTask)
    val start = decision as ScreenDecision.TapStartTask
    assertEquals(0.0043, start.rewardUsd ?: 0.0, 0.00001)
  }

  @Test
  fun `auto confirms explicit Ouvrir dans Instagram dialog`() {
    val nodes =
      listOf(
        node(1, text = "Quitter Brave pour ouvrir dans Instagram ?", top = 1050, bottom = 1140, clickable = false),
        node(2, text = "Annuler", left = 120, top = 1240, right = 480, bottom = 1320),
        node(3, text = "Ouvrir", left = 540, top = 1240, right = 920, bottom = 1320),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapOpenInInstagramPrompt)
    assertEquals(3, (decision as ScreenDecision.TapOpenInInstagramPrompt).node.id)
  }

  @Test
  fun `never clicks Utiliser Instagram Lite banner as an open prompt`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/vanillaswingers", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Utiliser Instagram Lite", top = 1920, bottom = 2020),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `detects Instagram rate limit alert and pauses automation safely`() {
    val nodes =
      listOf(
        node(1, text = "Réessayer plus tard", top = 1050, bottom = 1120, clickable = false),
        node(2, text = "Nous limitons la fréquence de certaines actions pour protéger notre communauté.", top = 1150, bottom = 1280, clickable = false),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.AlertInstagramBlockedOrLogin)
  }

  @Test
  fun `pr social modal with Abonnement sur Instagram never triggers premature FollowVerified or Verify`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 620, bottom = 690, clickable = false),
        node(3, text = "Confirmez votre abonnement", top = 1100, bottom = 1160, clickable = false),
        node(4, text = "www.instagram.com/noahjt0_", left = 90, top = 1280, right = 880, bottom = 1360),
        node(5, text = "Vérifier mon abonnement", top = 1850, bottom = 1980),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapProfileLink)
  }

  @Test
  fun `finds Instagram profile link on compact 720x1280 Android 8-10 screen`() {
    val smallW = 720
    val smallH = 1280
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.android.chrome:id/url_bar", left = 40, top = 70, right = 680, bottom = 130),
        node(2, text = "Confirmez votre abonnement", left = 40, top = 600, right = 680, bottom = 640, clickable = false),
        node(3, text = "https://www.instagram.com/testuser", left = 48, top = 690, right = 600, bottom = 730),
        node(4, text = "Vérifier mon abonnement", left = 40, top = 960, right = 680, bottom = 1040),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = smallW,
        screenHeight = smallH,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapProfileLink)
    val tap = decision as ScreenDecision.TapProfileLink
    assertTrue(tap.tapX < (smallW * 0.68f).toInt())
  }

  @Test
  fun `supports Instagram Lite profile follow and Recents browser card selection`() {
    val igLiteNodes =
      listOf(
        node(1, text = "120 publications", left = 250, top = 420, right = 490, bottom = 465, clickable = false),
        node(2, text = "540 followers", left = 530, top = 420, right = 760, bottom = 465, clickable = false),
        node(3, text = "Suivre", left = 45, top = 620, right = 500, bottom = 700),
      )
    val followDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_LITE_PACKAGE,
        nodes = igLiteNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(followDecision is ScreenDecision.TapFollowButton)

    val recentsNodes =
      listOf(
        node(1, text = "Instagram Lite", left = 100, top = 380, right = 420, bottom = 440, clickable = false),
        node(2, text = "Brave", left = 540, top = 380, right = 880, bottom = 440, clickable = false),
      )
    val card =
      NodeCalibrator.findBrowserInRecents(
        nodes = recentsNodes,
        preferredBrowserPackage = AutomationConfig.BRAVE_PACKAGE,
        screenWidth = w,
        screenHeight = h,
      )
    assertTrue(card != null)
    assertEquals("Brave", card?.browserName)
  }

  @Test
  fun `never taps background task row when modal text is already open`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 700, bottom = 780),
        node(3, text = "Confirmez votre abonnement", top = 1200, bottom = 1260, clickable = false),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `step 6 detects Abonne v next to Envoyer un message and ignores bottom Comptes a decouvrir S abonner`() {
    val nodes =
      listOf(
        node(1, text = "publications", left = 300, top = 430, right = 520, bottom = 470, clickable = false),
        node(2, text = "abonnés", left = 550, top = 430, right = 730, bottom = 470, clickable = false),
        node(3, text = "abonnements", left = 760, top = 430, right = 1000, bottom = 470, clickable = false),
        node(4, text = "Abonné(e) : daniellah3626", left = 180, top = 890, right = 620, bottom = 940, clickable = false),
        UiNodeSnapshot(
          id = 5,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "Abonné v",
          contentDescription = null,
          bounds = NodeBounds(180, 1020, 355, 1070),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
        node(6, text = "Envoyer un message", left = 490, top = 1000, right = 920, bottom = 1090),
        node(7, text = "Comptes à découvrir", left = 30, top = 1140, right = 420, bottom = 1190, clickable = false),
        node(8, text = "Afficher tout", left = 800, top = 1140, right = 1030, bottom = 1190, clickable = false),
        node(9, text = "S'abonner", left = 65, top = 1660, right = 415, bottom = 1755),
        node(10, text = "S'abonner", left = 480, top = 1660, right = 830, bottom = 1755),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.FollowVerified)
  }

  @Test
  fun `step 5 ignores Abonne(e) par social context above S abonner and clicks primary S abonner`() {
    val nodes =
      listOf(
        node(1, text = "publications", left = 300, top = 430, right = 520, bottom = 470, clickable = false),
        node(2, text = "abonnés", left = 550, top = 430, right = 730, bottom = 470, clickable = false),
        node(3, text = "Abonné(e) : daniellah3626", left = 180, top = 890, right = 620, bottom = 940, clickable = false),
        node(4, text = "S'abonner", left = 50, top = 1000, right = 460, bottom = 1090),
        node(5, text = "Envoyer un message", left = 490, top = 1000, right = 920, bottom = 1090),
        node(6, text = "Comptes à découvrir", left = 30, top = 1140, right = 420, bottom = 1190, clickable = false),
        node(7, text = "S'abonner", left = 65, top = 1660, right = 415, bottom = 1755),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(4, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `extractRewardUsd ignores background tasks wallet balance and withdraw minimum`() {
    val nodes =
      listOf(
        node(1, text = "Solde : $0.42", top = 740, bottom = 790, clickable = false),
        node(2, text = "Abonnement sur Instagram $0.0250", top = 860, bottom = 920, clickable = false),
        node(3, text = "@compte_cible", top = 980, bottom = 1040, clickable = false),
        node(4, text = "Récompense : $0.0031", top = 1160, bottom = 1220, clickable = false),
        node(5, text = "Retrait minimum $5.00", top = 1520, bottom = 1570, clickable = false),
        node(6, text = "Confirmez votre abonnement", top = 1600, bottom = 1660, clickable = false),
        node(7, text = "www.instagram.com/compte_cible", top = 1710, bottom = 1790),
        node(8, text = "Vérifier mon abonnement", top = 1940, bottom = 2070),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapProfileLink)
    val link = decision as ScreenDecision.TapProfileLink
    assertEquals(0.0031, link.rewardUsd ?: 0.0, 0.00001)
  }

  @Test
  fun `failed verification modal clicks Tache suivante immediately without confirming reward`() {
    val nodes =
      listOf(
        node(1, text = "Vérification échouée : abonnement non détecté", top = 1300, bottom = 1380, clickable = false),
        node(2, text = "Tâche suivante", top = 1900, bottom = 2030),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
      )

    assertTrue(decision is ScreenDecision.TapNextTaskImmediate)
  }

  @Test
  fun `unconfirmed Tache suivante modal without En verification sets isConfirmedVerification false`() {
    val nodes =
      listOf(
        node(1, text = "Action terminée", top = 1300, bottom = 1380, clickable = false),
        node(2, text = "Tâche suivante", top = 1900, bottom = 2030),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
      )

    assertTrue(decision is ScreenDecision.WaitAndTapNextTask)
    assertEquals(false, (decision as ScreenDecision.WaitAndTapNextTask).isConfirmedVerification)
  }

  @Test
  fun `stays in full web mode and ignores mobile web Ouvrir dans Instagram banner`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/testuser", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Ouvrir dans l'application Instagram", top = 1750, bottom = 1830, clickable = false),
        node(3, text = "Ouvrir", left = 120, top = 1860, right = 960, bottom = 1960),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        preferInstagramLite = true,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `selects Instagram Lite when Android resolver chooser is opened by browser`() {
    val nodes =
      listOf(
        node(1, text = "Ouvrir avec", top = 1200, bottom = 1260, clickable = false),
        node(2, text = "Instagram", left = 100, top = 1360, right = 420, bottom = 1480),
        node(3, text = "Instagram Lite", left = 480, top = 1360, right = 860, bottom = 1480),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = "android",
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        preferInstagramLite = true,
      )

    assertTrue(decision is ScreenDecision.TapOpenInInstagramPrompt)
    assertEquals("Instagram Lite", (decision as ScreenDecision.TapOpenInInstagramPrompt).promptLabel)
  }

  @Test
  fun `step 3 detects Commencer button docked at 98 percent bottom in gesture navigation mode`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "@gesture_user", top = 1120, bottom = 1180, clickable = false),
        node(3, text = "Le lien apparaît une fois la tâche commencée.", top = 1680, bottom = 1740, clickable = false),
        node(4, text = "Commencer · $0.0043", left = 45, top = 2215, right = 1035, bottom = 2355),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapStartTask)
    val tap = decision as ScreenDecision.TapStartTask
    assertEquals(2285, tap.tapY)
    assertEquals(0.0043, tap.rewardUsd ?: 0.0, 0.00001)
  }

  @Test
  fun `step 5 never skips full-width Suivre button when bio contains Suivi or Abonne words`() {
    val nodes =
      listOf(
        node(1, text = "publications", left = 300, top = 430, right = 520, bottom = 470, clickable = false),
        node(2, text = "abonnés", left = 550, top = 430, right = 730, bottom = 470, clickable = false),
        node(3, text = "Suivi quotidien • Abonné VIP", left = 45, top = 740, right = 760, bottom = 800, clickable = false),
        node(4, text = "S'abonner", left = 40, top = 960, right = 1040, bottom = 1045),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(4, (decision as ScreenDecision.TapFollowButton).node.id)
    assertTrue(NodeCalibrator.isFollowedButtonLabel("abonné ⌄"))
    assertTrue(NodeCalibrator.isFollowedButtonLabel("suivi(e) v"))
    assertTrue(!NodeCalibrator.isFollowedButtonLabel("suivi quotidien"))
    assertTrue(!NodeCalibrator.isFollowedButtonLabel("abonné vip"))
  }

  @Test
  fun `step 5 prioritizes Suivre over S abonner when both exist on the same screen`() {
    val nodes =
      listOf(
        node(1, text = "publications", left = 300, top = 430, right = 520, bottom = 470, clickable = false),
        node(2, text = "followers", left = 550, top = 430, right = 730, bottom = 470, clickable = false),
        node(3, text = "S'abonner", left = 45, top = 820, right = 450, bottom = 905),
        node(4, text = "Suivre", left = 45, top = 960, right = 480, bottom = 1045),
        node(5, text = "Envoyer un message", left = 500, top = 960, right = 940, bottom = 1045),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(4, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `recognizes all post-click labels for Suivre, S abonner, and Follow`() {
    val validPostClickLabels =
      listOf(
        "suivie(e)",
        "suivi(e)",
        "suivi (e)",
        "suivie",
        "suivi",
        "abonné",
        "abonnée",
        "abonné(e)",
        "abonné (e)",
        "abonné ⌄",
        "abonné v",
        "followed",
        "following",
        "following v",
      )
    for (label in validPostClickLabels) {
      assertTrue("Expected '$label' to match FollowVerified", NodeCalibrator.isFollowedButtonLabel(label))
    }
  }

  @Test
  fun `step 5 detects narrow WebView Suivre text leaf inside Brave full-width button container`() {
    val parentButton =
      UiNodeSnapshot(
        id = 10,
        parentId = null,
        viewIdResourceName = null,
        className = "android.widget.Button",
        text = "",
        contentDescription = null,
        bounds = NodeBounds(40, 1005, 930, 1085),
        isClickable = true,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 8,
      )
    val narrowLeaf =
      UiNodeSnapshot(
        id = 11,
        parentId = 10,
        viewIdResourceName = null,
        className = "android.widget.TextView",
        text = "Suivre",
        contentDescription = null,
        bounds = NodeBounds(435, 1028, 535, 1068), // width = 100px (< 12% of 1080)
        isClickable = false,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 9,
      )
    val nodes =
      listOf(
        node(1, text = "instagram.com/issa_sobh", viewId = "com.brave.browser:id/url_bar", top = 160, bottom = 240),
        parentButton,
        narrowLeaf,
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = 2340,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapFollowButton)
    val follow = decision as ScreenDecision.TapFollowButton
    assertEquals(10, follow.node.id)
    assertEquals(485, follow.tapX)
    assertEquals(1045, follow.tapY)
  }

  @Test
  fun `step 4 modal with En cours and Annuler la tache clicks instagram link instead of starting or canceling`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 660, bottom = 730, clickable = false),
        node(3, text = "En cours", top = 740, bottom = 790, clickable = false),
        node(4, text = "RÉCOMPENSE", top = 880, bottom = 920, clickable = false),
        node(5, text = "$0.002", top = 940, bottom = 1000, clickable = false),
        node(6, text = "@joh_nah_308", top = 940, bottom = 1000, clickable = false),
        node(7, text = "Ouvrez le profil et suivez-le", top = 1180, bottom = 1240, clickable = false),
        node(8, text = "www.instagram.com...", left = 80, top = 1280, right = 900, bottom = 1380),
        node(9, text = "Confirmez votre abonnement", top = 1520, bottom = 1580, clickable = false),
        node(10, text = "Annuler la tâche", left = 80, top = 2010, right = 450, bottom = 2090),
        node(11, text = "Le lien ne fonctionne pas", left = 490, top = 2010, right = 990, bottom = 2090),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapProfileLink)
    val link = decision as ScreenDecision.TapProfileLink
    assertEquals(8, link.node.id)
    assertTrue(link.tapX < 450)
  }

  @Test
  fun `cancel confirmation dialog selects Garder la tache instead of Annuler la tache`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Voulez-vous vraiment annuler cette tâche ?", top = 1200, bottom = 1280, clickable = false),
        node(3, text = "Garder la tâche", left = 60, top = 1800, right = 500, bottom = 1920),
        node(4, text = "Annuler la tâche", left = 540, top = 1800, right = 1020, bottom = 1920),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapKeepTask)
    val keep = decision as ScreenDecision.TapKeepTask
    assertEquals(3, keep.node.id)
    assertEquals(280, keep.tapX)
    assertEquals(1860, keep.tapY)
  }

  @Test
  fun `step 3 modal with Ouvrez le profil et suivez-le and Confirmez votre abonnement clicks Commencer`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 900, bottom = 970, clickable = false),
        node(3, text = "@massphere85", top = 975, bottom = 1030, clickable = false),
        node(4, text = "RÉCOMPENSE", top = 1120, bottom = 1165, clickable = false),
        node(5, text = "$0.002", top = 1220, bottom = 1280, clickable = false),
        node(6, text = "PLACES RESTANTES", top = 1120, bottom = 1200, clickable = false),
        node(7, text = "1,601", top = 1220, bottom = 1280, clickable = false),
        node(8, text = "Ouvrez le profil et suivez-le", top = 1400, bottom = 1460, clickable = false),
        node(9, text = "Le lien apparaît une fois la tâche commencée.", top = 1480, bottom = 1540, clickable = false),
        node(10, text = "Confirmez votre abonnement", top = 1620, bottom = 1680, clickable = false),
        node(11, text = "Nous vérifions nous-mêmes. Aucune capture d'écran n'est nécessaire.", top = 1700, bottom = 1780, clickable = false),
        node(12, text = "Commencer · $0.002", left = 45, top = 1940, right = 1035, bottom = 2080),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapStartTask)
    val start = decision as ScreenDecision.TapStartTask
    assertEquals(12, start.node.id)
    assertEquals("@massphere85", start.targetHandle)
    assertEquals(0.002, start.rewardUsd ?: 0.0, 0.0001)
  }

  @Test
  fun `step 2 skips TikTok and YouTube tasks and selects Abonnement sur Instagram`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur TikTok", top = 860, bottom = 940),
        node(3, text = "Abonnement sur YouTube", top = 1040, bottom = 1120),
        node(4, text = "J'aime sur Instagram", top = 1220, bottom = 1300),
        node(5, text = "Abonnement sur Instagram", top = 1420, bottom = 1500),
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
    val tap = decision as ScreenDecision.TapSubscriptionTask
    assertEquals(5, tap.node.id)
    assertEquals(1460, tap.tapY)
  }

  @Test
  fun `step 2 waits instead of clicking when only TikTok or non-Instagram tasks exist`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur TikTok", top = 860, bottom = 940),
        node(3, text = "Abonnement sur YouTube", top = 1040, bottom = 1120),
        node(4, text = "J'aime sur Instagram", top = 1220, bottom = 1300),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `dismisses TikTok modal instead of clicking Commencer`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur TikTok", top = 880, bottom = 950, clickable = false),
        node(3, text = "×", left = 920, top = 860, right = 1020, bottom = 950),
        node(4, text = "PLACES RESTANTES", top = 1120, bottom = 1180, clickable = false),
        node(5, text = "Commencer · $0.002", top = 1940, bottom = 2080),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.DismissWrongTaskModal)
    val dismiss = decision as ScreenDecision.DismissWrongTaskModal
    assertEquals(3, dismiss.node?.id)
  }

  @Test
  fun `step 8 confirms Ouvrir Mes taches with Tache suivante and parses reward fallback`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "RÉCOMPENSE", top = 1000, bottom = 1050, clickable = false),
        node(3, text = "0.002", top = 1060, bottom = 1120, clickable = false),
        node(4, text = "Ouvrir « Mes tâches »", top = 1520, bottom = 1590, clickable = false),
        node(5, text = "Tâche suivante", top = 1900, bottom = 2030),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
      )

    assertTrue(decision is ScreenDecision.WaitAndTapNextTask)
    assertEquals(true, (decision as ScreenDecision.WaitAndTapNextTask).isConfirmedVerification)
    assertEquals(0.002, NodeCalibrator.extractRewardUsd(nodes, h) ?: 0.0, 0.0001)
  }

  @Test
  fun `step 3 waits on grey Commencer dans 2 s countdown without clicking`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 900, bottom = 970, clickable = false),
        node(3, text = "@joh_nah_308", top = 975, bottom = 1030, clickable = false),
        node(4, text = "Le lien apparaît une fois la tâche commencée.", top = 1480, bottom = 1540, clickable = false),
        node(5, text = "Commencer dans  2 s", left = 45, top = 1940, right = 1035, bottom = 2080),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
    assertTrue(NodeCalibrator.isStartCountdownLabel(NodeCalibrator.normalize("Commencer dans  2 s")))
    assertTrue(!NodeCalibrator.isStartActionLabel(NodeCalibrator.normalize("Commencer dans  2 s")))
  }

  @Test
  fun `step 3 waits when Commencer button is disabled grey while loading link`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 900, bottom = 970, clickable = false),
        node(3, text = "Le lien apparaît une fois la tâche commencée.", top = 1480, bottom = 1540, clickable = false),
        UiNodeSnapshot(
          id = 4,
          parentId = null,
          viewIdResourceName = null,
          className = "android.widget.Button",
          text = null,
          contentDescription = null,
          bounds = NodeBounds(45, 1940, 1035, 2080),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = false,
          depth = 4,
        ),
        UiNodeSnapshot(
          id = 5,
          parentId = 4,
          viewIdResourceName = null,
          className = "android.widget.TextView",
          text = "Commencer · $0.002",
          contentDescription = null,
          bounds = NodeBounds(290, 1985, 790, 2035),
          isClickable = false,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 5,
        ),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
    assertTrue((decision as ScreenDecision.WaitingForScreen).reason.contains("gris"))
  }

  @Test
  fun `instagram lite with Abonne v and Comptes a decouvrir S abonner returns FollowVerified`() {
    val nodes =
      listOf(
        node(1, text = "publications", left = 360, top = 400, right = 540, bottom = 445, clickable = false),
        node(2, text = "abonnés", left = 560, top = 400, right = 700, bottom = 445, clickable = false),
        node(3, text = "abonnements", left = 720, top = 400, right = 950, bottom = 445, clickable = false),
        UiNodeSnapshot(
          id = 4,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "Abonné v",
          contentDescription = null,
          bounds = NodeBounds(140, 700, 340, 750),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
        node(5, text = "Envoyer un message", left = 490, top = 685, right = 910, bottom = 770),
        node(6, text = "Comptes à découvrir", left = 30, top = 820, right = 420, bottom = 870, clickable = false),
        node(7, text = "S'abonner", left = 65, top = 1360, right = 415, bottom = 1460),
        node(8, text = "S'abonner", left = 520, top = 1360, right = 870, bottom = 1460),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_LITE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        preferInstagramLite = true,
      )

    assertTrue(decision is ScreenDecision.FollowVerified)
  }

  @Test
  fun `closed gate VERIFY_SUBSCRIPTION ignores Commencer and instagram link and only clicks Verifier`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "www.instagram.com/someone", left = 80, top = 1280, right = 900, bottom = 1380),
        node(3, text = "Commencer · $0.002", left = 45, top = 1750, right = 1035, bottom = 1860),
        node(4, text = "Vérifier mon abonnement", left = 45, top = 1920, right = 1035, bottom = 2060),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.VERIFY_SUBSCRIPTION,
      )

    assertTrue(decision is ScreenDecision.TapVerifySubscription)
    assertEquals(4, (decision as ScreenDecision.TapVerifySubscription).node.id)
  }

  @Test
  fun `closed gate START_TASK clicks Commencer, promotes on link, and never clicks Verifier`() {
    val startOnlyNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Le lien apparaît une fois la tâche commencée.", top = 1480, bottom = 1540, clickable = false),
        node(3, text = "Commencer · $0.002", left = 45, top = 1920, right = 1035, bottom = 2060),
        node(4, text = "Vérifier mon abonnement", left = 45, top = 1920, right = 1035, bottom = 2060),
      )
    val startDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = startOnlyNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.START_TASK,
      )
    assertTrue(startDecision is ScreenDecision.TapStartTask)

    val linkNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "www.instagram.com/someone", left = 80, top = 1280, right = 900, bottom = 1380),
        node(3, text = "Vérifier mon abonnement", left = 45, top = 1920, right = 1035, bottom = 2060),
      )
    val promoted =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = linkNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.START_TASK,
      )
    assertTrue(promoted is ScreenDecision.TapProfileLink)

    val verifyOnlyNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Vérifier mon abonnement", left = 45, top = 1920, right = 1035, bottom = 2060),
      )
    val blocked =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = verifyOnlyNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.START_TASK,
      )
    assertTrue(blocked is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `closed gate RETURN_TO_BROWSER blocks normal taps on PR Social and IG while keeping emergency guards`() {
    val prNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "www.instagram.com/someone", left = 80, top = 1280, right = 900, bottom = 1380),
        node(3, text = "Vérifier mon abonnement", left = 45, top = 1920, right = 1035, bottom = 2060),
      )
    val waitingPr =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = prNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.RETURN_TO_BROWSER,
      )
    assertTrue(waitingPr is ScreenDecision.WaitingForScreen)

    val igNodes =
      listOf(
        node(1, text = "publications", left = 340, top = 460, right = 540, bottom = 500, clickable = false),
        node(2, text = "followers", left = 600, top = 460, right = 780, bottom = 500, clickable = false),
        node(3, text = "Abonné v", left = 35, top = 610, right = 480, bottom = 700),
      )
    val waitingIg =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_LITE_PACKAGE,
        nodes = igNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.RETURN_TO_BROWSER,
      )
    assertTrue(waitingIg is ScreenDecision.WaitingForScreen)

    val emergencyCancelNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Voulez-vous vraiment annuler cette tâche ?", top = 1200, bottom = 1280, clickable = false),
        node(3, text = "Garder la tâche", left = 60, top = 1800, right = 500, bottom = 1920),
      )
    val emergencyKeep =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = emergencyCancelNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.RETURN_TO_BROWSER,
      )
    assertTrue(emergencyKeep is ScreenDecision.TapKeepTask)

    val fullSpotsNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Toutes les places sont prises", top = 1760, bottom = 1860, clickable = false),
        node(3, text = "Tâche suivante", top = 1940, bottom = 2070),
      )
    val emergencySkip =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = fullSpotsNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.RETURN_TO_BROWSER,
      )
    assertTrue(emergencySkip is ScreenDecision.TapNextTaskImmediate)
  }

  @Test
  fun `closed gate SELECT_TASK ignores fading post-verify modal and promotes if next modal opened`() {
    val fadingPostVerifyNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "En vérification", top = 1320, bottom = 1390, clickable = false),
        node(3, text = "Tâche suivante", top = 1800, bottom = 1930),
      )
    val ignored =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = fadingPostVerifyNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(ignored is ScreenDecision.WaitingForScreen)

    val autoOpenedNextTaskNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "@next_auto_user", top = 980, bottom = 1040, clickable = false),
        node(3, text = "Commencer · $0.0028", top = 1950, bottom = 2080),
      )
    val promoted =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = autoOpenedNextTaskNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(promoted is ScreenDecision.TapStartTask)
  }

  @Test
  fun `selects Continuer button on Tache en cours Instagram banner before lower task rows`() {
    val activeBannerNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Tâche en cours", left = 190, top = 330, right = 600, bottom = 385, clickable = false),
        node(3, text = "Abonnement sur Instagram · @d...", left = 190, top = 395, right = 700, bottom = 440, clickable = false),
        node(4, text = "Continuer", left = 720, top = 335, right = 990, bottom = 435),
        node(5, text = "Abonnement sur Instagram", top = 1280, bottom = 1360),
      )

    val selectStageDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = activeBannerNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(selectStageDecision is ScreenDecision.TapResumeActiveTask)
    assertEquals(4, (selectStageDecision as ScreenDecision.TapResumeActiveTask).node.id)

    val unsyncedDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = activeBannerNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(unsyncedDecision is ScreenDecision.TapResumeActiveTask)

    val tiktokActiveNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Tâche en cours", left = 190, top = 330, right = 600, bottom = 385, clickable = false),
        node(3, text = "Abonnement sur TikTok · @other", left = 190, top = 395, right = 700, bottom = 440, clickable = false),
        node(4, text = "Continuer", left = 720, top = 335, right = 990, bottom = 435),
        node(5, text = "Abonnement sur Instagram", top = 1280, bottom = 1360),
      )
    val skipTiktokBanner =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = tiktokActiveNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(skipTiktokBanner is ScreenDecision.TapSubscriptionTask)
    assertEquals(5, (skipTiktokBanner as ScreenDecision.TapSubscriptionTask).node.id)
  }

  @Test
  fun `hasNonInstagramTaskModal ignores dimmed background rows and handles when header says Abonnement sur Instagram`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur TikTok", left = 180, top = 1520, right = 700, bottom = 1580, clickable = false),
        node(3, text = "Abonnement sur Instagram", left = 180, top = 860, right = 750, bottom = 930, clickable = false),
        node(4, text = "@tiktok_fan_account", left = 180, top = 940, right = 650, bottom = 990, clickable = false),
        node(5, text = "×", left = 920, top = 850, right = 1020, bottom = 940),
        node(6, text = "Commencer · $0.002", left = 45, top = 1940, right = 1035, bottom = 2080),
      )

    assertEquals(null, NodeCalibrator.hasNonInstagramTaskModal(nodes, h, w))
    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.START_TASK,
      )
    assertTrue(decision is ScreenDecision.TapStartTask)
  }

  @Test
  fun `SELECT_TASK waits instead of reloading when url bar is missing during transient WebView frame`() {
    val transientNodes =
      listOf(
        node(1, text = "Tâches", left = 150, top = 280, right = 420, bottom = 340, clickable = false),
      )
    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = transientNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `findBrowserInRecents ignores sliver card at left edge and selects centered Brave card`() {
    val recentsNodes =
      listOf(
        node(1, text = "Brave", left = -40, top = 380, right = 90, bottom = 440, clickable = false),
        node(2, text = "Brave", left = 320, top = 380, right = 760, bottom = 440, clickable = false),
      )
    val card =
      NodeCalibrator.findBrowserInRecents(
        nodes = recentsNodes,
        preferredBrowserPackage = AutomationConfig.BRAVE_PACKAGE,
        screenWidth = w,
        screenHeight = h,
      )
    assertTrue(card != null)
    assertEquals(2, card?.node?.id)
    assertTrue((card?.tapX ?: 0) in 300..800)
  }

  @Test
  fun `VERIFY_SUBSCRIPTION waits when Verifier mon abonnement button is grey or disabled`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        UiNodeSnapshot(
          id = 2,
          parentId = null,
          viewIdResourceName = null,
          className = "android.widget.Button",
          text = "Vérifier mon abonnement",
          contentDescription = null,
          bounds = NodeBounds(45, 1840, 1035, 1980),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = false,
          depth = 4,
        ),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.VERIFY_SUBSCRIPTION,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
    assertTrue((decision as ScreenDecision.WaitingForScreen).reason.contains("gris"))
  }

  @Test
  fun `findPrimaryActionButton never promotes container wrapping Verifier and Annuler la tache`() {
    val wrapper =
      UiNodeSnapshot(
        id = 10,
        parentId = null,
        viewIdResourceName = null,
        className = "android.view.View",
        text = "Vérifier mon abonnement Annuler la tâche",
        contentDescription = null,
        bounds = NodeBounds(40, 1830, 1040, 2120),
        isClickable = true,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 3,
      )
    val verifyLeaf =
      UiNodeSnapshot(
        id = 11,
        parentId = 10,
        viewIdResourceName = null,
        className = "android.widget.Button",
        text = "Vérifier mon abonnement",
        contentDescription = null,
        bounds = NodeBounds(45, 1840, 1035, 1970),
        isClickable = true,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 4,
      )
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        wrapper,
        verifyLeaf,
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.VERIFY_SUBSCRIPTION,
      )

    assertTrue(decision is ScreenDecision.TapVerifySubscription)
    val tap = decision as ScreenDecision.TapVerifySubscription
    assertEquals(11, tap.node.id)
    assertTrue("Tap Y ${tap.tapY} must stay inside Verifier button (< 1970)", tap.tapY < 1970)
  }

  @Test
  fun `countdown variations like Commencer (2s) and Commencer dans 2 never match Start action`() {
    assertTrue(NodeCalibrator.isStartCountdownLabel(NodeCalibrator.normalize("Commencer (2s)")))
    assertTrue(NodeCalibrator.isStartCountdownLabel(NodeCalibrator.normalize("Commencer dans 2")))
    assertTrue(!NodeCalibrator.isStartActionLabel(NodeCalibrator.normalize("Commencer (2s)")))
    assertTrue(!NodeCalibrator.isStartActionLabel(NodeCalibrator.normalize("Commencer dans 2")))
  }

  @Test
  fun `structural profile link fallback ignores non-link boxes when Step 3 marker exists or Open Profile anchor missing`() {
    val nodesWithoutOpenProfileAnchor =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "$0.002  @joh_nah_308", left = 45, top = 1050, right = 950, bottom = 1170),
        node(3, text = "Confirmez votre abonnement", top = 1500, bottom = 1560, clickable = false),
        node(4, text = "Vérifier mon abonnement", top = 1850, bottom = 1980),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodesWithoutOpenProfileAnchor,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.OPEN_PROFILE_LINK,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `active Instagram banner without Continuer visible never falls through to lower task row`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Tâche en cours", left = 190, top = 510, right = 540, bottom = 560, clickable = false),
        node(3, text = "Abonnement sur Instagram · @s...", left = 190, top = 570, right = 680, bottom = 615, clickable = false),
        node(4, text = "Abonnement sur Instagram", top = 1320, bottom = 1400),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
    assertTrue((decision as ScreenDecision.WaitingForScreen).reason.contains("Tâche en cours"))
  }

  @Test
  fun `promotes Continuer label inside clickable button and ignores clipped row under bottom nav bar`() {
    val btnContainer =
      UiNodeSnapshot(
        id = 10,
        parentId = null,
        viewIdResourceName = null,
        className = "android.widget.Button",
        text = null,
        contentDescription = null,
        bounds = NodeBounds(760, 495, 1020, 625),
        isClickable = true,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 4,
      )
    val labelLeaf =
      UiNodeSnapshot(
        id = 11,
        parentId = 10,
        viewIdResourceName = null,
        className = "android.widget.TextView",
        text = "Continuer",
        contentDescription = null,
        bounds = NodeBounds(790, 535, 990, 585),
        isClickable = false,
        isVisibleToUser = true,
        isEnabled = true,
        depth = 5,
      )
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Tâche en cours", left = 190, top = 510, right = 540, bottom = 560, clickable = false),
        node(3, text = "Abonnement sur Instagram · @s...", left = 190, top = 570, right = 680, bottom = 615, clickable = false),
        btnContainer,
        labelLeaf,
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.TapResumeActiveTask)
    val resume = decision as ScreenDecision.TapResumeActiveTask
    assertEquals(10, resume.node.id)
    assertEquals(890, resume.tapX)
    assertEquals(560, resume.tapY)

    val bottomOccludedListNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 1970, bottom = 2060),
        node(3, text = "Accueil", left = 40, top = 1980, right = 220, bottom = 2110),
        node(4, text = "Mes tâches", left = 440, top = 1980, right = 640, bottom = 2110),
      )
    val blockedBottomDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = bottomOccludedListNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.SELECT_TASK,
      )
    assertTrue(blockedBottomDecision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `calibration cache resets automatically when screen geometry changes`() {
    com.example.automation.CalibrationCache.clear()
    com.example.automation.CalibrationCache.recordStart(540, 2000, screenWidth = 1080, screenHeight = 2400)
    assertEquals(540 to 2000, com.example.automation.CalibrationCache.startButton)
    com.example.automation.CalibrationCache.ensureScreenSize(1600, 2560)
    assertEquals(null, com.example.automation.CalibrationCache.startButton)
  }

  @Test
  fun `supports Android 7_1 API 25 compatibility mode and 720x1280 layout`() {
    assertTrue(AutomationConfig.isAndroid71OrHigher(25))
    assertTrue(!AutomationConfig.isOcrSupportedOnDevice(25))
    assertTrue(!AutomationConfig.isOverlayPermissionSupported(25))
    val summary = AutomationConfig.androidCompatibilitySummary(25, "7.1")
    assertTrue(summary.contains("7.1–10"))

    val smallW = 720
    val smallH = 1280
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.android.chrome:id/url_bar", left = 40, top = 70, right = 680, bottom = 130),
        node(2, text = "Tâche en cours", left = 110, top = 260, right = 380, bottom = 300, clickable = false),
        node(3, text = "Abonnement sur Instagram · @nougat71", left = 110, top = 305, right = 490, bottom = 340, clickable = false),
        node(4, text = "Continuer", left = 500, top = 265, right = 680, bottom = 335),
      )
    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.CHROME_PACKAGE,
        nodes = nodes,
        screenWidth = smallW,
        screenHeight = smallH,
        hasFollowedCurrentTask = false,
      )
    assertTrue(decision is ScreenDecision.TapResumeActiveTask)
    assertEquals(4, (decision as ScreenDecision.TapResumeActiveTask).node.id)
  }

  @Test
  fun `detects Un peu trop vite with Reverifier button as TapVerifySubscription with isTooFastRetry`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", top = 110, bottom = 200),
        node(2, text = "Abonnement sur Instagram", top = 510, bottom = 570, clickable = false),
        node(3, text = "@grachev_77", top = 580, bottom = 630, clickable = false),
        node(4, text = "www.instagram.com...", left = 80, top = 1120, right = 900, bottom = 1220),
        node(5, text = "Un peu trop vite", top = 1520, bottom = 1580, clickable = false),
        node(6, text = "Veuillez patienter quelques secondes, puis vérifiez de nouveau.", top = 1590, bottom = 1690, clickable = false),
        node(7, text = "Revérifier", left = 45, top = 1830, right = 1035, bottom = 1970),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = true,
        expectedStage = TaskEventStage.VERIFY_SUBSCRIPTION,
      )

    assertTrue(decision is ScreenDecision.TapVerifySubscription)
    val verify = decision as ScreenDecision.TapVerifySubscription
    assertEquals(7, verify.node.id)
    assertTrue(verify.isTooFastRetry)
  }

  @Test
  fun `stats row following label never causes false FollowVerified before Follow button`() {
    val nodes =
      listOf(
        node(1, text = "12 posts", left = 300, top = 430, right = 480, bottom = 490, clickable = false),
        node(2, text = "540 followers", left = 520, top = 430, right = 730, bottom = 490, clickable = false),
        node(3, text = "following", left = 770, top = 465, right = 990, bottom = 505, clickable = false),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )

    assertTrue(decision is ScreenDecision.WaitingForScreen)
  }

  @Test
  fun `detects profile structure, expected handle, and prevents OCR truncated suivi(e) stats false FollowVerified`() {
    val loadingNodes =
      listOf(
        node(1, text = "Accueil", left = 40, top = 2100, right = 240, bottom = 2200),
        node(2, text = "Explorer", left = 280, top = 2100, right = 480, bottom = 2200),
      )
    assertTrue(!NodeCalibrator.hasInstagramProfileStructure(loadingNodes, h))
    assertEquals(null, NodeCalibrator.detectVisibleInstagramHandle(loadingNodes, w, h))

    val profileNodes =
      listOf(
        node(1, text = "@grachev_77", left = 140, top = 160, right = 480, bottom = 220, clickable = false),
        node(2, text = "15 publications", left = 320, top = 460, right = 540, bottom = 505, clickable = false),
        node(3, text = "420 abonnés", left = 560, top = 460, right = 740, bottom = 505, clickable = false),
        UiNodeSnapshot(
          id = 4,
          parentId = null,
          viewIdResourceName = null,
          className = "ocr.Line",
          text = "suivi(e)",
          contentDescription = null,
          bounds = NodeBounds(780, 465, 960, 505),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        ),
        node(5, text = "Suivre", left = 45, top = 640, right = 490, bottom = 730),
        node(6, text = "Envoyer un message", left = 510, top = 640, right = 950, bottom = 730),
      )
    assertTrue(NodeCalibrator.hasInstagramProfileStructure(profileNodes, h))
    assertTrue(NodeCalibrator.containsExpectedInstagramHandle(profileNodes, "@grachev_77", h))
    assertEquals("grachev_77", NodeCalibrator.detectVisibleInstagramHandle(profileNodes, w, h))

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = profileNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(5, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `ignores Retour icon, excludes user COMPTE handle, handles 1 abonne stat, and opens Leave Brave prompt`() {
    val igWithBackButton =
      listOf(
        node(1, text = null, desc = "Retour", left = 20, top = 110, right = 130, bottom = 210),
        node(2, text = "grachev_77", left = 160, top = 130, right = 520, bottom = 195, clickable = false),
        node(3, text = "1 publication", left = 320, top = 460, right = 520, bottom = 505, clickable = false),
        node(4, text = "1 abonné", left = 560, top = 460, right = 730, bottom = 505, clickable = false),
        node(5, text = "1 abonnement", left = 770, top = 460, right = 970, bottom = 505, clickable = false),
      )
    assertEquals("grachev_77", NodeCalibrator.detectVisibleInstagramHandle(igWithBackButton, w, h))
    val igDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = igWithBackButton,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(igDecision is ScreenDecision.WaitingForScreen)

    val prSocialModalWithCompte =
      listOf(
        node(1, text = "En cours @grachev_77", left = 330, top = 670, right = 680, bottom = 730, clickable = false),
        node(2, text = "COMPTE", left = 360, top = 840, right = 540, bottom = 885, clickable = false),
        node(3, text = "@joh_nah_308", left = 360, top = 920, right = 680, bottom = 975, clickable = false),
      )
    assertEquals("@grachev_77", NodeCalibrator.extractTargetHandle(prSocialModalWithCompte, h))

    val promptOverModalNodes =
      listOf(
        node(1, text = "Confirmez votre abonnement", top = 1300, bottom = 1360, clickable = false),
        node(2, text = "Vérifier mon abonnement", top = 1850, bottom = 1980),
        node(3, text = "Quitter Brave pour ouvrir dans Instagram ?", top = 1050, bottom = 1140, clickable = false),
        node(4, text = "Ouvrir", left = 540, top = 1240, right = 920, bottom = 1320),
      )
    val promptDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = promptOverModalNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(promptDecision is ScreenDecision.TapOpenInInstagramPrompt)
  }

  @Test
  fun `ignores status bar LTE, strips trailing ellipsis on handle, and avoids bio Demande or Suivi false FollowVerified`() {
    val nodes =
      listOf(
        node(1, text = "15:52", left = 40, top = 30, right = 140, bottom = 75, clickable = false),
        node(2, text = "LTE", left = 800, top = 30, right = 880, bottom = 75, clickable = false),
        node(3, text = "kellymartins2...", left = 135, top = 165, right = 540, bottom = 225, clickable = false),
        node(4, text = "0 publications", left = 320, top = 460, right = 520, bottom = 505, clickable = false),
        node(5, text = "32.2 k followers", left = 560, top = 460, right = 740, bottom = 505, clickable = false),
        node(6, text = "809 suivi(e)s", left = 780, top = 460, right = 970, bottom = 505, clickable = false),
        node(7, text = "S'abonner", left = 45, top = 740, right = 480, bottom = 830),
        node(8, text = "Envoyer un message", left = 500, top = 740, right = 940, bottom = 830),
        node(9, text = "Demande", left = 45, top = 890, right = 300, bottom = 940, clickable = false),
        node(10, text = "Suivi", left = 45, top = 950, right = 260, bottom = 1000, clickable = false),
      )

    assertEquals("kellymartins2", NodeCalibrator.detectVisibleInstagramHandle(nodes, w, h))
    assertTrue(NodeCalibrator.containsExpectedInstagramHandle(nodes, "kellymartins2_official", h))

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(7, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `browser IG profile with bio Commencer is not confused with PR Social modal`() {
    val nodes =
      listOf(
        node(1, text = "instagram.com/target_user", viewId = "com.brave.browser:id/url_bar", left = 60, top = 90, right = 900, bottom = 170),
        node(2, text = "Commencer", left = 45, top = 1100, right = 400, bottom = 1180, clickable = false),
        node(3, text = "10 publications", left = 320, top = 460, right = 520, bottom = 505, clickable = false),
        node(4, text = "200 followers", left = 560, top = 460, right = 740, bottom = 505, clickable = false),
        node(5, text = "Suivre", left = 45, top = 740, right = 480, bottom = 830),
        node(6, text = "Envoyer un message", left = 500, top = 740, right = 940, bottom = 830),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(decision is ScreenDecision.TapFollowButton)
    assertEquals(5, (decision as ScreenDecision.TapFollowButton).node.id)
  }

  @Test
  fun `detects unfollow confirmation modal and clicks Annuler safely`() {
    val nodes =
      listOf(
        node(1, text = "Se désabonner de @target_user ?", left = 120, top = 960, right = 960, bottom = 1040, clickable = false),
        node(2, text = "Se désabonner", left = 120, top = 1140, right = 960, bottom = 1240),
        node(3, text = "Annuler", left = 120, top = 1280, right = 960, bottom = 1380),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.FOLLOW_PROFILE,
      )
    assertTrue(decision is ScreenDecision.TapCancelUnfollowModal)
    assertEquals(3, (decision as ScreenDecision.TapCancelUnfollowModal).node.id)
  }

  @Test
  fun `detects unavailable Instagram profile and OEM chooser Cette fois seulement`() {
    val unavailableNodes =
      listOf(
        node(1, text = "Cette page n'est malheureusement pas disponible.", left = 80, top = 600, right = 1000, bottom = 720, clickable = false),
        node(2, text = "Le lien que vous avez suivi est peut-être rompu.", left = 80, top = 740, right = 1000, bottom = 860, clickable = false),
      )
    val unavailableDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.INSTAGRAM_PACKAGE,
        nodes = unavailableNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.FOLLOW_PROFILE,
      )
    assertTrue(unavailableDecision is ScreenDecision.InstagramProfileUnavailable)

    val oemChooserNodes =
      listOf(
        node(1, text = "Ouvrir avec Instagram", left = 120, top = 1400, right = 960, bottom = 1480, clickable = false),
        node(2, text = "Cette fois seulement", left = 120, top = 1850, right = 520, bottom = 1960),
        node(3, text = "Toujours", left = 560, top = 1850, right = 960, bottom = 1960),
      )
    val oemDecision =
      NodeCalibrator.analyzeScreen(
        packageName = "com.samsung.android.intentresolver",
        nodes = oemChooserNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        expectedStage = TaskEventStage.OPEN_PROFILE_LINK,
      )
    assertTrue(oemDecision is ScreenDecision.TapOpenInInstagramPrompt)
    assertEquals(2, (oemDecision as ScreenDecision.TapOpenInInstagramPrompt).node.id)
  }

  @Test
  fun `extractOwnCompteHandle excludes own account even when COMPTE label scrolled off`() {
    val fullModal =
      listOf(
        node(1, text = "COMPTE", left = 360, top = 840, right = 540, bottom = 885, clickable = false),
        node(2, text = "@joh_nah_308", left = 360, top = 920, right = 680, bottom = 975, clickable = false),
      )
    val ownHandle = NodeCalibrator.extractOwnCompteHandle(fullModal, h)
    assertEquals("@joh_nah_308", ownHandle)

    val scrolledModal =
      listOf(
        node(1, text = "@joh_nah_308", left = 360, top = 420, right = 680, bottom = 475, clickable = false),
        node(2, text = "instagram.com/real_target_user", left = 120, top = 950, right = 880, bottom = 1030),
      )
    assertEquals(
      "@real_target_user",
      NodeCalibrator.extractTargetHandle(scrolledModal, h, knownOwnCompteHandle = ownHandle),
    )
  }

  @Test
  fun `confirm cancel modal finds Confirmer or Annuler la tache without picking Garder la tache`() {
    val nodes =
      listOf(
        node(1, text = "Voulez-vous vraiment annuler cette tâche ?", left = 100, top = 1100, right = 980, bottom = 1200, clickable = false),
        node(2, text = "Garder la tâche", left = 100, top = 1600, right = 980, bottom = 1710),
        node(3, text = "Confirmer l'annulation", left = 100, top = 1750, right = 980, bottom = 1860),
      )

    val confirmBtn = NodeCalibrator.findConfirmCancelTaskButton(nodes, w, h)
    assertTrue(confirmBtn != null)
    assertEquals(3, confirmBtn!!.id)
  }

  @Test
  fun `dismisses browser restore pages and notification prompts when not in PR Social modal`() {
    val restoreNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", left = 60, top = 90, right = 900, bottom = 170),
        node(2, text = "Restaurer les pages ?", left = 80, top = 1900, right = 650, bottom = 1980, clickable = false),
        node(3, text = "Fermer", left = 720, top = 1900, right = 980, bottom = 1980),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = restoreNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(decision is ScreenDecision.DismissBrowserBanner)
    assertEquals(3, (decision as ScreenDecision.DismissBrowserBanner).node.id)
  }

  @Test
  fun `detects PR Social empty tasks and expired login session cleanly`() {
    val emptyNodes =
      listOf(
        node(1, text = "pr.social/tasks", viewId = "com.brave.browser:id/url_bar", left = 60, top = 90, right = 900, bottom = 170),
        node(2, text = "Aucune tâche disponible pour le moment", left = 120, top = 900, right = 960, bottom = 1000, clickable = false),
      )
    val emptyDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = emptyNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(emptyDecision is ScreenDecision.WaitingForScreen)
    assertTrue((emptyDecision as ScreenDecision.WaitingForScreen).reason.contains("Aucune tâche", ignoreCase = true))

    val expiredNodes =
      listOf(
        node(1, text = "pr.social/login", viewId = "com.brave.browser:id/url_bar", left = 60, top = 90, right = 900, bottom = 170),
        node(2, text = "Connectez-vous à votre compte", left = 120, top = 600, right = 960, bottom = 700, clickable = false),
        node(3, text = "Mot de passe", left = 120, top = 900, right = 960, bottom = 1000, clickable = false),
        node(4, text = "Se connecter", left = 120, top = 1150, right = 960, bottom = 1260),
      )
    val expiredDecision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = expiredNodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
      )
    assertTrue(expiredDecision is ScreenDecision.WaitingForScreen)
    assertTrue((expiredDecision as ScreenDecision.WaitingForScreen).reason.contains("Session pr.social", ignoreCase = true))
  }

  @Test
  fun `detects Resolver dialog via OCR markers even when browser package fallback is passed`() {
    val nodes =
      listOf(
        node(1, text = "Ouvrir avec", left = 120, top = 1220, right = 480, bottom = 1275, clickable = false),
        node(2, text = "Instagram", left = 120, top = 1380, right = 420, bottom = 1480),
        node(3, text = "Instagram Lite", left = 520, top = 1380, right = 880, bottom = 1480),
        node(4, text = "Une seule fois", left = 540, top = 1680, right = 940, bottom = 1760),
      )

    val decision =
      NodeCalibrator.analyzeScreen(
        packageName = AutomationConfig.BRAVE_PACKAGE,
        nodes = nodes,
        screenWidth = w,
        screenHeight = h,
        hasFollowedCurrentTask = false,
        preferInstagramLite = true,
      )

    assertTrue(decision is ScreenDecision.TapOpenInInstagramPrompt)
    assertEquals("Instagram Lite", (decision as ScreenDecision.TapOpenInInstagramPrompt).promptLabel)
  }

  @Test
  fun `selects Abonnement sur Instagram row from Brave screenshot OCR layout`() {
    val nodes =
      listOf(
        node(1, text = "pr.social/tasks", left = 140, top = 180, right = 540, bottom = 230, clickable = false),
        node(2, text = "Tâches", left = 150, top = 330, right = 340, bottom = 390, clickable = false),
        node(3, text = "Instagram", left = 210, top = 505, right = 430, bottom = 555, clickable = false),
        node(4, text = "Type", left = 110, top = 660, right = 210, bottom = 700, clickable = false),
        node(5, text = "Tous", left = 110, top = 710, right = 220, bottom = 755, clickable = false),
        node(6, text = "Abonnement sur Instagram", left = 205, top = 1075, right = 735, bottom = 1125),
        node(7, text = "@capdevilacouture · places : 32,485", left = 205, top = 1140, right = 760, bottom = 1185, clickable = false),
        node(8, text = "$0.002", left = 805, top = 1100, right = 945, bottom = 1155, clickable = false),
        node(9, text = "Abonnement sur Instagram", left = 205, top = 1320, right = 735, bottom = 1370),
        node(10, text = "J'aime sur Instagram", left = 205, top = 1565, right = 680, bottom = 1615),
        node(11, text = "Accueil", left = 60, top = 2110, right = 210, bottom = 2150, clickable = false),
        node(12, text = "Tâches", left = 250, top = 2110, right = 400, bottom = 2150, clickable = false),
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
    assertEquals(6, (decision as ScreenDecision.TapSubscriptionTask).node.id)
  }
}



