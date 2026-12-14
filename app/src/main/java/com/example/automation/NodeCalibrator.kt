package com.example.automation

import kotlin.math.abs

sealed class ScreenDecision {
  data class NavigateToTasksUrl(val urlBarNode: UiNodeSnapshot?) : ScreenDecision()

  data class TapSubscriptionTask(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

  data class TapResumeActiveTask(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

  data class TapStartTask(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val targetHandle: String?,
    val rewardUsd: Double? = null,
  ) : ScreenDecision()

  data class TapProfileLink(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val targetHandle: String?,
    val rewardUsd: Double? = null,
  ) : ScreenDecision()

  data class TapOpenInInstagramPrompt(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val promptLabel: String,
  ) : ScreenDecision()

  data class TapFollowButton(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val confidence: Int,
  ) : ScreenDecision()

  data class FollowVerified(val matchedLabel: String) : ScreenDecision()

  data class TapRecentsBrowserCard(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val browserName: String,
  ) : ScreenDecision()

  data class TapVerifySubscription(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val isTooFastRetry: Boolean = false,
  ) : ScreenDecision()

  data class WaitAndTapNextTask(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val isConfirmedVerification: Boolean = true,
  ) : ScreenDecision()

  data class TapNextTaskImmediate(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

  data class TapKeepTask(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

  data class DismissWrongTaskModal(
    val node: UiNodeSnapshot?,
    val tapX: Int,
    val tapY: Int,
    val detectedLabel: String,
  ) : ScreenDecision()

  data class TapCancelUnfollowModal(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

  data class DismissInstagramPopup(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val label: String,
  ) : ScreenDecision()

  data class DismissBrowserBanner(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
    val label: String,
  ) : ScreenDecision()

  data class InstagramProfileUnavailable(val reason: String) : ScreenDecision()

  data class AlertInstagramBlockedOrLogin(val reason: String) : ScreenDecision()

  data class WaitingForScreen(val reason: String) : ScreenDecision()
}

object NodeCalibrator {

  fun normalize(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return raw
      .replace('\u00A0', ' ')
      .replace('\u202F', ' ')
      .replace("\u200B", "")
      .replace(Regex("\\s+"), " ")
      .trim()
      .lowercase()
  }

  private fun UiNodeSnapshot.normalizedText(): String = normalize(text)

  private fun UiNodeSnapshot.normalizedDesc(): String = normalize(contentDescription)

  private fun UiNodeSnapshot.normalizedLabel(): String {
    val t = normalizedText()
    val d = normalizedDesc()
    return when {
      t.isNotEmpty() && d.isNotEmpty() && t != d -> "$t $d"
      t.isNotEmpty() -> t
      else -> d
    }
  }

  fun analyzeScreen(
    packageName: String,
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
    preferInstagramLite: Boolean = false,
    expectedStage: TaskEventStage? = null,
    knownOwnCompteHandle: String? = null,
  ): ScreenDecision {
    val visibleNodes =
      nodes.filter {
        it.isVisibleToUser &&
          it.bounds.isValid() &&
          it.bounds.right > 0 &&
          it.bounds.bottom > 0 &&
          it.bounds.left < screenWidth &&
          it.bounds.top < screenHeight
      }

    val primaryDecision =
      if (visibleNodes.isEmpty()) {
        ScreenDecision.WaitingForScreen("Fenêtre vide, attente du rendu…")
      } else {
        analyzeScreenNodes(
          packageName = packageName,
          visibleNodes = visibleNodes,
          screenWidth = screenWidth,
          screenHeight = screenHeight,
          hasFollowedCurrentTask = hasFollowedCurrentTask,
          preferInstagramLite = preferInstagramLite,
          expectedStage = expectedStage,
          knownOwnCompteHandle = knownOwnCompteHandle,
        )
      }

    val isBrowserPackage = packageName in AutomationConfig.SUPPORTED_BROWSER_PACKAGES
    if (
      isBrowserPackage &&
        (primaryDecision is ScreenDecision.WaitingForScreen ||
          primaryDecision is ScreenDecision.NavigateToTasksUrl)
    ) {
      val inViewportNodes =
        nodes.filter {
          it.bounds.isValid() &&
            it.bounds.width >= 4 &&
            it.bounds.height >= 4 &&
            it.bounds.right > 4 &&
            it.bounds.bottom > 4 &&
            it.bounds.left < screenWidth - 4 &&
            it.bounds.top < screenHeight - 4
        }
      if (inViewportNodes.size > visibleNodes.size) {
        val fallbackDecision =
          analyzeScreenNodes(
            packageName = packageName,
            visibleNodes = inViewportNodes,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            hasFollowedCurrentTask = hasFollowedCurrentTask,
            preferInstagramLite = preferInstagramLite,
            expectedStage = expectedStage,
            knownOwnCompteHandle = knownOwnCompteHandle,
          )
        if (
          fallbackDecision !is ScreenDecision.WaitingForScreen ||
            (primaryDecision is ScreenDecision.WaitingForScreen &&
              fallbackDecision.reason != primaryDecision.reason)
        ) {
          return fallbackDecision
        }
      }
    }

    return primaryDecision
  }

  private fun analyzeScreenNodes(
    packageName: String,
    visibleNodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
    preferInstagramLite: Boolean = false,
    expectedStage: TaskEventStage? = null,
    knownOwnCompteHandle: String? = null,
  ): ScreenDecision {
    val isInstagramApp = packageName in AutomationConfig.INSTAGRAM_PACKAGES
    val hasExplicitPrSocialDom =
      visibleNodes.any {
        val l = it.normalizedLabel()
        l.contains("pr.social") ||
          l.contains(".social/tasks") ||
          l.contains("abonnement sur instagram") ||
          l.contains("vérifier mon abonnement") ||
          l.contains("verifier mon abonnement") ||
          l.contains("confirmez votre abonnement") ||
          l.contains("annuler la tâche") ||
          l.contains("annuler la tache") ||
          l.contains("le lien apparaît une fois") ||
          l.contains("le lien apparait une fois") ||
          l.contains("tâche en cours") ||
          l.contains("tache en cours")
      }
    val hasInstagramUrlBar =
      packageName in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
        visibleNodes.any {
          val t = it.normalizedText()
          val id = it.viewIdResourceName.orEmpty()
          val isUrlField =
            id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")
          val isTopOrBottomBar =
            it.bounds.top < (screenHeight * 0.20f).toInt() ||
              it.bounds.bottom > (screenHeight * 0.84f).toInt()
          (isUrlField || isTopOrBottomBar) && (t.contains("instagram.com") || t.contains("ig.me"))
        }

    val hasPrModal =
      if (isInstagramApp || (hasInstagramUrlBar && !hasExplicitPrSocialDom)) false
      else hasPrSocialModalMarkers(visibleNodes)

    val inInstagramBrowserTab =
      packageName in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
        !hasPrModal &&
        hasInstagramUrlBar

    val hasPublications =
      visibleNodes.any {
        val l = it.normalizedLabel()
        l == "publications" || l.endsWith("publications") || l == "posts" || l.endsWith(" posts")
      }
    val hasFollowersOrFollowing =
      visibleNodes.any {
        val l = it.normalizedLabel()
        l == "followers" ||
          l.endsWith("followers") ||
          l == "suivi(e)s" ||
          l.endsWith("suivi(e)s") ||
          l == "abonnés" ||
          l.endsWith("abonnés") ||
          l == "abonnes" ||
          l.endsWith("abonnes") ||
          l == "abonnements" ||
          l.endsWith("abonnements") ||
          l.endsWith(" following")
      }
    val hasProfileActions =
      visibleNodes.any {
        val l = it.normalizedLabel()
        l == "contacter" ||
          l == "envoyer un message" ||
          l.contains("suggestions pour vous") ||
          l.contains("comptes à découvrir") ||
          l.contains("comptes a decouvrir")
      }
    val hasHeaderFollowOrFollowed =
      visibleNodes.any {
        val t = it.normalizedText()
        val d = it.normalizedDesc()
        val isFollowOrFollowed =
          t == "suivre" ||
            t == "follow" ||
            t == "s'abonner" ||
            t == "s’abonner" ||
            d == "suivre" ||
            d == "follow" ||
            d == "s'abonner" ||
            d == "s’abonner" ||
            isFollowedButtonLabel(t) ||
            isFollowedButtonLabel(d)
        isFollowOrFollowed &&
          it.bounds.top in (screenHeight * 0.22f).toInt()..(screenHeight * 0.72f).toInt()
      }

    val looksLikeInstagramProfile =
      isInstagramApp ||
        (!hasPrModal &&
          ((hasPublications && hasFollowersOrFollowing) ||
            (inInstagramBrowserTab &&
              (hasPublications || hasFollowersOrFollowing || hasProfileActions || hasHeaderFollowOrFollowed))))

    val allowInstagramProfileAnalysis =
      expectedStage == null ||
        expectedStage == TaskEventStage.OPEN_PROFILE_LINK ||
        expectedStage == TaskEventStage.FOLLOW_PROFILE

    if (expectedStage == null ||
      expectedStage == TaskEventStage.OPEN_PROFILE_LINK ||
      expectedStage == TaskEventStage.FOLLOW_PROFILE
    ) {
      findOpenInInstagramPrompt(
        packageName = packageName,
        nodes = visibleNodes,
        hasFollowedCurrentTask = hasFollowedCurrentTask,
        preferInstagramLite = preferInstagramLite,
        screenHeight = screenHeight,
      )?.let {
        return it
      }
    }

    if (allowInstagramProfileAnalysis && looksLikeInstagramProfile) {
      return analyzeInstagramProfile(visibleNodes, screenWidth, screenHeight)
    }

    if (expectedStage == TaskEventStage.FOLLOW_PROFILE) {
      detectInstagramUnfollowCancelModal(visibleNodes, screenHeight)?.let { return it }
      detectDismissableInstagramPopup(visibleNodes, screenHeight)?.let { return it }
      detectUnavailableInstagramProfile(visibleNodes)?.let { reason ->
        return ScreenDecision.InstagramProfileUnavailable(reason)
      }
      detectInstagramAlert(visibleNodes)?.let { alertReason ->
        return ScreenDecision.AlertInstagramBlockedOrLogin(alertReason)
      }
      return ScreenDecision.WaitingForScreen("Chargement du profil Instagram…")
    }

    val isBrowser =
      packageName in AutomationConfig.SUPPORTED_BROWSER_PACKAGES ||
        visibleNodes.any { it.viewIdResourceName?.contains("url_bar") == true }

    if (isBrowser) {
      return analyzeBrowserScreen(
        nodes = visibleNodes,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        hasFollowedCurrentTask = hasFollowedCurrentTask,
        expectedStage = expectedStage,
        knownOwnCompteHandle = knownOwnCompteHandle,
      )
    }

    return ScreenDecision.WaitingForScreen("En attente du navigateur ou d'Instagram ($packageName)…")
  }

  private val nonInstagramPlatformKeywords =
    listOf(
      "tiktok",
      "tik tok",
      "youtube",
      "telegram",
      "facebook",
      "twitter",
      "x.com",
      "threads",
      "snapchat",
      "twitch",
      "discord",
      "linkedin",
      "reddit",
      "pinterest",
      "spotify",
      "kick",
    )

  private val nonFollowTaskKeywords =
    listOf(
      "j'aime sur",
      "j’aime sur",
      "aimer sur",
      "liker ",
      "commentaire sur",
      "commenter ",
      "partage sur",
      "partager ",
      "repost sur",
      "vues sur",
      "regarder ",
    )

  private val inlineAtHandleRemovalRegex = Regex("""@[a-z0-9._]+""")

  fun containsNonInstagramTaskKeyword(normalized: String): Boolean {
    if (normalized.isEmpty()) return false
    val withoutHandles = normalized.replace(inlineAtHandleRemovalRegex, " ")
    if (nonInstagramPlatformKeywords.any { withoutHandles.contains(it) }) return true
    if (nonFollowTaskKeywords.any { withoutHandles.contains(it) }) return true
    val subPrefix = "abonnement sur "
    val idx = withoutHandles.indexOf(subPrefix)
    if (idx >= 0) {
      val after = withoutHandles.substring(idx + subPrefix.length).trim()
      if (after.isNotEmpty() && !after.startsWith("instagram")) {
        return true
      }
    }
    return false
  }

  fun hasNonInstagramTaskModal(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int = 2400,
    screenWidth: Int = 1080,
  ): String? {
    if (!hasPrSocialModalMarkers(nodes)) return null
    val headerMinTop = (screenHeight * 0.24f).toInt()
    val headerMaxTop = (screenHeight * 0.52f).toInt()
    val modalInstagramHeaderPresent =
      nodes.any { node ->
        val l = node.normalizedLabel()
        node.bounds.top in headerMinTop..headerMaxTop &&
          node.bounds.left < (screenWidth * 0.72f).toInt() &&
          (l == "abonnement sur instagram" || l.startsWith("abonnement sur instagram "))
      }
    if (modalInstagramHeaderPresent) return null

    // Only inspect modal-header-band text nodes (never @handles or dimmed list rows outside modal header)
    val modalHeaderMatch =
      nodes.firstOrNull { node ->
        val l = node.normalizedLabel()
        node.bounds.top in headerMinTop..headerMaxTop &&
          !l.startsWith("@") &&
          !l.contains("pr.social") &&
          !l.contains("autres réseaux") &&
          !l.contains("autres reseaux") &&
          containsNonInstagramTaskKeyword(l) &&
          (l.contains("abonnement sur") ||
            l.contains("sur instagram") ||
            nonInstagramPlatformKeywords.any { l.contains(it) } ||
            nonFollowTaskKeywords.any { l.contains(it) })
      }
    if (modalHeaderMatch != null) {
      return modalHeaderMatch.text?.trim()?.take(40) ?: "Tâche non-Instagram"
    }
    val modalLinkWrong =
      nodes.any { node ->
        val l = node.normalizedLabel()
        node.bounds.top in (screenHeight * 0.34f).toInt()..(screenHeight * 0.76f).toInt() &&
          (l.contains("tiktok.com") || l.contains("youtube.com") || l.contains("youtu.be"))
      }
    if (modalLinkWrong) {
      return "Lien non-Instagram"
    }
    return null
  }

  fun isVerifyActionLabel(normalized: String): Boolean {
    if (normalized.isEmpty()) return false
    return normalized.contains("vérifier mon abonnement") ||
      normalized.contains("verifier mon abonnement") ||
      normalized == "revérifier" ||
      normalized == "reverifier" ||
      normalized.startsWith("revérifier ") ||
      normalized.startsWith("reverifier ") ||
      normalized.contains("verify again") ||
      normalized.contains("vérifier de nouveau") ||
      normalized.contains("verifier de nouveau")
  }

  fun hasTooFastWarningMarkers(nodes: List<UiNodeSnapshot>): Boolean {
    return nodes.any {
      val l = it.normalizedLabel()
      l.contains("un peu trop vite") ||
        l.contains("trop vite") ||
        l.contains("veuillez patienter quelques secondes") ||
        l.contains("puis vérifiez de nouveau") ||
        l.contains("puis verifiez de nouveau") ||
        l.contains("a little too fast") ||
        l.contains("please wait a few seconds") ||
        l == "revérifier" ||
        l == "reverifier"
    }
  }

  fun hasPrSocialModalMarkers(nodes: List<UiNodeSnapshot>): Boolean {
    return nodes.any {
      val l = it.normalizedLabel()
      l.contains("confirmez votre abonnement") ||
        l.contains("vérifier mon abonnement") ||
        l.contains("verifier mon abonnement") ||
        l == "revérifier" ||
        l == "reverifier" ||
        l.contains("un peu trop vite") ||
        l.contains("annuler la tâche") ||
        l.contains("annuler la tache") ||
        l.contains("garder la tâche") ||
        l.contains("garder la tache") ||
        l.contains("le lien ne fonctionne pas") ||
        l.contains("tâche suivante") ||
        l.contains("tache suivante") ||
        l.contains("toutes les places sont prises") ||
        l.contains("le lien apparaît une fois") ||
        l.contains("le lien apparait une fois") ||
        l.contains("places restantes") ||
        l.contains("en vérification") ||
        l.contains("en verification") ||
        isStartCountdownLabel(l) ||
        isStartActionLabel(l)
    }
  }

  fun hasCancelConfirmationMarkers(nodes: List<UiNodeSnapshot>): Boolean {
    return nodes.any {
      val l = it.normalizedLabel()
      l.contains("garder la tâche") ||
        l.contains("garder la tache") ||
        l.contains("voulez-vous vraiment annuler") ||
        l.contains("annuler cette tâche") ||
        l.contains("annuler cette tache") ||
        l.contains("keep task")
    }
  }

  fun hasActiveStep4Markers(nodes: List<UiNodeSnapshot>): Boolean {
    return nodes.any {
      val l = it.normalizedLabel()
      l.contains("annuler la tâche") ||
        l.contains("annuler la tache") ||
        l.contains("le lien ne fonctionne pas") ||
        l == "en cours"
    }
  }

  fun hasTaskFailedOrUnavailableMarkers(nodes: List<UiNodeSnapshot>): Boolean {
    return nodes.any {
      val l = it.normalizedLabel()
      l.contains("toutes les places sont prises") ||
        l.contains("quelqu'un vient de prendre la dernière place") ||
        l.contains("quelqu’un vient de prendre la dernière place") ||
        l.contains("plus de places") ||
        l.contains("no spots left") ||
        l.contains("vérification échouée") ||
        l.contains("verification echouee") ||
        l.contains("vérification a échoué") ||
        l.contains("verification a echoue") ||
        l.contains("échec de la vérification") ||
        l.contains("echec de la verification") ||
        l.contains("verification failed") ||
        l.contains("abonnement non trouvé") ||
        l.contains("abonnement non trouve") ||
        l.contains("abonnement introuvable") ||
        l.contains("abonnement non détecté") ||
        l.contains("abonnement non detecte") ||
        l.contains("vous n'êtes pas abonné") ||
        l.contains("vous n’êtes pas abonné") ||
        l.contains("vous n'etes pas abonne") ||
        l.contains("impossible de vérifier") ||
        l.contains("impossible de verifier") ||
        l.contains("tâche expirée") ||
        l.contains("tache expiree") ||
        l.contains("tâche annulée") ||
        l.contains("tache annulee") ||
        l.contains("task expired")
    }
  }

  fun hasVerificationSubmittedMarkers(nodes: List<UiNodeSnapshot>): Boolean {
    if (hasTaskFailedOrUnavailableMarkers(nodes)) return false
    return nodes.any {
      val l = it.normalizedLabel()
      l.contains("en vérification") ||
        l.contains("en verification") ||
        l.contains("la vérification prend généralement") ||
        l.contains("la verification prend generalement") ||
        l.contains("vérification en cours") ||
        l.contains("verification en cours") ||
        l.contains("vérification démarrée") ||
        l.contains("verification demarree") ||
        l.contains("vérification soumise") ||
        l.contains("verification soumise") ||
        l.contains("vérification réussie") ||
        l.contains("verification reussie") ||
        l.contains("vérification terminée") ||
        l.contains("verification terminee") ||
        l.contains("abonnement vérifié") ||
        l.contains("abonnement verifie") ||
        l.contains("abonnement confirmé") ||
        l.contains("abonnement confirme") ||
        l.contains("tâche vérifiée") ||
        l.contains("tache verifiee") ||
        l.contains("tâche terminée") ||
        l.contains("tache terminee") ||
        l.contains("tâche complétée") ||
        l.contains("tache completee") ||
        l.contains("récompense créditée") ||
        l.contains("recompense creditee") ||
        l.contains("récompense ajoutée") ||
        l.contains("recompense ajoutee") ||
        l.contains("ouvrir « mes tâches") ||
        l.contains("ouvrir mes tâches") ||
        l.contains("ouvrir mes taches") ||
        l.contains("verification usually takes")
    }
  }

  fun findBrowserInRecents(
    nodes: List<UiNodeSnapshot>,
    preferredBrowserPackage: String,
    screenWidth: Int,
    screenHeight: Int,
  ): ScreenDecision.TapRecentsBrowserCard? {
    val visible =
      nodes.filter {
        it.isVisibleToUser &&
          it.bounds.isValid() &&
          it.bounds.right > 0 &&
          it.bounds.bottom > 0 &&
          it.bounds.left < screenWidth &&
          it.bounds.top < screenHeight
      }
    if (visible.isEmpty()) return null

    val targetKeyword =
      if (preferredBrowserPackage in AutomationConfig.BRAVE_VARIANTS) "brave" else "chrome"
    val displayName = AutomationConfig.displayNameForPackage(preferredBrowserPackage)
    val nodeMap = visible.associateBy { it.id }

    val matchingLabels =
      visible.filter { node ->
        val l = node.normalizedLabel()
        val inCenterLane =
          node.bounds.centerX in (screenWidth * 0.14f).toInt()..(screenWidth * 0.86f).toInt() ||
            node.bounds.width >= (screenWidth * 0.35f).toInt()
        (l == targetKeyword ||
          l.startsWith("$targetKeyword ") ||
          l.startsWith("$targetKeyword,") ||
          l.contains("pr.social") ||
          l.contains("tâches") ||
          (targetKeyword == "brave" && l.contains("brave")) ||
          (targetKeyword == "chrome" && l.contains("chrome"))) &&
          inCenterLane &&
          !l.contains("instagram") &&
          node.bounds.top in (screenHeight * 0.03f).toInt()..(screenHeight * 0.88f).toInt() &&
          node.bounds.height >= (screenHeight * 0.008f).toInt().coerceAtLeast(12)
      }

    val bestLabel =
      matchingLabels.maxByOrNull { node ->
        var score = 50
        val l = node.normalizedLabel()
        if (l == targetKeyword) score += 120
        if (l.contains("pr.social")) score += 90
        if (node.bounds.height >= (screenHeight * 0.18f).toInt()) score += 80
        // Prefer card centered horizontally in Recents carousel
        val distFromCenterX = abs(node.bounds.centerX - screenWidth / 2)
        score -= (distFromCenterX * 100 / screenWidth.coerceAtLeast(1))
        score
      } ?: return null

    // Promote to the clickable Recents task card if available
    var cardNode = bestLabel
    var parentId = bestLabel.parentId
    var hops = 0
    while (parentId != null && hops < 4) {
      val parent = nodeMap[parentId] ?: break
      if (
        parent.isClickable &&
          parent.bounds.height >= (screenHeight * 0.22f).toInt() &&
          parent.bounds.width >= (screenWidth * 0.28f).toInt()
      ) {
        cardNode = parent
        break
      }
      parentId = parent.parentId
      hops++
    }

    val tapX = cardNode.bounds.centerX.coerceIn((screenWidth * 0.12f).toInt(), (screenWidth * 0.88f).toInt())
    val tapY =
      if (cardNode.bounds.height >= (screenHeight * 0.22f).toInt()) {
        cardNode.bounds.centerY
      } else {
        // Label sits at top of Recents card; tap down into the app thumbnail area
        (bestLabel.bounds.bottom + (screenHeight * 0.14f).toInt())
          .coerceIn((screenHeight * 0.24f).toInt(), (screenHeight * 0.68f).toInt())
      }

    return ScreenDecision.TapRecentsBrowserCard(
      node = cardNode,
      tapX = tapX,
      tapY = tapY,
      browserName = displayName,
    )
  }

  private fun analyzeInstagramProfile(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): ScreenDecision {
    val suggestionsTop =
      nodes
        .filter {
          val t = it.normalizedText()
          t.startsWith("suggestions") ||
            t.contains("suggestions pour vous") ||
            t.contains("comptes à découvrir") ||
            t.contains("comptes a decouvrir") ||
            t.contains("discover people") ||
            t == "voir tout" ||
            t == "afficher tout" ||
            t == "see all" ||
            t == "comptes similaires" ||
            t.startsWith("suggested")
        }
        .minOfOrNull { it.bounds.top } ?: Int.MAX_VALUE

    val singularStatWithCountRegex = Regex("""^\d[\d\s.,]*\s*(?:publication|post|abonné|abonne|abonnement|suivi)\b""")
    val primaryStatsNodes =
      nodes.filter {
        val t = it.normalizedText()
        it.bounds.top in (screenHeight * 0.08f).toInt()..(screenHeight * 0.44f).toInt() &&
          (t == "publications" ||
            t.endsWith("publications") ||
            t == "publication" ||
            t == "followers" ||
            t.endsWith("followers") ||
            t == "posts" ||
            t.endsWith(" posts") ||
            t == "following" ||
            t.endsWith(" following") ||
            t == "suivi(e)s" ||
            t.endsWith("suivi(e)s") ||
            t == "suivis" ||
            t.endsWith(" suivi(e)s") ||
            t.endsWith(" suivis") ||
            t == "abonnés" ||
            t.endsWith("abonnés") ||
            t == "abonnes" ||
            t.endsWith("abonnes") ||
            t == "abonnements" ||
            t.endsWith("abonnements") ||
            t == "abonnement" ||
            singularStatWithCountRegex.containsMatchIn(t))
      }

    // Include OCR-truncated or singular stats labels like "suivi(e)" or "abonné" ONLY if horizontally aligned with real stats columns.
    val statsRowNodes =
      if (primaryStatsNodes.isEmpty()) {
        emptyList()
      } else {
        val statRowTol = (screenHeight * 0.030f).toInt()
        nodes.filter { node ->
          if (node in primaryStatsNodes) return@filter true
          val t = node.normalizedText()
          val truncatedStat =
            t == "suivi(e)" ||
              t == "suivi (e)" ||
              t == "suivi" ||
              t == "abonné" ||
              t == "abonne" ||
              t == "abonné(e)" ||
              t == "abonne(e)" ||
              t == "abonnement" ||
              t == "publication" ||
              t == "post"
          truncatedStat &&
            primaryStatsNodes.any { stat -> abs(node.bounds.centerY - stat.bounds.centerY) <= statRowTol }
        }
      }

    val statsBottom =
      statsRowNodes.maxOfOrNull { it.bounds.bottom } ?: (screenHeight * 0.18f).toInt()

    val minFollowTop =
      if (statsRowNodes.isNotEmpty()) {
        (statsBottom + (screenHeight * 0.004f).toInt()).coerceAtLeast((screenHeight * 0.17f).toInt())
      } else {
        (screenHeight * 0.17f).toInt()
      }
    val preMsgMaxBottom = minOf((screenHeight * 0.74f).toInt(), suggestionsTop)
    val minBtnHeight = (screenHeight * 0.010f).toInt().coerceAtLeast(14)

    val messageRowNodes =
      nodes.filter {
        val label = it.normalizedLabel()
        (label == "envoyer un message" ||
          label == "message" ||
          label == "contacter" ||
          label == "e-mail") &&
          it.bounds.top >= minFollowTop &&
          it.bounds.bottom <= preMsgMaxBottom
      }

    // If "Envoyer un message" / "Contacter" is present, the primary Follow/Followed button is on that EXACT row,
    // never inside suggestion cards lower down on the page.
    val rowClampBottom =
      messageRowNodes.maxOfOrNull {
        it.bounds.bottom + (screenHeight * 0.022f).toInt()
      }
    val maxFollowBottom =
      if (rowClampBottom != null) minOf(preMsgMaxBottom, rowClampBottom) else preMsgMaxBottom

    val nodeMap = nodes.associateBy { it.id }

    fun promoteToButtonContainer(matched: UiNodeSnapshot): UiNodeSnapshot {
      var target = matched
      var parentId = matched.parentId
      var hops = 0
      while (parentId != null && hops < 3) {
        val parent = nodeMap[parentId] ?: break
        if (
          parent.isClickable &&
            parent.bounds.left < (screenWidth * 0.64f).toInt() &&
            parent.bounds.width >= (screenWidth * 0.16f).toInt() &&
            parent.bounds.height in minBtnHeight..(screenHeight * 0.11f).toInt()
        ) {
          target = parent
          break
        }
        parentId = parent.parentId
        hops++
      }
      return target
    }

    fun overlapsStatsRow(node: UiNodeSnapshot): Boolean {
      if (statsRowNodes.isEmpty()) return false
      val rowTol = (screenHeight * 0.018f).toInt()
      return statsRowNodes.any { stat ->
        abs(node.bounds.centerY - stat.bounds.centerY) <= rowTol
      } && messageRowNodes.none { msg ->
        abs(node.bounds.centerY - msg.bounds.centerY) <= (screenHeight * 0.022f).toInt()
      }
    }

    // Emergency guards BEFORE Follow/Followed detection: never accidentally confirm unfollow,
    // and dismiss blocking cookie/notification prompts automatically!
    detectInstagramUnfollowCancelModal(nodes, screenHeight)?.let { return it }
    detectDismissableInstagramPopup(nodes, screenHeight)?.let { return it }

    // Step 5/6: Locate both Follow candidates and Followed candidates in header before deciding,
    // so an unclicked primary "Suivre" / "S'abonner" button is never skipped by a weak/non-button text match.
    val followCandidates =
      nodes
        .filter { node ->
          val t = node.normalizedText()
          val d = node.normalizedDesc()
          val tClean = t.replace(trailingChevronRegex, "").trim()
          val dClean = d.replace(trailingChevronRegex, "").trim()
          val isFollowText =
            tClean == "suivre" ||
              tClean == "follow" ||
              tClean == "s'abonner" ||
              tClean == "s’abonner" ||
              tClean == "suivre en retour" ||
              tClean == "s'abonner en retour" ||
              tClean == "s’abonner en retour" ||
              tClean == "follow back" ||
              dClean == "suivre" ||
              dClean == "follow" ||
              dClean == "s'abonner" ||
              dClean == "s’abonner" ||
              dClean == "suivre en retour" ||
              dClean == "s'abonner en retour" ||
              dClean == "s’abonner en retour" ||
              dClean == "follow back" ||
              (d.startsWith("suivre ") && d.length <= 80 && !d.contains("avec") && !d.contains("par")) ||
              (d.startsWith("follow ") && d.length <= 80 && !d.contains("followed by") && !d.contains("followers")) ||
              (d.startsWith("s'abonner ") && d.length <= 80 && !d.contains("avec") && !d.contains("par")) ||
              (d.startsWith("s’abonner ") && d.length <= 80 && !d.contains("avec") && !d.contains("par"))
          val minWidth = (screenWidth * 0.045f).toInt()

          isFollowText &&
            !overlapsStatsRow(node) &&
            node.bounds.top >= minFollowTop &&
            node.bounds.bottom <= maxFollowBottom &&
            node.bounds.left < (screenWidth * 0.64f).toInt() &&
            node.bounds.width >= minWidth &&
            node.bounds.height in minBtnHeight..(screenHeight * 0.10f).toInt()
        }
        .map { matched ->
          val container = promoteToButtonContainer(matched)
          val matchedLabel = matched.text ?: matched.contentDescription
          if (container.id != matched.id && container.text.isNullOrBlank() && container.contentDescription.isNullOrBlank()) {
            container.copy(text = matchedLabel)
          } else {
            container
          }
        }

    val bestFollow =
      followCandidates.maxByOrNull { scoreProfileHeaderButton(it, messageRowNodes, screenWidth, screenHeight) }

    val hasProfileLayout = statsRowNodes.isNotEmpty() || messageRowNodes.isNotEmpty()
    val followedCandidates =
      nodes
        .filter { node ->
          val t = node.normalizedText()
          val d = node.normalizedDesc()
          val matchesFollowed = isFollowedButtonLabel(t) || isFollowedButtonLabel(d)
          val minWidth = (screenWidth * 0.045f).toInt()
          matchesFollowed &&
            !overlapsStatsRow(node) &&
            node.bounds.top >= minFollowTop &&
            node.bounds.bottom <= maxFollowBottom &&
            node.bounds.left < (screenWidth * 0.64f).toInt() &&
            node.bounds.width >= minWidth &&
            node.bounds.height in minBtnHeight..(screenHeight * 0.10f).toInt()
        }
        .map { matched ->
          val container = promoteToButtonContainer(matched)
          val matchedLabel = matched.text ?: matched.contentDescription
          if (container.id != matched.id && container.text.isNullOrBlank() && container.contentDescription.isNullOrBlank()) {
            container.copy(text = matchedLabel)
          } else {
            container
          }
        }
        .filter { candidate ->
          // Guard against stray non-button bio words ("Suivi", "Following", "Abonné") masquerading as Followed:
          // - When "Envoyer un message" / "Contacter" is present, the real button MUST sit on that EXACT horizontal row!
          // - Otherwise require real button container semantics (or full/wide width below stats without falling deep in bio).
          val alignedWithMsg =
            messageRowNodes.any { msg ->
              abs(candidate.bounds.centerY - msg.bounds.centerY) <= (screenHeight * 0.028f).toInt()
            }
          if (messageRowNodes.isNotEmpty()) {
            return@filter alignedWithMsg
          }
          val closeBelowStats =
            statsRowNodes.isNotEmpty() &&
              candidate.bounds.top in (statsBottom + (screenHeight * 0.020f).toInt())..(statsBottom + (screenHeight * 0.24f).toInt())
          if (candidate.className == "ocr.Line") {
            hasProfileLayout && closeBelowStats && candidate.bounds.width >= (screenWidth * 0.08f).toInt()
          } else {
            val isExplicitButton =
              candidate.isClickable ||
                candidate.className?.contains("Button", ignoreCase = true) == true
            isExplicitButton && (hasProfileLayout || candidate.bounds.width >= (screenWidth * 0.22f).toInt())
          }
        }

    val bestFollowed =
      followedCandidates.maxByOrNull { scoreProfileHeaderButton(it, messageRowNodes, screenWidth, screenHeight) }

    if (bestFollow != null) {
      val confidence = scoreProfileHeaderButton(bestFollow, messageRowNodes, screenWidth, screenHeight)
      return ScreenDecision.TapFollowButton(
        node = bestFollow,
        tapX = bestFollow.bounds.centerX,
        tapY = bestFollow.bounds.centerY,
        confidence = confidence,
      )
    }

    if (bestFollowed != null) {
      return ScreenDecision.FollowVerified(
        matchedLabel = bestFollowed.text ?: bestFollowed.contentDescription ?: "Abonné",
      )
    }

    detectUnavailableInstagramProfile(nodes)?.let { reason ->
      return ScreenDecision.InstagramProfileUnavailable(reason)
    }

    detectInstagramAlert(nodes)?.let { alertReason ->
      return ScreenDecision.AlertInstagramBlockedOrLogin(alertReason)
    }

    return ScreenDecision.WaitingForScreen("Bouton « Suivre » du profil non encore visible…")
  }

  fun hasInstagramProfileStructure(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
  ): Boolean {
    return nodes.any { node ->
      if (!node.isVisibleToUser) return@any false
      val l = node.normalizedLabel()
      val inUpperProfile = node.bounds.top in (screenHeight * 0.08f).toInt()..(screenHeight * 0.65f).toInt()
      if (!inUpperProfile) return@any false
      l == "publications" ||
        l.endsWith("publications") ||
        l == "posts" ||
        l.endsWith(" posts") ||
        l == "followers" ||
        l.endsWith("followers") ||
        l == "suivi(e)s" ||
        l.endsWith("suivi(e)s") ||
        l == "abonnés" ||
        l.endsWith("abonnés") ||
        l == "abonnes" ||
        l.endsWith("abonnes") ||
        l == "abonnements" ||
        l.endsWith("abonnements") ||
        l.endsWith(" following") ||
        l == "envoyer un message" ||
        l == "contacter"
    }
  }

  fun looksLikeInstagramFeedScreen(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
  ): Boolean {
    if (hasInstagramProfileStructure(nodes, screenHeight)) return false
    val hasTopFeedHeader =
      nodes.any { node ->
        node.isVisibleToUser &&
          node.bounds.top < (screenHeight * 0.16f).toInt() &&
          node.normalizedLabel().let { l ->
            l == "instagram" || l == "pour vous" || l == "for you" || l == "suivi(e)s" || l == "following"
          }
      }
    val hasFeedPostMarkers =
      nodes.any { node ->
        node.isVisibleToUser &&
          node.normalizedLabel().let { l ->
            l.contains("commentaire") ||
              l.contains("liked by") ||
              l.contains("aimé par") ||
              l.contains("aime par") ||
              l == "reels"
          }
      }
    return hasTopFeedHeader && hasFeedPostMarkers
  }

  fun containsExpectedInstagramHandle(
    nodes: List<UiNodeSnapshot>,
    expectedHandle: String?,
    screenHeight: Int,
  ): Boolean {
    val cleanExpected =
      expectedHandle?.trim()?.removePrefix("@")?.lowercase()?.trimEnd('.', '…')
        ?.takeIf { it.length >= 2 } ?: return false
    return nodes.any { node ->
      if (!node.isVisibleToUser || node.bounds.top > (screenHeight * 0.55f).toInt()) return@any false
      val norm = node.normalizedLabel()
      val cleanNorm = norm.trimEnd('.', '…').trim()
      norm == cleanExpected ||
        norm == "@$cleanExpected" ||
        cleanNorm == cleanExpected ||
        cleanNorm == "@$cleanExpected" ||
        (cleanNorm.length >= 4 && cleanExpected.startsWith(cleanNorm.removePrefix("@")) && node.bounds.top < (screenHeight * 0.16f).toInt()) ||
        norm.contains("instagram.com/$cleanExpected") ||
        norm.contains("@$cleanExpected") ||
        norm.split(' ', '\n', ',', '·').any { token ->
          val cleanTok = token.removePrefix("@").trimEnd('.', '…')
          cleanTok == cleanExpected ||
            (cleanTok.length >= 5 && cleanExpected.startsWith(cleanTok) && node.bounds.top < (screenHeight * 0.16f).toInt())
        }
    }
  }

  private val nonHandleUiTokens =
    setOf(
      "instagram",
      "accueil",
      "home",
      "explorer",
      "explore",
      "reels",
      "messages",
      "message",
      "notifications",
      "notification",
      "rechercher",
      "search",
      "profil",
      "profile",
      "suivre",
      "follow",
      "s'abonner",
      "suivi",
      "suivie",
      "suivis",
      "abonne",
      "abonné",
      "abonnes",
      "abonnés",
      "abonnement",
      "abonnements",
      "publications",
      "publication",
      "posts",
      "post",
      "followers",
      "following",
      "contacter",
      "partager",
      "options",
      "menu",
      "retour",
      "back",
      "fermer",
      "close",
      "modifier",
      "annuler",
      "suivant",
      "precedent",
      "précédent",
      "envoyer",
      "appeler",
      "email",
      "itineraire",
      "itinéraire",
      "reserver",
      "réserver",
      "boutique",
      "shop",
      "story",
      "stories",
      "note",
      "notes",
      "live",
      "direct",
      "activite",
      "activité",
      "verifie",
      "vérifié",
      "verified",
      "officiel",
      "official",
      "suggestions",
      "voir",
      "tout",
      "plus",
      "charger",
      "chargement",
      "lte",
      "volte",
      "vowifi",
      "wifi",
      "vpn",
      "sim",
      "hd",
      "am",
      "pm",
      "orange",
      "sfr",
      "free",
      "bouygues",
      "telma",
      "yas",
      "airtel",
      "mtn",
      "moov",
      "vodafone",
      "android",
      "km",
    )

  fun detectVisibleInstagramHandle(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): String? {
    val handleRegex = Regex("""^[a-z0-9._]{2,30}$""")
    val minExplicitY = (screenHeight * 0.045f).toInt()
    val maxY = (screenHeight * 0.36f).toInt()
    val explicitHandle =
      nodes
        .asSequence()
        .filter {
          it.isVisibleToUser &&
            it.bounds.top in minExplicitY..maxY &&
            it.bounds.left < (screenWidth * 0.72f).toInt()
        }
        .mapNotNull { node ->
          val raw = normalize(node.text ?: node.contentDescription)
          when {
            raw.contains("instagram.com/") -> {
              raw.substringAfter("instagram.com/")
                .substringBefore("?")
                .substringBefore("/")
                .removePrefix("@")
                .trimEnd('.', '…')
                .trim()
                .takeIf { handleRegex.matches(it) && it !in nonHandleUiTokens && it.any { c -> c.isLetter() } }
            }
            raw.startsWith("@") -> {
              raw.removePrefix("@").trimEnd('.', '…').trim()
                .takeIf { handleRegex.matches(it) && it !in nonHandleUiTokens && it.any { c -> c.isLetter() } }
            }
            else -> null
          }
        }
        .firstOrNull()
    if (explicitHandle != null) return explicitHandle

    val topHeaderMinY = (screenHeight * 0.045f).toInt()
    val topHeaderMaxY = (screenHeight * 0.15f).toInt()
    return nodes
      .asSequence()
      .filter {
        it.isVisibleToUser &&
          !it.text.isNullOrBlank() &&
          it.bounds.top in topHeaderMinY..topHeaderMaxY &&
          it.bounds.left < (screenWidth * 0.72f).toInt()
      }
      .mapNotNull { node ->
        val raw = normalize(node.text).removePrefix("@").trimEnd('.', '…').trim()
        raw.takeIf { handleRegex.matches(it) && it !in nonHandleUiTokens && it.any { c -> c.isLetter() } }
      }
      .firstOrNull()
  }

  private val trailingChevronRegex = Regex("""[\s]*[v⌄▾▼^>✓✔·•~]+$""")
  private val followedButtonTokens =
    setOf(
      "abonné",
      "abonne",
      "abonnée",
      "abonnee",
      "abonné(e)",
      "abonne(e)",
      "abonné (e)",
      "abonne (e)",
      "suivi(e)",
      "suivi (e)",
      "suivie(e)",
      "suivie",
      "suivi",
      "followed",
      "following",
      "demandé",
      "demandé(e)",
      "demande(e)",
      "requested",
    )

  fun isFollowedButtonLabel(normalized: String): Boolean {
    if (normalized.isEmpty() || normalized.length > 20) return false
    val cleaned = normalized.replace(trailingChevronRegex, "").trim()
    return cleaned in followedButtonTokens
  }

  private fun scoreProfileHeaderButton(
    candidate: UiNodeSnapshot,
    messageRowNodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): Int {
    var score = 50
    val norm = candidate.normalizedText().ifEmpty { candidate.normalizedDesc() }.replace(trailingChevronRegex, "").trim()
    if (
      norm == "suivre" ||
        norm == "follow" ||
        norm == "suivre en retour" ||
        norm == "follow back" ||
        isFollowedButtonLabel(norm)
    ) {
      score += 300
    }
    if (candidate.isClickable) score += 25
    if (candidate.bounds.left < (screenWidth * 0.48f).toInt()) score += 40
    if (candidate.bounds.width >= (screenWidth * 0.52f).toInt()) score += 80
    val rowTolerance = (screenHeight * 0.022f).toInt().coerceAtLeast(24)
    val alignedWithMessage =
      messageRowNodes.any { msg ->
        abs(candidate.bounds.centerY - msg.bounds.centerY) <= maxOf(candidate.bounds.height, rowTolerance)
      }
    if (alignedWithMessage) score += 150
    score -= (candidate.bounds.top * 100 / screenHeight.coerceAtLeast(1))
    return score
  }

  private fun analyzeBrowserScreen(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
    expectedStage: TaskEventStage? = null,
    knownOwnCompteHandle: String? = null,
  ): ScreenDecision {
    val urlBar =
      nodes.firstOrNull {
        val id = it.viewIdResourceName.orEmpty().lowercase()
        (id.endsWith("url_bar") ||
          id.endsWith("omnibox_text_input") ||
          id.endsWith("location_bar") ||
          id.endsWith("url_field") ||
          id.endsWith("search_box_text")) &&
          (it.bounds.top < (screenHeight * 0.25f).toInt() || it.bounds.bottom > (screenHeight * 0.80f).toInt())
      }

    val urlText = urlBar?.normalizedLabel().orEmpty()
    val urlMatchesPrSocial = urlText.contains("pr.social")
    val urlMatchesOffTasksPrSocialSubpage =
      urlMatchesPrSocial &&
        !urlText.contains("tasks") &&
        !urlText.contains("login") &&
        !urlText.contains("auth") &&
        !urlText.contains("sign") &&
        (urlText.contains("/wallet") ||
          urlText.contains("/portefeuille") ||
          urlText.contains("/profile") ||
          urlText.contains("/profil") ||
          urlText.contains("/settings") ||
          urlText.contains("/parametres") ||
          urlText.contains("/refer") ||
          urlText.contains("/affiliate") ||
          urlText.contains("/payout"))

    val hasPrSocialContent =
      urlMatchesPrSocial ||
        hasPrSocialModalMarkers(nodes) ||
        nodes.any {
          val l = it.normalizedLabel()
          l.contains("abonnement sur instagram") ||
            l.contains("j'aime sur instagram") ||
            l.contains("j’aime sur instagram") ||
            l.contains("ouvrez le profil et suivez-le") ||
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
            l.contains("tache en cours") ||
            l.contains("pr.social") ||
            l.contains(".social/tasks")
        }

    val looksLikeNewTabOrOtherDomain =
      (urlText.isNotEmpty() && !urlMatchesPrSocial) ||
        urlMatchesOffTasksPrSocialSubpage ||
        (!hasPrSocialContent &&
          nodes.any { node ->
            val l = node.normalizedLabel()
            val inTopOrBottomChrome =
              node.bounds.top < (screenHeight * 0.28f).toInt() ||
                node.bounds.bottom > (screenHeight * 0.82f).toInt()
            inTopOrBottomChrome &&
              (l.contains("nouvel onglet") ||
                l.contains("new tab") ||
                l.contains("chrome://") ||
                l.contains("brave://") ||
                l.contains("rechercher ou saisir") ||
                l.contains("search or type") ||
                l.contains("search or enter") ||
                l.contains("google.com"))
          })

    val isOnInstagramDomain =
      !hasPrSocialContent &&
        (urlText.contains("instagram.com") ||
          urlText.contains("ig.me") ||
          urlText.contains("l.instagram") ||
          nodes.any {
            it.bounds.top < (screenHeight * 0.16f).toInt() &&
              (it.normalizedText().contains("instagram.com") ||
                it.normalizedText().contains("ig.me"))
          })

    // While loading an Instagram link inside Brave/Chrome (before Follow is done), NEVER redirect back to pr.social!
    if (isOnInstagramDomain && !hasFollowedCurrentTask) {
      return ScreenDecision.WaitingForScreen("Ouverture d'Instagram en cours…")
    }

    if (looksLikeNewTabOrOtherDomain && !hasPrSocialModalMarkers(nodes)) {
      return ScreenDecision.NavigateToTasksUrl(urlBar)
    }

    if (!hasPrSocialModalMarkers(nodes)) {
      findDismissableBrowserBanner(nodes, screenWidth, screenHeight)?.let { return it }
    }

    val targetHandle = extractTargetHandle(nodes, screenHeight, knownOwnCompteHandle)
    val rewardUsd = extractRewardUsd(nodes, screenHeight)

    // 0. Guard against accidental "Annuler la tâche ?" confirmation modal -> click "Garder la tâche" and never cancel!
    if (hasCancelConfirmationMarkers(nodes)) {
      val keepButton =
        findPrimaryActionButton(nodes, screenWidth, screenHeight) { label ->
          label.contains("garder la tâche") ||
            label.contains("garder la tache") ||
            label.contains("keep task")
        }
      if (keepButton != null) {
        return ScreenDecision.TapKeepTask(
          node = keepButton,
          tapX = keepButton.bounds.centerX,
          tapY = keepButton.bounds.centerY,
        )
      }
      return ScreenDecision.WaitingForScreen("Confirmation d'annulation détectée — maintien de la tâche…")
    }

    // 0b. Guard against accidental TikTok / YouTube / non-Instagram-follow modal -> dismiss immediately!
    val wrongTaskLabel = hasNonInstagramTaskModal(nodes, screenHeight, screenWidth)
    if (wrongTaskLabel != null) {
      val closeBtn = findModalCloseButton(nodes, screenWidth, screenHeight)
      return ScreenDecision.DismissWrongTaskModal(
        node = closeBtn,
        tapX = closeBtn?.bounds?.centerX ?: (screenWidth * 0.90f).toInt(),
        tapY = closeBtn?.bounds?.centerY ?: (screenHeight * 0.36f).toInt(),
        detectedLabel = wrongTaskLabel,
      )
    }

    // 1. Special Case: "Toutes les places sont prises" or failed/expired task -> Click "Tâche suivante" immediately without crediting
    val hasNoSpotsOrFailed = hasTaskFailedOrUnavailableMarkers(nodes)

    val nextTaskButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight) { label ->
        label.contains("tâche suivante") || label.contains("tache suivante")
      }

    if (hasNoSpotsOrFailed && nextTaskButton != null) {
      return ScreenDecision.TapNextTaskImmediate(
        node = nextTaskButton,
        tapX = nextTaskButton.bounds.centerX,
        tapY = nextTaskButton.bounds.centerY,
      )
    }

    // 2. Step 8 / Step 7 / Step 4 / Step 3 / Step 2 evaluation — strictly gated when expectedStage is set!
    val tooFastDetected = hasTooFastWarningMarkers(nodes)
    val verifyButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight, requireEnabled = true) { label ->
        isVerifyActionLabel(label)
      }
    val disabledVerifyButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight, requireEnabled = false) { label ->
        isVerifyActionLabel(label)
      }

    val isVerificationSubmitted = !tooFastDetected && hasVerificationSubmittedMarkers(nodes)
    val hasExplicitStep3Markers =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("le lien apparaît une fois") ||
          l.contains("le lien apparait une fois") ||
          l.contains("places restantes")
      }
    val step4LinkCandidate =
      findProfileLinkNode(
        nodes = nodes,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        urlBar = urlBar,
        verifyButton = verifyButton ?: disabledVerifyButton,
        allowStructuralFallback = !hasExplicitStep3Markers,
      )
    val countdownStartButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight) { label ->
        isStartCountdownLabel(label)
      }
    val startButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight, requireEnabled = true) { label ->
        isStartActionLabel(label)
      }
    val disabledStartButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight, requireEnabled = false) { label ->
        isStartActionLabel(label)
      }

    if (expectedStage != null) {
      return when (expectedStage) {
        TaskEventStage.RETURN_TO_BROWSER ->
          ScreenDecision.WaitingForScreen("Retour sur le navigateur…")

        TaskEventStage.FOLLOW_PROFILE ->
          ScreenDecision.WaitingForScreen("Ouverture du profil Instagram…")

        TaskEventStage.VERIFY_SUBSCRIPTION -> {
          when {
            (isVerificationSubmitted || (!tooFastDetected && verifyButton == null && disabledVerifyButton == null)) && nextTaskButton != null ->
              ScreenDecision.WaitAndTapNextTask(
                node = nextTaskButton,
                tapX = nextTaskButton.bounds.centerX,
                tapY = nextTaskButton.bounds.centerY,
                isConfirmedVerification = isVerificationSubmitted,
              )
            verifyButton != null ->
              ScreenDecision.TapVerifySubscription(
                node = verifyButton,
                tapX = verifyButton.bounds.centerX,
                tapY = verifyButton.bounds.centerY,
                isTooFastRetry = tooFastDetected || verifyButton.normalizedLabel().contains("revérifier") || verifyButton.normalizedLabel().contains("reverifier"),
              )
            disabledVerifyButton != null ->
              ScreenDecision.WaitingForScreen("« Vérifier » gris — vérification en cours…")
            else ->
              ScreenDecision.WaitingForScreen("Recherche du bouton « Vérifier mon abonnement »…")
          }
        }

        TaskEventStage.POST_VERIFY_AND_NEXT -> {
          when {
            tooFastDetected && verifyButton != null ->
              ScreenDecision.TapVerifySubscription(
                node = verifyButton,
                tapX = verifyButton.bounds.centerX,
                tapY = verifyButton.bounds.centerY,
                isTooFastRetry = true,
              )
            nextTaskButton != null && !tooFastDetected ->
              ScreenDecision.WaitAndTapNextTask(
                node = nextTaskButton,
                tapX = nextTaskButton.bounds.centerX,
                tapY = nextTaskButton.bounds.centerY,
                isConfirmedVerification = isVerificationSubmitted,
              )
            verifyButton != null && !isVerificationSubmitted ->
              ScreenDecision.TapVerifySubscription(
                node = verifyButton,
                tapX = verifyButton.bounds.centerX,
                tapY = verifyButton.bounds.centerY,
                isTooFastRetry = tooFastDetected || verifyButton.normalizedLabel().contains("revérifier") || verifyButton.normalizedLabel().contains("reverifier"),
              )
            disabledVerifyButton != null && !isVerificationSubmitted ->
              ScreenDecision.WaitingForScreen("« Vérifier » gris — vérification en cours…")
            else ->
              ScreenDecision.WaitingForScreen("Attente de « Tâche suivante »…")
          }
        }

        TaskEventStage.OPEN_PROFILE_LINK -> {
          if (step4LinkCandidate != null) {
            val calibratedX = calibratedProfileLinkTapX(step4LinkCandidate, screenWidth)
            ScreenDecision.TapProfileLink(
              node = step4LinkCandidate,
              tapX = calibratedX,
              tapY = step4LinkCandidate.bounds.centerY,
              targetHandle = targetHandle,
              rewardUsd = rewardUsd,
            )
          } else {
            ScreenDecision.WaitingForScreen("Attente du lien profil Instagram…")
          }
        }

        TaskEventStage.START_TASK -> {
          when {
            step4LinkCandidate != null && !hasExplicitStep3Markers -> {
              val calibratedX = calibratedProfileLinkTapX(step4LinkCandidate, screenWidth)
              ScreenDecision.TapProfileLink(
                node = step4LinkCandidate,
                tapX = calibratedX,
                tapY = step4LinkCandidate.bounds.centerY,
                targetHandle = targetHandle,
                rewardUsd = rewardUsd,
              )
            }
            countdownStartButton != null ->
              ScreenDecision.WaitingForScreen("Attente du compte à rebours (« Commencer dans… »)")
            startButton != null ->
              ScreenDecision.TapStartTask(
                node = startButton,
                tapX = startButton.bounds.centerX,
                tapY = startButton.bounds.centerY,
                targetHandle = targetHandle,
                rewardUsd = rewardUsd,
              )
            disabledStartButton != null ->
              ScreenDecision.WaitingForScreen("« Commencer » gris — chargement du lien…")
            else ->
              ScreenDecision.WaitingForScreen("Attente du bouton « Commencer »…")
          }
        }

        TaskEventStage.SELECT_TASK -> {
          if (!hasPrSocialModalMarkers(nodes)) {
            val activeBanner = inspectActiveTaskBanner(nodes, screenHeight)
            if (activeBanner.hasBanner && !activeBanner.isNonInstagram) {
              val resumeBtn = findResumeActiveTaskButton(nodes, screenWidth, screenHeight)
              if (resumeBtn != null) {
                return ScreenDecision.TapResumeActiveTask(
                  node = resumeBtn,
                  tapX = resumeBtn.bounds.centerX,
                  tapY = resumeBtn.bounds.centerY,
                )
              }
              return ScreenDecision.WaitingForScreen("Bandeau « Tâche en cours » détecté — recherche de « Continuer »…")
            }
            val taskRow = findTopSubscriptionTaskNode(nodes, screenHeight, activeBannerBottom = activeBanner.bannerBottom)
            if (taskRow != null) {
              val safeTapX =
                (taskRow.bounds.left + (taskRow.bounds.width * 0.42f).toInt())
                  .coerceIn(
                    taskRow.bounds.left + 4,
                    (taskRow.bounds.right - 4).coerceAtLeast(taskRow.bounds.left + 4),
                  )
              return ScreenDecision.TapSubscriptionTask(
                node = taskRow,
                tapX = safeTapX,
                tapY = taskRow.bounds.centerY,
              )
            }
          } else {
            if (countdownStartButton != null) {
              return ScreenDecision.WaitingForScreen("Attente du compte à rebours (« Commencer dans… »)")
            }
            if (startButton != null) {
              return ScreenDecision.TapStartTask(
                node = startButton,
                tapX = startButton.bounds.centerX,
                tapY = startButton.bounds.centerY,
                targetHandle = targetHandle,
                rewardUsd = rewardUsd,
              )
            }
            if (step4LinkCandidate != null && !hasExplicitStep3Markers) {
              val calibratedX = calibratedProfileLinkTapX(step4LinkCandidate, screenWidth)
              return ScreenDecision.TapProfileLink(
                node = step4LinkCandidate,
                tapX = calibratedX,
                tapY = step4LinkCandidate.bounds.centerY,
                targetHandle = targetHandle,
                rewardUsd = rewardUsd,
              )
            }
          }
          if (looksLikeNewTabOrOtherDomain && !hasPrSocialModalMarkers(nodes)) {
            ScreenDecision.NavigateToTasksUrl(urlBar)
          } else {
            ScreenDecision.WaitingForScreen(
              detectPrSocialBlockerReason(nodes) ?: "Chargement de pr.social/tasks…",
            )
          }
        }
      }
    }

    if ((isVerificationSubmitted || (verifyButton == null && disabledVerifyButton == null)) && nextTaskButton != null) {
      return ScreenDecision.WaitAndTapNextTask(
        node = nextTaskButton,
        tapX = nextTaskButton.bounds.centerX,
        tapY = nextTaskButton.bounds.centerY,
        isConfirmedVerification = isVerificationSubmitted,
      )
    }

    val isStep4Active =
      verifyButton != null ||
        disabledVerifyButton != null ||
        hasActiveStep4Markers(nodes) ||
        (step4LinkCandidate != null && !hasExplicitStep3Markers)

    // 3. Step 4 / Step 7: Active task modal ("Vérifier mon abonnement" or Step 4 link is visible)
    if (isStep4Active) {
      if (!hasFollowedCurrentTask) {
        val linkNode = step4LinkCandidate
        if (linkNode != null) {
          val calibratedX = calibratedProfileLinkTapX(linkNode, screenWidth)
          return ScreenDecision.TapProfileLink(
            node = linkNode,
            tapX = calibratedX,
            tapY = linkNode.bounds.centerY,
            targetHandle = targetHandle,
            rewardUsd = rewardUsd,
          )
        }
        return ScreenDecision.WaitingForScreen("Attente du lien profil Instagram…")
      }
      if (verifyButton != null) {
        return ScreenDecision.TapVerifySubscription(
          node = verifyButton,
          tapX = verifyButton.bounds.centerX,
          tapY = verifyButton.bounds.centerY,
          isTooFastRetry = tooFastDetected || verifyButton.normalizedLabel().contains("revérifier") || verifyButton.normalizedLabel().contains("reverifier"),
        )
      }
      if (disabledVerifyButton != null) {
        return ScreenDecision.WaitingForScreen("« Vérifier » gris — vérification en cours…")
      }
      return ScreenDecision.WaitingForScreen("Recherche du bouton « Vérifier mon abonnement »…")
    }

    // 4. Step 3: Task preview modal
    // 4a. Never click grey countdown ("Commencer dans 2 s")
    if (countdownStartButton != null) {
      return ScreenDecision.WaitingForScreen("Attente du compte à rebours (« Commencer dans… »)")
    }

    // 4b. Only click enabled "Commencer · $0.002" / "Commencer"
    if (startButton != null) {
      return ScreenDecision.TapStartTask(
        node = startButton,
        tapX = startButton.bounds.centerX,
        tapY = startButton.bounds.centerY,
        targetHandle = targetHandle,
        rewardUsd = rewardUsd,
      )
    }

    // 4c. Disabled/grey "Commencer" already clicked -> wait for Step 4 www.instagram.com link!
    if (disabledStartButton != null) {
      return ScreenDecision.WaitingForScreen("« Commencer » gris — chargement du lien…")
    }

    // 5. Step 2: Task List on pr.social/tasks ("Tâche en cours → Continuer" or "Abonnement sur Instagram")
    // Never tap a background list row if modal text is already open, and never skip an active Instagram banner!
    if (!hasPrSocialModalMarkers(nodes)) {
      val activeBanner = inspectActiveTaskBanner(nodes, screenHeight)
      if (activeBanner.hasBanner && !activeBanner.isNonInstagram) {
        val resumeBtn = findResumeActiveTaskButton(nodes, screenWidth, screenHeight)
        if (resumeBtn != null) {
          return ScreenDecision.TapResumeActiveTask(
            node = resumeBtn,
            tapX = resumeBtn.bounds.centerX,
            tapY = resumeBtn.bounds.centerY,
          )
        }
        return ScreenDecision.WaitingForScreen("Bandeau « Tâche en cours » détecté — recherche de « Continuer »…")
      }
      val taskRow = findTopSubscriptionTaskNode(nodes, screenHeight, activeBannerBottom = activeBanner.bannerBottom)
      if (taskRow != null) {
        val safeTapX =
          (taskRow.bounds.left + (taskRow.bounds.width * 0.42f).toInt())
            .coerceIn(
              taskRow.bounds.left + 4,
              (taskRow.bounds.right - 4).coerceAtLeast(taskRow.bounds.left + 4),
            )
        return ScreenDecision.TapSubscriptionTask(
          node = taskRow,
          tapX = safeTapX,
          tapY = taskRow.bounds.centerY,
        )
      }
    }

    if (looksLikeNewTabOrOtherDomain) {
      return ScreenDecision.NavigateToTasksUrl(urlBar)
    }

    return ScreenDecision.WaitingForScreen(
      detectPrSocialBlockerReason(nodes) ?: "Chargement de pr.social/tasks…",
    )
  }

  fun calibratedProfileLinkTapX(linkNode: UiNodeSnapshot, screenWidth: Int): Int {
    val leftThird = linkNode.bounds.left + (linkNode.bounds.width * 0.35f).toInt()
    val maxSafeX = (screenWidth * 0.68f).toInt()
    val minSafeX = (screenWidth * 0.10f).toInt()
    return minOf(linkNode.bounds.centerX, leftThird, maxSafeX).coerceAtLeast(minSafeX)
  }

  fun looksLikeInstagramUrlText(rawNormalized: String): Boolean {
    if (rawNormalized.isEmpty()) return false
    if (
      rawNormalized.contains("abonnement sur instagram") ||
        rawNormalized.contains("ouvrir dans instagram") ||
        rawNormalized.contains("utiliser instagram lite") ||
        rawNormalized.contains("pr.social")
    ) {
      return false
    }
    return rawNormalized.contains("instagram.com") ||
      rawNormalized.contains("www.instagram") ||
      rawNormalized.contains("instagram.c") ||
      rawNormalized.contains("l.instagram") ||
      rawNormalized.contains("instagr.am") ||
      rawNormalized.contains("ig.me/")
  }

  private val startCountdownRegex = Regex("""\b(?:dans|in)\s*\d+\s*s?\b|\bcommencer\s+dans\b|\(\s*\d+\s*s?\s*\)|\b\d+\s*s\b""")

  fun isStartCountdownLabel(label: String): Boolean {
    if (label.isEmpty()) return false
    return label.contains("commencer") && startCountdownRegex.containsMatchIn(label)
  }

  fun isStartActionLabel(label: String): Boolean {
    if (
      label.isEmpty() ||
        isStartCountdownLabel(label) ||
        label.contains("commencée") ||
        label.contains("commencee") ||
        label.contains("avant de commencer")
    ) {
      return false
    }
    return label == "commencer" ||
      (label.startsWith("commencer") && label.length > 9 && !label[9].isLetter())
  }

  private fun findPrimaryActionButton(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
    requireEnabled: Boolean = false,
    matcher: (String) -> Boolean,
  ): UiNodeSnapshot? {
    val nodeMap = nodes.associateBy { it.id }
    val minLineHeight = (screenHeight * 0.008f).toInt().coerceAtLeast(12)
    val minButtonHeight = (screenHeight * 0.017f).toInt().coerceAtLeast(24)
    val maxButtonContainerHeight = (screenHeight * 0.095f).toInt()

    return nodes
      .filter { node ->
        val label = node.normalizedLabel()
        val isCompoundCancelWrapper =
          label.contains("ne fonctionne pas") ||
            (label.contains("annuler") &&
              (label.contains("vérifier") ||
                label.contains("verifier") ||
                label.contains("revérifier") ||
                label.contains("reverifier") ||
                label.contains("commencer") ||
                label.contains("garder")))
        (!requireEnabled || node.isEnabled) &&
          !isCompoundCancelWrapper &&
          matcher(label) &&
          node.bounds.top >= (screenHeight * 0.34f).toInt() &&
          node.bounds.bottom <= (screenHeight * 0.992f).toInt() &&
          node.bounds.centerY <= (screenHeight * 0.985f).toInt() &&
          node.bounds.height in minLineHeight..maxButtonContainerHeight
      }
      .mapNotNull { matched ->
        var target = matched
        var parentId = matched.parentId
        var hops = 0
        while (parentId != null && hops < 3) {
          val parent = nodeMap[parentId] ?: break
          val pLabel = parent.normalizedLabel()
          val forbiddenParent =
            pLabel.contains("ne fonctionne pas") ||
              (pLabel.contains("annuler") &&
                (pLabel.contains("vérifier") ||
                  pLabel.contains("verifier") ||
                  pLabel.contains("revérifier") ||
                  pLabel.contains("reverifier") ||
                  pLabel.contains("commencer") ||
                  pLabel.contains("garder")))
          if (
            !forbiddenParent &&
              parent.isClickable &&
              parent.bounds.width >= (screenWidth * 0.45f).toInt() &&
              parent.bounds.height in minButtonHeight..maxButtonContainerHeight
          ) {
            target = parent
            break
          }
          parentId = parent.parentId
          hops++
        }
        if (requireEnabled && !target.isEnabled) null else target
      }
      .maxByOrNull { candidate ->
        var score = 0
        if (candidate.isClickable) score += 100
        if (candidate.bounds.width >= (screenWidth * 0.45f).toInt()) score += 80
        score += (candidate.bounds.top * 100 / screenHeight.coerceAtLeast(1))
        score
      }
  }

  private fun findProfileLinkNode(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
    urlBar: UiNodeSnapshot?,
    verifyButton: UiNodeSnapshot?,
    allowStructuralFallback: Boolean = true,
  ): UiNodeSnapshot? {
    val openProfileAnchorBottom =
      nodes
        .firstOrNull {
          val l = it.normalizedLabel()
          l.contains("ouvrez le profil et suivez-le") || l.contains("open profile")
        }
        ?.bounds
        ?.bottom
    val minHeight = (screenHeight * 0.008f).toInt().coerceAtLeast(12)
    val minTop =
      maxOf(
        (screenHeight * 0.22f).toInt(),
        openProfileAnchorBottom?.minus((screenHeight * 0.01f).toInt()) ?: 0,
      )
    val maxBottom = (verifyButton?.bounds?.top ?: (screenHeight * 0.84f).toInt())

    val urlMatched =
      nodes
        .filter { node ->
          if (urlBar != null && node.id == urlBar.id) return@filter false
          if (node.viewIdResourceName?.let { it.endsWith("url_bar") || it.endsWith("omnibox_text_input") || it.endsWith("location_bar") } == true) {
            return@filter false
          }
          val combined = node.normalizedLabel()
          looksLikeInstagramUrlText(combined) &&
            node.bounds.top >= minTop &&
            node.bounds.bottom <= maxBottom &&
            node.bounds.left < (screenWidth * 0.80f).toInt() &&
            node.bounds.height >= minHeight
        }
        .minByOrNull { it.bounds.width }

    if (urlMatched != null) return urlMatched

    if (!allowStructuralFallback) return null

    // Structural fallback for Android 8-10 WebViews where URL text is hidden inside a generic View box
    val hasActiveTaskContext =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("le lien ne fonctionne pas") || l.contains("confirmez votre abonnement")
      }
    if (!hasActiveTaskContext || verifyButton == null) return null

    val anchorBottom = openProfileAnchorBottom ?: return null

    val confirmTopBound =
      nodes
        .firstOrNull { it.normalizedLabel().contains("confirmez votre abonnement") }
        ?.bounds
        ?.top ?: verifyButton.bounds.top

    return nodes
      .filter { node ->
        node.isClickable &&
          node.bounds.top >= anchorBottom &&
          node.bounds.bottom <= minOf(confirmTopBound, verifyButton.bounds.top) - (screenHeight * 0.01f).toInt() &&
          node.bounds.left < (screenWidth * 0.30f).toInt() &&
          node.bounds.width >= (screenWidth * 0.45f).toInt() &&
          node.bounds.height in (screenHeight * 0.028f).toInt()..(screenHeight * 0.11f).toInt() &&
          !node.normalizedLabel().contains("annuler") &&
          !node.normalizedLabel().contains("vérifier")
      }
      .minByOrNull { it.bounds.top }
  }

  fun findModalCloseButton(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): UiNodeSnapshot? {
    val maxBtnSize = (screenWidth * 0.16f).toInt()
    return nodes
      .filter { node ->
        val l = node.normalizedLabel()
        val isCloseLabel =
          l == "×" ||
            l == "✕" ||
            l == "x" ||
            l == "fermer" ||
            l == "close"
        val isTopRightSquareButton =
          node.isClickable &&
            node.bounds.left >= (screenWidth * 0.76f).toInt() &&
            node.bounds.top in (screenHeight * 0.22f).toInt()..(screenHeight * 0.56f).toInt() &&
            node.bounds.width <= maxBtnSize &&
            node.bounds.height <= maxBtnSize
        (isCloseLabel && node.bounds.top in (screenHeight * 0.22f).toInt()..(screenHeight * 0.58f).toInt() && node.bounds.left >= (screenWidth * 0.70f).toInt()) ||
          isTopRightSquareButton
      }
      .maxByOrNull { node ->
        val l = node.normalizedLabel()
        var score = if (l.isNotEmpty()) 50 else 10
        if (node.isClickable) score += 30
        score
      }
  }

  fun findBrokenLinkButton(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): UiNodeSnapshot? {
    val nodeMap = nodes.associateBy { it.id }
    val minHeight = (screenHeight * 0.010f).toInt().coerceAtLeast(12)
    return nodes
      .filter { node ->
        val l = node.normalizedLabel()
        (l.contains("le lien ne fonctionne pas") ||
          l.contains("lien ne fonctionne pas") ||
          l.contains("link doesn't work") ||
          l.contains("link does not work") ||
          l.contains("lien cassé") ||
          l.contains("lien casse")) &&
          !l.contains("vérifier") &&
          !l.contains("annuler la tâche") &&
          node.bounds.top >= (screenHeight * 0.48f).toInt() &&
          node.bounds.left >= (screenWidth * 0.35f).toInt() &&
          node.bounds.height >= minHeight
      }
      .map { matched ->
        var target = matched
        var parentId = matched.parentId
        var hops = 0
        while (parentId != null && hops < 3) {
          val parent = nodeMap[parentId] ?: break
          if (parent.isClickable && parent.bounds.left >= (screenWidth * 0.35f).toInt()) {
            target = parent
            break
          }
          parentId = parent.parentId
          hops++
        }
        target
      }
      .maxByOrNull { if (it.isClickable) 100 else 10 }
  }

  fun findCancelTaskButton(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): UiNodeSnapshot? {
    val nodeMap = nodes.associateBy { it.id }
    val minHeight = (screenHeight * 0.010f).toInt().coerceAtLeast(12)
    return nodes
      .filter { node ->
        val l = node.normalizedLabel()
        (l == "annuler la tâche" ||
          l == "annuler la tache" ||
          l == "cancel task" ||
          l == "confirmer l'annulation" ||
          l == "confirmer l’annulation" ||
          l == "oui, annuler") &&
          !l.contains("garder") &&
          !l.contains("ne fonctionne pas") &&
          node.bounds.top >= (screenHeight * 0.45f).toInt() &&
          node.bounds.height >= minHeight
      }
      .map { matched ->
        var target = matched
        var parentId = matched.parentId
        var hops = 0
        while (parentId != null && hops < 3) {
          val parent = nodeMap[parentId] ?: break
          val pLabel = parent.normalizedLabel()
          if (parent.isClickable && !pLabel.contains("ne fonctionne pas") && !pLabel.contains("garder")) {
            target = parent
            break
          }
          parentId = parent.parentId
          hops++
        }
        target
      }
      .maxByOrNull { if (it.isClickable) 100 else 10 }
  }

  fun findConfirmCancelTaskButton(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): UiNodeSnapshot? {
    if (!hasCancelConfirmationMarkers(nodes)) return null
    val nodeMap = nodes.associateBy { it.id }
    val minHeight = (screenHeight * 0.010f).toInt().coerceAtLeast(12)
    return nodes
      .filter { node ->
        val l = node.normalizedLabel()
        (l == "annuler la tâche" ||
          l == "annuler la tache" ||
          l == "cancel task" ||
          l == "confirmer l'annulation" ||
          l == "confirmer l’annulation" ||
          l == "oui, annuler" ||
          l == "confirmer" ||
          l == "oui" ||
          l == "yes") &&
          !l.contains("garder") &&
          !l.contains("keep") &&
          !l.contains("ne fonctionne pas") &&
          node.bounds.top >= (screenHeight * 0.42f).toInt() &&
          node.bounds.height >= minHeight
      }
      .map { matched ->
        var target = matched
        var parentId = matched.parentId
        var hops = 0
        while (parentId != null && hops < 3) {
          val parent = nodeMap[parentId] ?: break
          val pLabel = parent.normalizedLabel()
          if (parent.isClickable && !pLabel.contains("garder") && !pLabel.contains("keep") && !pLabel.contains("ne fonctionne pas")) {
            target = parent
            break
          }
          parentId = parent.parentId
          hops++
        }
        target
      }
      .maxByOrNull { node ->
        var score = if (node.isClickable) 100 else 10
        if (node.bounds.width >= (screenWidth * 0.30f).toInt()) score += 20
        score
      }
  }

  fun detectPrSocialBlockerReason(nodes: List<UiNodeSnapshot>): String? {
    val all = nodes.joinToString(" ") { it.normalizedLabel() }
    return when {
      all.contains("aucune tâche disponible") ||
        all.contains("aucune tache disponible") ||
        all.contains("pas de tâches disponibles") ||
        all.contains("pas de taches disponibles") ||
        all.contains("aucune tâche pour le moment") ||
        all.contains("aucune tache pour le moment") ||
        all.contains("no tasks available") ->
        "Aucune tâche disponible sur pr.social — actualisation auto…"
      all.contains("verify you are human") ||
        all.contains("vérifiez que vous êtes humain") ||
        all.contains("verifiez que vous etes humain") ||
        all.contains("checking your browser") ->
        "Vérification Cloudflare sur pr.social en cours…"
      (all.contains("mot de passe") || all.contains("password") || all.contains("se connecter à votre compte") || all.contains("log in to your account")) &&
        (all.contains("se connecter") || all.contains("connexion") || all.contains("sign in") || all.contains("log in")) ->
        "Session pr.social expirée — reconnectez-vous sur pr.social"
      else -> null
    }
  }

  fun findDismissableBrowserBanner(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): ScreenDecision.DismissBrowserBanner? {
    val all = nodes.joinToString(" ") { it.normalizedLabel() }
    val hasRestorePrompt =
      all.contains("restaurer les pages") || all.contains("restore pages")
    val hasNotifPrompt =
      all.contains("souhaite vous envoyer des notifications") ||
        all.contains("wants to send notifications") ||
        all.contains("autoriser les notifications")
    if (!hasRestorePrompt && !hasNotifPrompt) return null

    val nodeMap = nodes.associateBy { it.id }
    val btn =
      nodes
        .filter { node ->
          val l = node.normalizedLabel()
          val allowed =
            if (hasRestorePrompt) {
              l == "fermer" || l == "close" || l == "×" || l == "✕" || l == "x" || l == "non" || l == "ignorer"
            } else {
              l == "bloquer" ||
                l == "block" ||
                l == "ne pas autoriser" ||
                l == "don't allow" ||
                l == "plus tard" ||
                l == "pas maintenant" ||
                l == "non merci" ||
                l == "fermer"
            }
          allowed &&
            node.bounds.height >= (screenHeight * 0.010f).toInt().coerceAtLeast(12) &&
            node.bounds.width <= (screenWidth * 0.60f).toInt()
        }
        .map { matched ->
          var target = matched
          var parentId = matched.parentId
          var hops = 0
          while (parentId != null && hops < 2) {
            val parent = nodeMap[parentId] ?: break
            if (parent.isClickable && parent.bounds.width <= (screenWidth * 0.60f).toInt()) {
              target = parent
              break
            }
            parentId = parent.parentId
            hops++
          }
          target
        }
        .maxByOrNull { if (it.isClickable) 100 else 10 } ?: return null

    return ScreenDecision.DismissBrowserBanner(
      node = btn,
      tapX = btn.bounds.centerX,
      tapY = btn.bounds.centerY,
      label = btn.text ?: btn.contentDescription ?: "Fermer",
    )
  }

  data class ActiveTaskBannerState(
    val hasBanner: Boolean,
    val isNonInstagram: Boolean,
    val bannerBottom: Int?,
  )

  fun inspectActiveTaskBanner(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
  ): ActiveTaskBannerState {
    val bannerMinTop = (screenHeight * 0.06f).toInt()
    val bannerMaxBottom = (screenHeight * 0.38f).toInt()
    val bannerNode =
      nodes
        .filter { node ->
          val l = node.normalizedLabel()
          (l.contains("tâche en cours") || l.contains("tache en cours")) &&
            node.bounds.top in bannerMinTop..bannerMaxBottom
        }
        .minByOrNull { it.bounds.top }
        ?: return ActiveTaskBannerState(hasBanner = false, isNonInstagram = false, bannerBottom = null)

    val rowBandTop = maxOf(bannerMinTop, bannerNode.bounds.top - (screenHeight * 0.03f).toInt())
    val rowBandBottom = minOf(bannerMaxBottom, bannerNode.bounds.bottom + (screenHeight * 0.09f).toInt())
    val isNonIg =
      nodes.any { node ->
        val l = node.normalizedLabel()
        node.bounds.top in rowBandTop..rowBandBottom &&
          containsNonInstagramTaskKeyword(l)
      }
    return ActiveTaskBannerState(
      hasBanner = true,
      isNonInstagram = isNonIg,
      bannerBottom = rowBandBottom,
    )
  }

  private fun isContinueButtonLabel(l: String): Boolean =
    l == "continuer" ||
      l == "continue" ||
      l.startsWith("continuer ") ||
      l.startsWith("continue ") ||
      (l.startsWith("continu") && l.length <= 11)

  fun findResumeActiveTaskButton(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): UiNodeSnapshot? {
    val banner = inspectActiveTaskBanner(nodes, screenHeight)
    if (!banner.hasBanner || banner.isNonInstagram) return null

    val bannerMinTop = (screenHeight * 0.06f).toInt()
    val bannerMaxBottom = banner.bannerBottom ?: (screenHeight * 0.38f).toInt()
    val nodeMap = nodes.associateBy { it.id }

    return nodes
      .filter { node ->
        val l = node.normalizedLabel()
        isContinueButtonLabel(l) &&
          node.bounds.top in bannerMinTop..bannerMaxBottom &&
          node.bounds.left >= (screenWidth * 0.45f).toInt() &&
          node.bounds.height >= (screenHeight * 0.010f).toInt().coerceAtLeast(12)
      }
      .map { matched ->
        var target = matched
        var parentId = matched.parentId
        var hops = 0
        while (parentId != null && hops < 3) {
          val parent = nodeMap[parentId] ?: break
          if (
            parent.isClickable &&
              parent.bounds.left >= (screenWidth * 0.45f).toInt() &&
              parent.bounds.top >= bannerMinTop &&
              parent.bounds.bottom <= bannerMaxBottom &&
              parent.bounds.width >= (screenWidth * 0.12f).toInt() &&
              parent.bounds.height <= (screenHeight * 0.10f).toInt()
          ) {
            target = parent
            break
          }
          parentId = parent.parentId
          hops++
        }
        target
      }
      .maxByOrNull { if (it.isClickable) 100 else 10 }
  }

  private fun findTopSubscriptionTaskNode(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
    activeBannerBottom: Int? = null,
  ): UiNodeSnapshot? {
    val minHeight = (screenHeight * 0.008f).toInt().coerceAtLeast(12)
    val maxHeight = (screenHeight * 0.20f).toInt()
    val minRowTop = maxOf((screenHeight * 0.14f).toInt(), activeBannerBottom ?: 0)
    val bottomNavTop =
      nodes
        .filter { node ->
          val l = node.normalizedLabel()
          node.bounds.top >= (screenHeight * 0.72f).toInt() &&
            (l == "accueil" || l == "mes tâches" || l == "mes taches" || l == "portefeuille")
        }
        .minOfOrNull { it.bounds.top }
    val maxRowBottom =
      minOf(
        (screenHeight * 0.85f).toInt(),
        bottomNavTop?.minus((screenHeight * 0.004f).toInt()) ?: (screenHeight * 0.85f).toInt(),
      )
    val nodeMap = nodes.associateBy { it.id }
    val matched =
      nodes
        .filter { node ->
          val label = node.normalizedLabel()
          val prefix = "abonnement sur instagram"
          val isExactIgFollow =
            (label == prefix ||
              (label.startsWith(prefix) && label.length > prefix.length && !label[prefix.length].isLetter())) &&
              !containsNonInstagramTaskKeyword(label) &&
              !label.contains("tâche en cours") &&
              !label.contains("tache en cours") &&
              !label.contains("continuer") &&
              !label.contains("tâches") &&
              !label.contains("taches") &&
              !label.contains("type") &&
              !label.contains("tri")
          isExactIgFollow &&
            node.bounds.top >= minRowTop &&
            node.bounds.bottom <= maxRowBottom &&
            node.bounds.height in minHeight..maxHeight
        }
        .minByOrNull { it.bounds.top }
        ?: return null

    if (matched.isClickable) return matched

    var target = matched
    var parentId = matched.parentId
    var hops = 0
    while (parentId != null && hops < 4) {
      val parent = nodeMap[parentId] ?: break
      val pLabel = parent.normalizedLabel()
      if (
        parent.isClickable &&
          parent.bounds.height in minHeight..maxHeight &&
          parent.bounds.top >= minRowTop &&
          parent.bounds.bottom <= maxRowBottom &&
          !pLabel.contains("tâche en cours") &&
          !pLabel.contains("tache en cours") &&
          !pLabel.contains("autres réseaux") &&
          !pLabel.contains("autres reseaux")
      ) {
        target = parent
        break
      }
      parentId = parent.parentId
      hops++
    }
    return target
  }

  private val inlineAtHandleRegex = Regex("""(?:^|\s)(@[a-zA-Z0-9._]{2,35})(?:\s|$)""")

  fun extractOwnCompteHandle(nodes: List<UiNodeSnapshot>, screenHeight: Int): String? {
    val compteLabelNodes =
      nodes.filter { node ->
        val l = node.normalizedLabel()
        (l == "compte" || l == "account" || l.startsWith("compte ")) &&
          node.bounds.top in (screenHeight * 0.16f).toInt()..(screenHeight * 0.62f).toInt()
      }
    if (compteLabelNodes.isEmpty()) return null
    return nodes
      .asSequence()
      .filter { node ->
        compteLabelNodes.any { compte ->
          node.bounds.top >= compte.bounds.top &&
            node.bounds.top <= compte.bounds.bottom + (screenHeight * 0.09f).toInt() &&
            abs(node.bounds.centerX - compte.bounds.centerX) <= 320
        }
      }
      .mapNotNull { node ->
        val raw = node.text?.trim() ?: return@mapNotNull null
        when {
          raw.startsWith("@") && raw.length in 3..40 && !raw.contains(" ") -> raw
          raw.contains("@") -> inlineAtHandleRegex.find(raw)?.groupValues?.getOrNull(1)
          else -> null
        }
      }
      .firstOrNull()
  }

  fun extractTargetHandle(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
    knownOwnCompteHandle: String? = null,
  ): String? {
    val compteLabelNodes =
      nodes.filter { node ->
        val l = node.normalizedLabel()
        (l == "compte" || l == "account" || l.startsWith("compte ")) &&
          node.bounds.top in (screenHeight * 0.16f).toInt()..(screenHeight * 0.62f).toInt()
      }

    fun isUnderCompteColumn(node: UiNodeSnapshot): Boolean {
      val rawNorm = node.normalizedText()
      val ownClean = knownOwnCompteHandle?.trim()?.removePrefix("@")?.lowercase()
      if (!ownClean.isNullOrEmpty() &&
        (rawNorm == ownClean || rawNorm == "@$ownClean" || rawNorm.contains("@$ownClean"))
      ) {
        return true
      }
      if (compteLabelNodes.isEmpty()) return false
      return compteLabelNodes.any { compte ->
        node.bounds.top >= compte.bounds.top &&
          node.bounds.top <= compte.bounds.bottom + (screenHeight * 0.09f).toInt() &&
          abs(node.bounds.centerX - compte.bounds.centerX) <= 320
      }
    }

    val minY = (screenHeight * 0.15f).toInt()
    val maxY = (screenHeight * 0.58f).toInt()

    val directHandle =
      nodes
        .asSequence()
        .filter { it.bounds.top in minY..maxY && !isUnderCompteColumn(it) }
        .mapNotNull { node ->
          val raw = node.text?.trim() ?: return@mapNotNull null
          when {
            raw.startsWith("@") && raw.length in 3..40 && !raw.contains(" ") -> raw
            raw.contains("@") -> inlineAtHandleRegex.find(raw)?.groupValues?.getOrNull(1)
            else -> null
          }
        }
        .firstOrNull()
    if (directHandle != null) return directHandle

    return nodes
      .asSequence()
      .filter { it.bounds.top in minY..maxY }
      .mapNotNull { node ->
        val raw = normalize(node.text ?: node.contentDescription)
        if (!raw.contains("instagram.com/")) return@mapNotNull null
        val slug =
          raw.substringAfter("instagram.com/")
            .substringBefore("?")
            .substringBefore("/")
            .removePrefix("@")
            .trim()
        if (slug.length >= 2 && !slug.contains("...") && !slug.contains("…") && slug !in nonHandleUiTokens) {
          "@$slug"
        } else {
          null
        }
      }
      .firstOrNull()
  }

  private val rewardRegex = Regex("""(?:\$\s*([0-9]+(?:[.,][0-9]{1,5})?)|([0-9]+(?:[.,][0-9]{1,5})?)\s*\$)""")
  private val decimalRewardNoDollarRegex = Regex("""(?:^|\s|[sS])([0-9]+[.,][0-9]{3,5})(?:\s|$)""")

  private data class RewardCandidate(
    val value: Double,
    val score: Int,
  )

  fun extractRewardUsd(nodes: List<UiNodeSnapshot>, screenHeight: Int): Double? {
    val rewardAnchorNodes =
      nodes.filter {
        val l = it.normalizedLabel()
        (l.contains("récompense") || l.contains("recompense") || l.contains("reward")) &&
          it.bounds.top >= (screenHeight * 0.25f).toInt()
      }

    val modalTopAnchor =
      nodes
        .filter {
          val l = it.normalizedLabel()
          (l.contains("confirmez votre abonnement") ||
            l.contains("le lien apparaît une fois") ||
            l.contains("le lien apparait une fois") ||
            l.contains("places restantes") ||
            l.contains("récompense") ||
            l.contains("recompense") ||
            (l.startsWith("@") && !l.contains(" "))) &&
            it.bounds.top >= (screenHeight * 0.22f).toInt() &&
            it.bounds.bottom <= (screenHeight * 0.78f).toInt()
        }
        .minOfOrNull { it.bounds.top }

    val modalBottomAnchor =
      nodes
        .filter {
          val l = it.normalizedLabel()
          isStartActionLabel(l) ||
            isVerifyActionLabel(l) ||
            l.contains("annuler la tâche") ||
            l.contains("annuler la tache")
        }
        .maxOfOrNull { it.bounds.bottom }

    val minTop =
      maxOf(
        (screenHeight * 0.28f).toInt(),
        (modalTopAnchor ?: (screenHeight * 0.34f).toInt()) - (screenHeight * 0.04f).toInt(),
      )
    val maxBottom =
      (modalBottomAnchor ?: (screenHeight * 0.94f).toInt()) + (screenHeight * 0.02f).toInt()

    val candidates =
      nodes
        .filter { it.bounds.top in minTop..maxBottom }
        .mapNotNull { node ->
          val raw = node.text ?: node.contentDescription ?: return@mapNotNull null
          val l = normalize(raw)
          if (
            l.contains("solde") ||
              l.contains("balance") ||
              l.contains("retrait") ||
              l.contains("withdraw") ||
              l.contains("minimum") ||
              l.contains("portefeuille") ||
              l.contains("wallet") ||
              l.contains("gagné") ||
              l.contains("gagne") ||
              l.contains("earned") ||
              l.contains("total") ||
              l.contains("historique")
          ) {
            return@mapNotNull null
          }

          val isOnStartBtn = isStartActionLabel(l) || l.contains("commencer")
          val sameNodeHasReward =
            l.contains("récompense") || l.contains("recompense") || l.contains("reward")
          val nearRewardAnchor =
            rewardAnchorNodes.any { anchor ->
              abs(node.bounds.centerY - anchor.bounds.centerY) <= (screenHeight * 0.07f).toInt() ||
                node.bounds.top in anchor.bounds.top..(anchor.bounds.bottom + (screenHeight * 0.07f).toInt())
            }
          val isExplicitlyTagged = isOnStartBtn || sameNodeHasReward || nearRewardAnchor

          val match =
            rewardRegex.find(raw)
              ?: if (isExplicitlyTagged) decimalRewardNoDollarRegex.find(raw) else null
          val rawNum =
            match?.let { m ->
              val g1 = m.groupValues.getOrElse(1) { "" }
              val g2 = m.groupValues.getOrElse(2) { "" }
              g1.ifEmpty { g2 }
            } ?: return@mapNotNull null
          val numStr = rawNum.replace(',', '.')
          val value = numStr.toDoubleOrNull() ?: return@mapNotNull null

          val maxAllowed = if (isExplicitlyTagged) 1.0 else 0.25
          if (value !in 0.0001..maxAllowed) return@mapNotNull null

          var score = 0
          if (isOnStartBtn) score += 1000
          if (sameNodeHasReward) score += 700
          if (nearRewardAnchor) score += 500
          if (modalTopAnchor != null && node.bounds.top >= modalTopAnchor) score += 200
          if (node.bounds.top >= (screenHeight * 0.42f).toInt()) score += 100
          val fracDigits = numStr.substringAfter('.', "").length
          if (fracDigits >= 3) score += 80
          if (l.contains("abonnement sur instagram")) score -= 300

          RewardCandidate(value = value, score = score)
        }

    return candidates.maxByOrNull { it.score }?.value
  }

  private fun findOpenInInstagramPrompt(
    packageName: String,
    nodes: List<UiNodeSnapshot>,
    hasFollowedCurrentTask: Boolean,
    preferInstagramLite: Boolean,
    screenHeight: Int,
  ): ScreenDecision.TapOpenInInstagramPrompt? {
    if (hasFollowedCurrentTask) return null
    val hasOcrResolverMarkers =
      !hasPrSocialModalMarkers(nodes) &&
        nodes.any { node ->
          val l = node.normalizedLabel()
          l == "ouvrir avec" ||
            l.startsWith("ouvrir avec ") ||
            l == "open with" ||
            l.startsWith("open with ") ||
            l == "une seule fois" ||
            l == "cette fois seulement" ||
            l == "just once" ||
            l == "this time only" ||
            (l == "toujours" && nodes.any { it.normalizedLabel().contains("instagram") })
        }
    val isResolver =
      hasOcrResolverMarkers ||
        packageName == "android" ||
        packageName == "com.android.intentresolver" ||
        packageName == "com.huawei.android.internal.app" ||
        packageName == "com.miui.resolver" ||
        packageName.contains("resolver", ignoreCase = true) ||
        packageName.contains("chooser", ignoreCase = true)
    val isBrowser = packageName in AutomationConfig.SUPPORTED_BROWSER_PACKAGES
    if (!isResolver && !isBrowser) return null

    val hasExplicitLeaveBrowserDialog =
      nodes.any {
        val l = it.normalizedLabel()
        val isMobileWebAppPromo =
          l.contains("l'application") || l.contains("l’application") || l.contains("use the instagram app")
        !isMobileWebAppPromo &&
          (l.contains("quitter brave") ||
            l.contains("quitter chrome") ||
            l.contains("quitter le navigateur") ||
            l.contains("leave brave") ||
            l.contains("leave chrome") ||
            l.contains("application externe") ||
            l.contains("external app") ||
            l.contains("ouvrir dans instagram") ||
            l == "ouvrir dans l'app" ||
            l == "ouvrir dans l’app" ||
            l.contains("ouvrir avec instagram") ||
            l.contains("continuer vers instagram") ||
            l.contains("open in instagram") ||
            l == "open in app" ||
            l.contains("souhaitez-vous ouvrir") ||
            l.contains("veut ouvrir"))
      }
    if (!isResolver && !hasExplicitLeaveBrowserDialog) {
      if (hasPrSocialModalMarkers(nodes)) return null
    }

    val nodeMap = nodes.associateBy { it.id }

    fun promoteToPromptContainer(matched: UiNodeSnapshot): UiNodeSnapshot {
      var target = matched
      var parentId = matched.parentId
      var hops = 0
      while (parentId != null && hops < 3) {
        val parent = nodeMap[parentId] ?: break
        if (parent.isClickable && parent.bounds.height in 14..(screenHeight * 0.22f).toInt()) {
          target = parent
          break
        }
        parentId = parent.parentId
        hops++
      }
      return target
    }

    // If user chose Instagram Lite in the resolver dialog ("Ouvrir avec")
    if (isResolver && preferInstagramLite) {
      val liteMatch =
        nodes.firstOrNull { node ->
          val l = node.normalizedLabel()
          l.contains("instagram lite") &&
            !l.contains("installer") &&
            !l.contains("télécharger") &&
            node.bounds.height >= (screenHeight * 0.010f).toInt().coerceAtLeast(14)
        }
      if (liteMatch != null) {
        val liteTarget = promoteToPromptContainer(liteMatch)
        return ScreenDecision.TapOpenInInstagramPrompt(
          node = liteTarget,
          tapX = liteTarget.bounds.centerX,
          tapY = liteTarget.bounds.centerY,
          promptLabel = "Instagram Lite",
        )
      }
    }

    val hasExplicitInstagramPrompt =
      if (isResolver) {
        nodes.any { it.normalizedLabel().contains("instagram") }
      } else {
        hasExplicitLeaveBrowserDialog
      }
    if (!hasExplicitInstagramPrompt) return null

    val minHeight = (screenHeight * 0.010f).toInt().coerceAtLeast(14)
    val candidates =
      nodes.mapNotNull { node ->
        val l = node.normalizedLabel()
        val forbidden =
          l.contains("lite") ||
            l.contains("installer") ||
            l.contains("télécharger") ||
            l.contains("telecharger") ||
            l.contains("annuler") ||
            l.contains("plus tard") ||
            l.contains("jamais") ||
            l.contains("rester") ||
            l.contains("cancel")
        val allowed =
          l == "une seule fois" ||
            l == "just once" ||
            l == "cette fois seulement" ||
            l == "uniquement cette fois" ||
            l == "this time only" ||
            l == "ouvrir" ||
            l == "continuer" ||
            l == "ouvrir l'app" ||
            l == "ouvrir dans l'app" ||
            l == "ouvrir dans instagram" ||
            l == "open" ||
            (isResolver && (l == "toujours" || l == "always"))
        if (!allowed || forbidden || node.bounds.height < minHeight) return@mapNotNull null
        val target = promoteToPromptContainer(node)
        val label = node.text ?: node.contentDescription ?: target.text ?: target.contentDescription ?: "Ouvrir Instagram"
        Triple(target, l, label)
      }

    // Prefer "Une seule fois" / "Ouvrir" / "Continuer" over "Toujours" when both exist, preferring clickable targets
    val best =
      candidates.maxByOrNull { (target, l, _) ->
        val clickableBonus = if (target.isClickable) 1000 else 0
        val labelScore =
          when {
            l == "une seule fois" || l == "just once" || l == "cette fois seulement" || l == "uniquement cette fois" || l == "this time only" -> 200
            l == "ouvrir" || l == "continuer" || l == "open" || l == "ouvrir l'app" || l == "ouvrir dans l'app" || l == "ouvrir dans instagram" -> 150
            else -> 50
          }
        clickableBonus + labelScore
      } ?: return null

    return ScreenDecision.TapOpenInInstagramPrompt(
      node = best.first,
      tapX = best.first.bounds.centerX,
      tapY = best.first.bounds.centerY,
      promptLabel = best.third,
    )
  }

  private fun detectInstagramUnfollowCancelModal(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
  ): ScreenDecision.TapCancelUnfollowModal? {
    val hasUnfollowPrompt =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("se désabonner") ||
          l.contains("se desabonner") ||
          l.contains("ne plus suivre") ||
          l.contains("arrêter de suivre") ||
          l.contains("arreter de suivre") ||
          (l.startsWith("unfollow ") && l.length <= 60) ||
          l.contains("unfollow @")
      }
    if (!hasUnfollowPrompt) return null

    val cancelNode =
      nodes.firstOrNull { node ->
        val l = node.normalizedLabel()
        (l == "annuler" || l == "cancel") &&
          node.bounds.top >= (screenHeight * 0.25f).toInt() &&
          node.bounds.height >= (screenHeight * 0.012f).toInt().coerceAtLeast(16)
      } ?: return null

    return ScreenDecision.TapCancelUnfollowModal(
      node = cancelNode,
      tapX = cancelNode.bounds.centerX,
      tapY = cancelNode.bounds.centerY,
    )
  }

  private fun detectDismissableInstagramPopup(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
  ): ScreenDecision.DismissInstagramPopup? {
    val all = nodes.joinToString(" ") { it.normalizedLabel() }
    val isPopupContext =
      all.contains("notifications") ||
        all.contains("cookies") ||
        all.contains("enregistrer vos infos") ||
        all.contains("save your login") ||
        all.contains("synchroniser vos contacts") ||
        all.contains("sync contacts") ||
        all.contains("utiliser l'application") ||
        all.contains("use the app")

    if (!isPopupContext) return null

    val dismissButton =
      nodes.firstOrNull { node ->
        val l = node.normalizedLabel()
        val matches =
          l == "plus tard" ||
            l == "pas maintenant" ||
            l == "not now" ||
            l == "ignorer" ||
            l == "skip" ||
            l == "refuser les cookies facultatifs" ||
            l == "decline optional cookies" ||
            l == "autoriser tous les cookies" ||
            l == "allow all cookies" ||
            l == "continuer sur le web" ||
            l == "continue on web"
        matches &&
          node.bounds.top >= (screenHeight * 0.20f).toInt() &&
          node.bounds.height >= (screenHeight * 0.012f).toInt().coerceAtLeast(16)
      } ?: return null

    return ScreenDecision.DismissInstagramPopup(
      node = dismissButton,
      tapX = dismissButton.bounds.centerX,
      tapY = dismissButton.bounds.centerY,
      label = dismissButton.text ?: dismissButton.contentDescription ?: "Plus tard",
    )
  }

  private fun detectUnavailableInstagramProfile(nodes: List<UiNodeSnapshot>): String? {
    val all = nodes.joinToString(" ") { it.normalizedLabel() }
    return when {
      all.contains("cette page n'est malheureusement pas disponible") ||
        all.contains("cette page n’est malheureusement pas disponible") ||
        all.contains("sorry, this page isn't available") ||
        all.contains("sorry, this page isn’t available") ||
        all.contains("page introuvable") ||
        all.contains("utilisateur introuvable") ||
        all.contains("user not found") ||
        all.contains("profil introuvable") ||
        all.contains("le lien que vous avez suivi est peut-être rompu") ||
        all.contains("le lien que vous avez suivi est peut-etre rompu") ->
        "Page ou profil Instagram indisponible."
      else -> null
    }
  }

  private fun detectInstagramAlert(nodes: List<UiNodeSnapshot>): String? {
    val all = nodes.joinToString(" ") { it.normalizedLabel() }
    return when {
      all.contains("action bloquée") || all.contains("action blocked") ->
        "Alerte Instagram : action bloquée temporairement — pause de sécurité."
      all.contains("nous limitons la fréquence") ||
        all.contains("réessayer plus tard") ||
        all.contains("try again later") ->
        "Limite Instagram détectée (« Réessayer plus tard ») — pause de sécurité."
      all.contains("connectez-vous à instagram") ||
        all.contains("connectez-vous pour continuer") ||
        all.contains("log in to continue") ->
        "Session Instagram déconnectée — reconnecte-toi sur Instagram."
      else -> null
    }
  }
}
