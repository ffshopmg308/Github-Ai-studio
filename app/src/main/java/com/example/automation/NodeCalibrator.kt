package com.example.automation

import kotlin.math.abs

sealed class ScreenDecision {
  data class NavigateToTasksUrl(val urlBarNode: UiNodeSnapshot?) : ScreenDecision()

  data class TapSubscriptionTask(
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

  data class TapVerifySubscription(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

  data class WaitAndTapNextTask(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

  data class TapNextTaskImmediate(
    val node: UiNodeSnapshot,
    val tapX: Int,
    val tapY: Int,
  ) : ScreenDecision()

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

    if (visibleNodes.isEmpty()) {
      return ScreenDecision.WaitingForScreen("Fenêtre vide, attente du rendu…")
    }

    val isInstagramApp = packageName == AutomationConfig.INSTAGRAM_PACKAGE
    val inInstagramBrowserTab =
      packageName in AutomationConfig.SUPPORTED_BROWSER_PACKAGES &&
        visibleNodes.any {
          it.bounds.top < (screenHeight * 0.16f).toInt() &&
            (it.normalizedText().contains("instagram.com") || it.normalizedText().contains("ig.me"))
        }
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
          l.endsWith("suivi(e)s")
      }
    val hasProfileActions =
      visibleNodes.any {
        val l = it.normalizedLabel()
        l == "contacter" ||
          l == "envoyer un message" ||
          l.contains("suggestions pour vous")
      }
    val looksLikeInstagramProfile =
      isInstagramApp ||
        (hasPublications && hasFollowersOrFollowing) ||
        (inInstagramBrowserTab && (hasPublications || hasFollowersOrFollowing || hasProfileActions))

    if (looksLikeInstagramProfile) {
      return analyzeInstagramProfile(visibleNodes, screenWidth, screenHeight)
    }

    findOpenInInstagramPrompt(packageName, visibleNodes, hasFollowedCurrentTask)?.let {
      return it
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
      )
    }

    return ScreenDecision.WaitingForScreen("En attente de Chrome ou Instagram ($packageName)…")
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
            t == "voir tout" ||
            t == "comptes similaires" ||
            t.startsWith("suggested")
        }
        .minOfOrNull { it.bounds.top } ?: Int.MAX_VALUE

    val statsBottom =
      nodes
        .filter {
          val t = it.normalizedText()
          t == "publications" ||
            t.endsWith("publications") ||
            t == "followers" ||
            t.endsWith("followers") ||
            t == "posts" ||
            t == "suivi(e)s" ||
            t.endsWith("suivi(e)s")
        }
        .maxOfOrNull { it.bounds.bottom } ?: (screenHeight * 0.18f).toInt()

    val minFollowTop =
      (statsBottom - (screenHeight * 0.015f).toInt()).coerceAtLeast((screenHeight * 0.16f).toInt())
    val maxFollowBottom = minOf((screenHeight * 0.72f).toInt(), suggestionsTop)

    val messageRowNodes =
      nodes.filter {
        val label = it.normalizedLabel()
        (label == "envoyer un message" ||
          label == "message" ||
          label == "contacter" ||
          label == "e-mail") &&
          it.bounds.top >= minFollowTop &&
          it.bounds.bottom <= maxFollowBottom
      }

    // Step 6 FIRST: Has "Suivre" already become "Suivi(e)" / "Suivi(e) v"?
    val followedNode =
      nodes
        .filter { node ->
          val t = node.normalizedText()
          val d = node.normalizedDesc()
          val matchesFollowed = isFollowedButtonLabel(t) || isFollowedButtonLabel(d)
          val minWidth =
            if (node.className == "ocr.Line") (screenWidth * 0.055f).toInt()
            else (screenWidth * 0.14f).toInt()
          matchesFollowed &&
            node.bounds.top >= minFollowTop &&
            node.bounds.bottom <= maxFollowBottom &&
            node.bounds.left < (screenWidth * 0.62f).toInt() &&
            node.bounds.width >= minWidth &&
            node.bounds.height >= 28
        }
        .maxByOrNull { scoreProfileHeaderButton(it, messageRowNodes, screenWidth) }

    if (followedNode != null) {
      return ScreenDecision.FollowVerified(
        matchedLabel = followedNode.text ?: followedNode.contentDescription ?: "Suivi(e)"
      )
    }

    // Step 5: Locate primary profile "Suivre" button (strictly above Suggestions)
    val followCandidates =
      nodes.filter { node ->
        val t = node.normalizedText()
        val d = node.normalizedDesc()
        val isFollowText =
          t == "suivre" ||
            t == "follow" ||
            t == "s'abonner" ||
            t == "suivre en retour" ||
            t == "follow back" ||
            d == "suivre" ||
            d == "follow" ||
            d == "s'abonner"
        val minWidth =
          if (node.className == "ocr.Line") (screenWidth * 0.055f).toInt()
          else (screenWidth * 0.14f).toInt()

        isFollowText &&
          node.bounds.top >= minFollowTop &&
          node.bounds.bottom <= maxFollowBottom &&
          node.bounds.left < (screenWidth * 0.62f).toInt() &&
          node.bounds.width >= minWidth &&
          node.bounds.height >= 28
      }

    val bestFollow =
      followCandidates.maxByOrNull { scoreProfileHeaderButton(it, messageRowNodes, screenWidth) }

    if (bestFollow != null) {
      val confidence = scoreProfileHeaderButton(bestFollow, messageRowNodes, screenWidth)
      return ScreenDecision.TapFollowButton(
        node = bestFollow,
        tapX = bestFollow.bounds.centerX,
        tapY = bestFollow.bounds.centerY,
        confidence = confidence,
      )
    }

    detectInstagramAlert(nodes)?.let { alertReason ->
      return ScreenDecision.AlertInstagramBlockedOrLogin(alertReason)
    }

    return ScreenDecision.WaitingForScreen("Bouton « Suivre » du profil non encore visible…")
  }

  private fun isFollowedButtonLabel(normalized: String): Boolean {
    if (normalized.isEmpty()) return false
    if (normalized == "suivi(e)s" || normalized.endsWith("suivi(e)s")) return false
    return normalized.startsWith("suivi(e)") ||
      normalized == "suivie" ||
      normalized.startsWith("suivie ") ||
      normalized == "suivi" ||
      normalized.startsWith("suivi ") ||
      normalized == "following" ||
      normalized.startsWith("following ") ||
      normalized.startsWith("demandé(e)") ||
      normalized.startsWith("demande(e)") ||
      normalized == "abonné(e)" ||
      normalized == "abonne(e)" ||
      normalized == "requested"
  }

  private fun scoreProfileHeaderButton(
    candidate: UiNodeSnapshot,
    messageRowNodes: List<UiNodeSnapshot>,
    screenWidth: Int,
  ): Int {
    var score = 50
    if (candidate.isClickable) score += 25
    if (candidate.bounds.left < (screenWidth * 0.48f).toInt()) score += 40
    if (candidate.bounds.width >= (screenWidth * 0.55f).toInt()) score += 80
    val alignedWithMessage =
      messageRowNodes.any { msg ->
        abs(candidate.bounds.centerY - msg.bounds.centerY) <= maxOf(candidate.bounds.height, 48)
      }
    if (alignedWithMessage) score += 150
    score -= (candidate.bounds.top / 20)
    return score
  }

  private fun analyzeBrowserScreen(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
  ): ScreenDecision {
    val urlBar =
      nodes.firstOrNull {
        val id = it.viewIdResourceName.orEmpty()
        (id.endsWith("url_bar") || id.endsWith("omnibox_text_input") || id.endsWith("location_bar")) &&
          it.bounds.top < (screenHeight * 0.20f).toInt()
      }

    val urlText = urlBar?.normalizedText().orEmpty()
    val isOnInstagramDomain =
      urlText.contains("instagram.com") ||
        urlText.contains("ig.me") ||
        urlText.contains("l.instagram") ||
        nodes.any {
          it.bounds.top < (screenHeight * 0.16f).toInt() &&
            (it.normalizedText().contains("instagram.com") ||
              it.normalizedText().contains("ig.me"))
        }

    // While loading an Instagram link inside Brave/Chrome (before Follow is done), NEVER redirect back to pr.social!
    if (isOnInstagramDomain && !hasFollowedCurrentTask) {
      return ScreenDecision.WaitingForScreen("Ouverture d'Instagram en cours…")
    }

    val hasPrSocialContent =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("abonnement sur instagram") ||
          l.contains("vérifier mon abonnement") ||
          l.contains("verifier mon abonnement") ||
          l.contains("tâche suivante") ||
          l.contains("tache suivante") ||
          l.contains("toutes les places sont prises") ||
          l.contains("ouvrez le profil et suivez-le") ||
          l.contains("confirmez votre abonnement") ||
          l.contains("places restantes") ||
          l.contains("le lien apparaît une fois") ||
          isStartActionLabel(l) ||
          l.contains("les mieux payées") ||
          l.contains("pr.social") ||
          l.contains(".social/tasks")
      }

    if (urlText.isNotEmpty() && !urlText.contains("pr.social") && !hasPrSocialContent) {
      return ScreenDecision.NavigateToTasksUrl(urlBar)
    }

    val targetHandle = extractTargetHandle(nodes, screenHeight)
    val rewardUsd = extractRewardUsd(nodes, screenHeight)

    // 1. Special Case: "Toutes les places sont prises" -> Click "Tâche suivante" immediately
    val hasNoSpots =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("toutes les places sont prises") ||
          l.contains("quelqu'un vient de prendre la dernière place") ||
          l.contains("quelqu’un vient de prendre la dernière place")
      }

    val nextTaskButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight) { label ->
        label.contains("tâche suivante") || label.contains("tache suivante")
      }

    if (hasNoSpots && nextTaskButton != null) {
      return ScreenDecision.TapNextTaskImmediate(
        node = nextTaskButton,
        tapX = nextTaskButton.bounds.centerX,
        tapY = nextTaskButton.bounds.centerY,
      )
    }

    // 2. Step 8: "En vérification" + "Tâche suivante" -> Wait 5s then click "Tâche suivante"
    val verifyButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight) { label ->
        label.contains("vérifier mon abonnement") || label.contains("verifier mon abonnement")
      }

    val isVerificationSubmitted =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("en vérification") || l.contains("la vérification prend généralement")
      }

    if ((isVerificationSubmitted || verifyButton == null) && nextTaskButton != null) {
      return ScreenDecision.WaitAndTapNextTask(
        node = nextTaskButton,
        tapX = nextTaskButton.bounds.centerX,
        tapY = nextTaskButton.bounds.centerY,
      )
    }

    // 3. Step 4 / Step 7: Active task modal ("Vérifier mon abonnement" is visible)
    if (verifyButton != null) {
      if (!hasFollowedCurrentTask) {
        val linkNode = findProfileLinkNode(nodes, screenWidth, screenHeight)
        if (linkNode != null) {
          val calibratedX =
            minOf(
              linkNode.bounds.centerX,
              linkNode.bounds.left + (linkNode.bounds.width * 0.35f).toInt(),
            )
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
      return ScreenDecision.TapVerifySubscription(
        node = verifyButton,
        tapX = verifyButton.bounds.centerX,
        tapY = verifyButton.bounds.centerY,
      )
    }

    // 4. Step 3: Task preview modal ("Commencer · $0.0043" or "Commencer")
    val startButton =
      findPrimaryActionButton(nodes, screenWidth, screenHeight) { label ->
        isStartActionLabel(label)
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

    // 5. Step 2: Task List on pr.social/tasks ("Abonnement sur Instagram")
    val taskRow = findTopSubscriptionTaskNode(nodes, screenHeight)
    if (taskRow != null) {
      return ScreenDecision.TapSubscriptionTask(
        node = taskRow,
        tapX = taskRow.bounds.centerX,
        tapY = taskRow.bounds.centerY,
      )
    }

    if (!hasPrSocialContent) {
      return ScreenDecision.NavigateToTasksUrl(urlBar)
    }

    return ScreenDecision.WaitingForScreen("Chargement de pr.social/tasks…")
  }

  private fun isStartActionLabel(label: String): Boolean {
    if (label.isEmpty() || label.contains("commencée")) return false
    return label == "commencer" ||
      label.startsWith("commencer ") ||
      label.startsWith("commencer·") ||
      label.startsWith("commencer•") ||
      label.startsWith("commencer ·")
  }

  private fun findPrimaryActionButton(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
    matcher: (String) -> Boolean,
  ): UiNodeSnapshot? {
    val nodeMap = nodes.associateBy { it.id }

    return nodes
      .filter { node ->
        val label = node.normalizedLabel()
        matcher(label) &&
          node.bounds.top >= (screenHeight * 0.42f).toInt() &&
          node.bounds.bottom <= (screenHeight * 0.94f).toInt() &&
          node.bounds.height >= 20
      }
      .map { matched ->
        // If matched node is an inner span/text inside a full-width clickable button, promote to its button ancestor for accurate center bounds
        var target = matched
        var parentId = matched.parentId
        var hops = 0
        while (parentId != null && hops < 3) {
          val parent = nodeMap[parentId] ?: break
          if (
            parent.isClickable &&
              parent.bounds.width >= (screenWidth * 0.45f).toInt() &&
              parent.bounds.height in 40..(screenHeight * 0.14f).toInt()
          ) {
            target = parent
            break
          }
          parentId = parent.parentId
          hops++
        }
        target
      }
      .maxByOrNull { candidate ->
        var score = 0
        if (candidate.isClickable) score += 100
        if (candidate.bounds.width >= (screenWidth * 0.45f).toInt()) score += 80
        score += candidate.bounds.top / 20
        score
      }
  }

  private fun findProfileLinkNode(
    nodes: List<UiNodeSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
  ): UiNodeSnapshot? {
    return nodes
      .filter { node ->
        val text = node.normalizedText()
        val desc = node.normalizedDesc()
        val combined = "$text $desc"
        (combined.contains("instagram.com") ||
          combined.contains("www.instagram") ||
          combined.contains("instagram.c")) &&
          !combined.contains("abonnement sur instagram") &&
          node.bounds.top >= (screenHeight * 0.30f).toInt() &&
          node.bounds.bottom <= (screenHeight * 0.78f).toInt() &&
          node.bounds.left < (screenWidth * 0.72f).toInt() &&
          node.bounds.height >= 24
      }
      .minByOrNull { it.bounds.width }
  }

  private fun findTopSubscriptionTaskNode(
    nodes: List<UiNodeSnapshot>,
    screenHeight: Int,
  ): UiNodeSnapshot? {
    return nodes
      .filter { node ->
        val label = node.normalizedLabel()
        (label.startsWith("abonnement sur instagram") || label == "abonnement sur instagram") &&
          node.bounds.top >= (screenHeight * 0.22f).toInt() &&
          node.bounds.bottom <= (screenHeight * 0.85f).toInt() &&
          node.bounds.height >= 20
      }
      .minByOrNull { it.bounds.top }
  }

  private fun extractTargetHandle(nodes: List<UiNodeSnapshot>, screenHeight: Int): String? {
    return nodes
      .firstOrNull { node ->
        val t = node.text?.trim().orEmpty()
        t.startsWith("@") &&
          t.length in 3..40 &&
          !t.contains(" ") &&
          node.bounds.top in (screenHeight * 0.25f).toInt()..(screenHeight * 0.55f).toInt()
      }
      ?.text
      ?.trim()
  }

  private val rewardRegex = Regex("""(?:\$\s*([0-9]+(?:[.,][0-9]{1,5})?)|([0-9]+(?:[.,][0-9]{1,5})?)\s*\$)""")

  fun extractRewardUsd(nodes: List<UiNodeSnapshot>, screenHeight: Int): Double? {
    val candidates =
      nodes
        .filter { it.bounds.top >= (screenHeight * 0.30f).toInt() }
        .mapNotNull { node ->
          val raw = node.text ?: node.contentDescription ?: return@mapNotNull null
          val match = rewardRegex.find(raw) ?: return@mapNotNull null
          val numStr = (match.groupValues[1].ifEmpty { match.groupValues[2] }).replace(',', '.')
          val value = numStr.toDoubleOrNull() ?: return@mapNotNull null
          if (value in 0.0001..5.0) value else null
        }
    return candidates.firstOrNull()
  }

  private fun findOpenInInstagramPrompt(
    packageName: String,
    nodes: List<UiNodeSnapshot>,
    hasFollowedCurrentTask: Boolean,
  ): ScreenDecision.TapOpenInInstagramPrompt? {
    if (hasFollowedCurrentTask) return null
    val isResolver =
      packageName == "android" ||
        packageName == "com.android.intentresolver" ||
        packageName == "com.huawei.android.internal.app"
    val isBrowser = packageName in AutomationConfig.SUPPORTED_BROWSER_PACKAGES
    if (!isResolver && !isBrowser) return null

    // Never confuse pr.social task cards with an external app prompt
    val hasPrSocialModal =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("abonnement sur instagram") ||
          l.contains("confirmez votre abonnement") ||
          l.contains("vérifier mon abonnement") ||
          isStartActionLabel(l)
      }
    if (hasPrSocialModal) return null

    val hasExplicitInstagramPrompt =
      nodes.any {
        val l = it.normalizedLabel()
        l.contains("ouvrir dans instagram") ||
          l.contains("ouvrir dans l'application instagram") ||
          l.contains("open in instagram") ||
          l.contains("use the instagram app") ||
          l.contains("quitter brave") ||
          l.contains("quitter chrome") ||
          l.contains("application externe") ||
          (isResolver && l.contains("instagram"))
      }
    if (!hasExplicitInstagramPrompt) return null

    val button =
      nodes.firstOrNull { node ->
        val l = node.normalizedLabel()
        val forbidden =
          l.contains("lite") ||
            l.contains("installer") ||
            l.contains("télécharger") ||
            l.contains("annuler") ||
            l.contains("plus tard") ||
            l.contains("jamais")
        val allowed =
          l == "ouvrir" ||
            l == "continuer" ||
            l == "une seule fois" ||
            l == "just once" ||
            l == "ouvrir l'app" ||
            l == "ouvrir dans l'app" ||
            l == "open"
        allowed && !forbidden && node.isClickable && node.bounds.height >= 24
      } ?: return null

    return ScreenDecision.TapOpenInInstagramPrompt(
      node = button,
      tapX = button.bounds.centerX,
      tapY = button.bounds.centerY,
      promptLabel = button.text ?: button.contentDescription ?: "Ouvrir Instagram",
    )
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
