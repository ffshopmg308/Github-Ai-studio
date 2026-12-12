package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.view.Display
import androidx.annotation.RequiresApi
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine

data class OcrAnalysisResult(
  val decision: ScreenDecision,
  val recognizedLineCount: Int,
  val orangeButtonY: Int?,
)

class OcrScreenRecognizer {

  private val recognizer by lazy {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  }

  suspend fun captureAndAnalyze(
    service: AccessibilityService,
    packageName: String,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
    recentlyTappedFollow: Boolean = false,
    ignoreOverlayRect: Rect? = null,
  ): OcrAnalysisResult? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

    val bitmap = captureSoftwareBitmap(service) ?: return null
    return try {
      val visionText = recognizeText(bitmap) ?: return null
      val paddedIgnore =
        ignoreOverlayRect?.let {
          Rect(it.left - 10, it.top - 10, it.right + 10, it.bottom + 10)
        }
      val ocrNodes =
        extractUiNodesFromOcr(
          visionText = visionText,
          screenWidth = screenWidth,
          screenHeight = screenHeight,
          ignoreRect = paddedIgnore,
        )
      val orangeBand = findOrangeActionButtonBand(bitmap, paddedIgnore)
      val decision =
        decideFromOcrAndColor(
          packageName = packageName,
          ocrNodes = ocrNodes,
          bitmap = bitmap,
          orangeBand = orangeBand,
          screenWidth = screenWidth,
          screenHeight = screenHeight,
          hasFollowedCurrentTask = hasFollowedCurrentTask,
          recentlyTappedFollow = recentlyTappedFollow,
          ignoreRect = paddedIgnore,
        )
      OcrAnalysisResult(
        decision = decision,
        recognizedLineCount = ocrNodes.size,
        orangeButtonY = orangeBand?.centerY,
      )
    } finally {
      if (!bitmap.isRecycled) {
        bitmap.recycle()
      }
    }
  }

  @RequiresApi(Build.VERSION_CODES.R)
  private suspend fun captureSoftwareBitmap(service: AccessibilityService): Bitmap? =
    suspendCancellableCoroutine { cont ->
      runCatching {
        service.takeScreenshot(
          Display.DEFAULT_DISPLAY,
          service.mainExecutor,
          object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
              val hwBuffer = screenshot.hardwareBuffer
              val softwareBitmap =
                try {
                  val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                  val copy = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                  hwBitmap?.recycle()
                  copy
                } catch (_: Throwable) {
                  null
                } finally {
                  hwBuffer.close()
                }
              if (cont.isActive) cont.resume(softwareBitmap)
            }

            override fun onFailure(errorCode: Int) {
              if (cont.isActive) cont.resume(null)
            }
          },
        )
      }.onFailure {
        if (cont.isActive) cont.resume(null)
      }
    }

  private suspend fun recognizeText(bitmap: Bitmap): Text? =
    suspendCancellableCoroutine { cont ->
      val image = InputImage.fromBitmap(bitmap, 0)
      recognizer
        .process(image)
        .addOnSuccessListener { result ->
          if (cont.isActive) cont.resume(result)
        }
        .addOnFailureListener {
          if (cont.isActive) cont.resume(null)
        }
    }

  private fun overlapsIgnoreRect(box: Rect, ignoreRect: Rect?): Boolean {
    if (ignoreRect == null) return false
    if (ignoreRect.contains(box.centerX(), box.centerY())) return true
    val interLeft = maxOf(box.left, ignoreRect.left)
    val interTop = maxOf(box.top, ignoreRect.top)
    val interRight = minOf(box.right, ignoreRect.right)
    val interBottom = minOf(box.bottom, ignoreRect.bottom)
    if (interRight <= interLeft || interBottom <= interTop) return false
    val interArea = (interRight - interLeft).toLong() * (interBottom - interTop).toLong()
    val boxArea = (box.width().toLong() * box.height().toLong()).coerceAtLeast(1L)
    return interArea * 100L / boxArea >= 35L
  }

  private fun extractUiNodesFromOcr(
    visionText: Text,
    screenWidth: Int,
    screenHeight: Int,
    ignoreRect: Rect?,
  ): List<UiNodeSnapshot> {
    val result = mutableListOf<UiNodeSnapshot>()
    var id = 10_000
    val statusBarCutoff = (screenHeight * 0.045f).toInt()
    val navBarCutoff = (screenHeight * 0.94f).toInt()

    for (block in visionText.textBlocks) {
      for (line in block.lines) {
        val box = line.boundingBox ?: continue
        if (box.top < statusBarCutoff || box.bottom > navBarCutoff) continue
        if (overlapsIgnoreRect(box, ignoreRect)) continue
        val clamped =
          NodeBounds(
            left = box.left.coerceIn(0, screenWidth),
            top = box.top.coerceIn(0, screenHeight),
            right = box.right.coerceIn(0, screenWidth),
            bottom = box.bottom.coerceIn(0, screenHeight),
          )
        if (!clamped.isValid()) continue

        result.add(
          UiNodeSnapshot(
            id = id++,
            parentId = null,
            viewIdResourceName = null,
            className = "ocr.Line",
            text = line.text,
            contentDescription = null,
            bounds = clamped,
            isClickable = true,
            isVisibleToUser = true,
            isEnabled = true,
            depth = 1,
          ),
        )
      }
    }
    return result
  }

  private data class ButtonBand(val top: Int, val bottom: Int) {
    val centerY: Int
      get() = top + (bottom - top) / 2
  }

  private fun findOrangeActionButtonBand(bitmap: Bitmap, ignoreRect: Rect?): ButtonBand? {
    val w = bitmap.width
    val h = bitmap.height
    val startY = (h * 0.65f).toInt()
    val endY = (h * 0.91f).toInt()
    val sampleXs = intArrayOf((w * 0.25f).toInt(), (w * 0.50f).toInt(), (w * 0.75f).toInt())

    var bandStart = -1
    var bestBand: ButtonBand? = null

    var y = startY
    while (y < endY) {
      var orangeHits = 0
      for (x in sampleXs) {
        if (ignoreRect?.contains(x, y) == true) continue
        if (isPrSocialOrange(bitmap.getPixel(x, y))) {
          orangeHits++
        }
      }
      if (orangeHits >= 2) {
        if (bandStart == -1) bandStart = y
      } else if (bandStart != -1) {
        val bandHeight = y - bandStart
        if (bandHeight >= (h * 0.025f).toInt()) {
          val candidate = ButtonBand(bandStart, y)
          if (bestBand == null || (candidate.bottom - candidate.top) > (bestBand.bottom - bestBand.top)) {
            bestBand = candidate
          }
        }
        bandStart = -1
      }
      y += 3
    }
    if (bandStart != -1) {
      val bandHeight = endY - bandStart
      if (bandHeight >= (h * 0.025f).toInt()) {
        val candidate = ButtonBand(bandStart, endY)
        if (bestBand == null || (candidate.bottom - candidate.top) > (bestBand.bottom - bestBand.top)) {
          bestBand = candidate
        }
      }
    }
    return bestBand
  }

  private data class BlueButtonBand(val top: Int, val bottom: Int, val isFullWidth: Boolean) {
    val centerY: Int
      get() = top + (bottom - top) / 2
  }

  /**
   * Detects the primary blue Instagram "Suivre" pill button in either:
   * - Half-width layout ([6%..42%] width, next to "Contacter" / "Envoyer un message")
   * - Full-width layout ([4%..85%] width, when no message button is present)
   */
  private fun findInstagramBlueFollowButtonBand(
    bitmap: Bitmap,
    minY: Int,
    maxY: Int,
    ignoreRect: Rect?,
  ): BlueButtonBand? {
    val w = bitmap.width
    val h = bitmap.height
    val startY = minY.coerceIn(0, h - 1)
    val endY = maxY.coerceIn(startY, h - 1)
    if (endY - startY < (h * 0.025f).toInt()) return null

    val leftXs = intArrayOf((w * 0.07f).toInt(), (w * 0.12f).toInt(), (w * 0.17f).toInt())
    val midRightXs = intArrayOf((w * 0.34f).toInt(), (w * 0.39f).toInt())
    val farRightXs = intArrayOf((w * 0.72f).toInt(), (w * 0.78f).toInt(), (w * 0.82f).toInt())

    var bandStart = -1
    var fullWidthHits = 0
    var bandRows = 0
    var bestBand: BlueButtonBand? = null

    var y = startY
    while (y < endY) {
      var leftHits = 0
      var midRightHits = 0
      var farRightHits = 0
      for (x in leftXs) {
        val cx = x.coerceIn(0, w - 1)
        if (ignoreRect?.contains(cx, y) == true) continue
        if (isInstagramBlue(bitmap.getPixel(cx, y))) leftHits++
      }
      for (x in midRightXs) {
        val cx = x.coerceIn(0, w - 1)
        if (ignoreRect?.contains(cx, y) == true) continue
        if (isInstagramBlue(bitmap.getPixel(cx, y))) midRightHits++
      }
      for (x in farRightXs) {
        val cx = x.coerceIn(0, w - 1)
        if (ignoreRect?.contains(cx, y) == true) continue
        if (isInstagramBlue(bitmap.getPixel(cx, y))) farRightHits++
      }

      val isFullWidthRow = leftHits >= 2 && farRightHits >= 2
      val isHalfWidthRow = leftHits >= 1 && midRightHits >= 1 && (leftHits + midRightHits) >= 3

      if (isFullWidthRow || isHalfWidthRow) {
        if (bandStart == -1) {
          bandStart = y
          fullWidthHits = 0
          bandRows = 0
        }
        bandRows++
        if (isFullWidthRow) fullWidthHits++
      } else if (bandStart != -1) {
        val bandHeight = y - bandStart
        if (bandHeight >= (h * 0.022f).toInt() && bestBand == null) {
          bestBand = BlueButtonBand(bandStart, y, isFullWidth = fullWidthHits * 2 >= bandRows)
        }
        bandStart = -1
      }
      y += 3
    }
    if (bandStart != -1) {
      val bandHeight = endY - bandStart
      if (bandHeight >= (h * 0.022f).toInt() && bestBand == null) {
        bestBand = BlueButtonBand(bandStart, endY, isFullWidth = fullWidthHits * 2 >= bandRows.coerceAtLeast(1))
      }
    }
    return bestBand
  }

  private fun hasFullWidthNeutralButtonBand(
    bitmap: Bitmap,
    minY: Int,
    maxY: Int,
    ignoreRect: Rect?,
  ): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    val startY = minY.coerceIn(0, h - 1)
    val endY = maxY.coerceIn(startY, h - 1)
    if (endY - startY < (h * 0.022f).toInt()) return false
    val xs = intArrayOf((w * 0.08f).toInt(), (w * 0.14f).toInt(), (w * 0.74f).toInt(), (w * 0.80f).toInt())
    var consecutive = 0
    var y = startY
    while (y < endY) {
      var hits = 0
      for (x in xs) {
        val cx = x.coerceIn(0, w - 1)
        if (ignoreRect?.contains(cx, y) == true) continue
        if (isFollowedNeutralButtonPixel(bitmap.getPixel(cx, y))) hits++
      }
      if (hits >= 3) {
        consecutive += 3
        if (consecutive >= (h * 0.022f).toInt()) return true
      } else {
        consecutive = 0
      }
      y += 3
    }
    return false
  }

  private fun isPrSocialOrange(pixel: Int): Boolean {
    val r = Color.red(pixel)
    val g = Color.green(pixel)
    val b = Color.blue(pixel)
    return r >= 180 && g in 50..150 && b <= 70 && (r - b) >= 120
  }

  private fun isInstagramBlue(pixel: Int): Boolean {
    val r = Color.red(pixel)
    val g = Color.green(pixel)
    val b = Color.blue(pixel)
    return r <= 135 && g in 50..185 && b >= 165 && (b - r) >= 50 && (b - g) >= 18
  }

  private fun isFollowedNeutralButtonPixel(pixel: Int): Boolean {
    val r = Color.red(pixel)
    val g = Color.green(pixel)
    val b = Color.blue(pixel)
    val isDarkGrayButton = r in 28..95 && g in 28..98 && b in 32..108 && abs(b - r) < 25
    val isLightGrayButton = r in 220..248 && g in 220..248 && b in 220..248 && abs(b - r) < 12
    return isDarkGrayButton || isLightGrayButton
  }

  private fun decideFromOcrAndColor(
    packageName: String,
    ocrNodes: List<UiNodeSnapshot>,
    bitmap: Bitmap,
    orangeBand: ButtonBand?,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
    recentlyTappedFollow: Boolean,
    ignoreRect: Rect?,
  ): ScreenDecision {
    // 1. Primary calibrated analysis on OCR text lines
    val textDecision =
      NodeCalibrator.analyzeScreen(
        packageName = packageName,
        nodes = ocrNodes,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        hasFollowedCurrentTask = hasFollowedCurrentTask,
      )

    if (textDecision is ScreenDecision.TapFollowButton ||
      textDecision is ScreenDecision.FollowVerified ||
      textDecision is ScreenDecision.TapOpenInInstagramPrompt ||
      textDecision is ScreenDecision.AlertInstagramBlockedOrLogin
    ) {
      if (textDecision is ScreenDecision.TapFollowButton &&
        CalibrationCache.followButton?.let { abs(it.second - textDecision.tapY) <= 75 } == true
      ) {
        CalibrationCache.recordCacheHit()
      }
      return textDecision
    }

    // 2. Refine pr.social modal button tap coordinates using detected orange button band
    if (orangeBand != null) {
      val centeredX = screenWidth / 2
      val centeredY = orangeBand.centerY
      val rewardUsd = NodeCalibrator.extractRewardUsd(ocrNodes, screenHeight)

      when (textDecision) {
        is ScreenDecision.TapStartTask -> {
          if (CalibrationCache.matchesOrangeBand(CalibrationCache.startButton, centeredY)) {
            CalibrationCache.recordCacheHit()
          }
          return textDecision.copy(
            tapX = centeredX,
            tapY = centeredY,
            rewardUsd = textDecision.rewardUsd ?: rewardUsd,
          )
        }
        is ScreenDecision.TapVerifySubscription -> {
          if (CalibrationCache.matchesOrangeBand(CalibrationCache.verifyButton, centeredY)) {
            CalibrationCache.recordCacheHit()
          }
          return textDecision.copy(tapX = centeredX, tapY = centeredY)
        }
        is ScreenDecision.WaitAndTapNextTask -> {
          if (CalibrationCache.matchesOrangeBand(CalibrationCache.nextTaskButton, centeredY)) {
            CalibrationCache.recordCacheHit()
          }
          return textDecision.copy(tapX = centeredX, tapY = centeredY)
        }
        is ScreenDecision.TapNextTaskImmediate -> {
          if (CalibrationCache.matchesOrangeBand(CalibrationCache.nextTaskButton, centeredY)) {
            CalibrationCache.recordCacheHit()
          }
          return textDecision.copy(tapX = centeredX, tapY = centeredY)
        }
        else -> Unit
      }

      val allText = ocrNodes.joinToString(" ") { NodeCalibrator.normalize(it.text) }
      val targetHandle =
        ocrNodes
          .firstOrNull {
            val t = it.text?.trim().orEmpty()
            t.startsWith("@") &&
              t.length in 3..40 &&
              !t.contains(" ") &&
              it.bounds.top in (screenHeight * 0.25f).toInt()..(screenHeight * 0.55f).toInt()
          }
          ?.text
          ?.trim()

      val synthButton =
        UiNodeSnapshot(
          id = 19_999,
          parentId = null,
          viewIdResourceName = null,
          className = "color.OrangeButton",
          text = "OrangeActionButton",
          contentDescription = null,
          bounds = NodeBounds((screenWidth * 0.05f).toInt(), orangeBand.top, (screenWidth * 0.95f).toInt(), orangeBand.bottom),
          isClickable = true,
          isVisibleToUser = true,
          isEnabled = true,
          depth = 1,
        )

      when {
        allText.contains("toutes les places sont prises") || allText.contains("dernière place") ->
          return ScreenDecision.TapNextTaskImmediate(synthButton, centeredX, centeredY)

        allText.contains("en vérification") ||
          allText.contains("vérification prend généralement") ||
          allText.contains("ouvrir « mes tâches") ||
          (allText.contains("mes tâches") && allText.contains("tâche suivante")) ||
          (CalibrationCache.matchesOrangeBand(CalibrationCache.nextTaskButton, centeredY) &&
            allText.contains("vérification")) -> {
            CalibrationCache.recordCacheHit()
            return ScreenDecision.WaitAndTapNextTask(synthButton, centeredX, centeredY)
          }

        allText.contains("annuler la tâche") ||
          allText.contains("le lien ne fonctionne pas") ||
          (allText.contains("en cours") && allText.contains("confirmez votre abonnement")) ||
          (hasFollowedCurrentTask &&
            CalibrationCache.matchesOrangeBand(CalibrationCache.verifyButton, centeredY) &&
            (allText.contains("annuler") || allText.contains("confirmez"))) -> {
          if (!hasFollowedCurrentTask) {
            val linkNode =
              ocrNodes.firstOrNull {
                val n = NodeCalibrator.normalize(it.text)
                (n.contains("instagram.com") || n.contains("www.instagram") || n.contains("instagram.c")) &&
                  !n.contains("abonnement sur instagram") &&
                  it.bounds.top in (screenHeight * 0.35f).toInt()..(screenHeight * 0.72f).toInt()
              }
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
          if (CalibrationCache.matchesOrangeBand(CalibrationCache.verifyButton, centeredY)) {
            CalibrationCache.recordCacheHit()
          }
          return ScreenDecision.TapVerifySubscription(synthButton, centeredX, centeredY)
        }

        allText.contains("le lien apparaît une fois") ||
          allText.contains("places restantes") ||
          (allText.contains("récompense") && allText.contains("confirmez votre abonnement")) ||
          (!hasFollowedCurrentTask &&
            CalibrationCache.matchesOrangeBand(CalibrationCache.startButton, centeredY) &&
            (allText.contains("récompense") || allText.contains("places"))) -> {
            if (CalibrationCache.matchesOrangeBand(CalibrationCache.startButton, centeredY)) {
              CalibrationCache.recordCacheHit()
            }
            return ScreenDecision.TapStartTask(synthButton, centeredX, centeredY, targetHandle, rewardUsd)
          }
      }
    }

    // 3. Instagram color + layout assisted detection (works in both Instagram app AND Brave WebView)
    val isIgContext =
      packageName == AutomationConfig.INSTAGRAM_PACKAGE ||
        ocrNodes.any {
          val l = NodeCalibrator.normalize(it.text)
          l.contains("instagram.com") ||
            l.contains("envoyer un message") ||
            l == "contacter" ||
            l == "publications" ||
            l.endsWith("publications") ||
            l == "followers" ||
            l.endsWith("followers") ||
            l.contains("suggestions pour vous") ||
            l.contains("utiliser instagram lite")
        }

    if (isIgContext) {
      val suggestionsTop =
        ocrNodes
          .filter {
            val t = NodeCalibrator.normalize(it.text)
            t.startsWith("suggestions") ||
              t.contains("suggestions pour vous") ||
              t == "voir tout" ||
              t.startsWith("suggested")
          }
          .minOfOrNull { it.bounds.top } ?: (screenHeight * 0.72f).toInt()

      val statsBottom =
        ocrNodes
          .filter {
            val t = NodeCalibrator.normalize(it.text)
            t == "publications" ||
              t.endsWith("publications") ||
              t == "followers" ||
              t.endsWith("followers") ||
              t == "suivi(e)s" ||
              t.endsWith("suivi(e)s")
          }
          .maxOfOrNull { it.bounds.bottom } ?: (screenHeight * 0.25f).toInt()

      val minFollowY = maxOf(statsBottom + 10, (screenHeight * 0.24f).toInt())
      val maxFollowY = minOf(suggestionsTop - 8, (screenHeight * 0.72f).toInt())

      // 3a. Look directly for the blue "Suivre" pill button band (half-width OR full-width)
      val blueBand = findInstagramBlueFollowButtonBand(bitmap, minFollowY, maxFollowY, ignoreRect)
      if (blueBand != null) {
        val tapX =
          if (blueBand.isFullWidth) (screenWidth * 0.46f).toInt()
          else (screenWidth * 0.24f).toInt()
        val tapY = blueBand.centerY
        val rightBound =
          if (blueBand.isFullWidth) (screenWidth * 0.86f).toInt()
          else (screenWidth * 0.45f).toInt()
        val synthFollow =
          UiNodeSnapshot(
            id = 19_998,
            parentId = null,
            viewIdResourceName = null,
            className = "color.InstagramFollow",
            text = "Suivre",
            contentDescription = null,
            bounds = NodeBounds((screenWidth * 0.03f).toInt(), blueBand.top, rightBound, blueBand.bottom),
            isClickable = true,
            isVisibleToUser = true,
            isEnabled = true,
            depth = 1,
          )
        return ScreenDecision.TapFollowButton(synthFollow, tapX, tapY, confidence = 290)
      }

      // 3b. Check row aligned with Contacter / Message / Envoyer un message OR full-width followed state
      val msgNode =
        ocrNodes.firstOrNull {
          val l = NodeCalibrator.normalize(it.text)
          (l == "envoyer un message" || l == "contacter" || l == "message") &&
            it.bounds.top in (screenHeight * 0.18f).toInt()..maxFollowY
        }

      if (msgNode != null) {
        val checkXs =
          intArrayOf(
            (screenWidth * 0.08f).toInt(),
            (screenWidth * 0.12f).toInt(),
            (screenWidth * 0.36f).toInt(),
            (screenWidth * 0.40f).toInt(),
          )
        val y = msgNode.bounds.centerY.coerceIn(0, bitmap.height - 1)
        var neutralHits = 0
        for (x in checkXs) {
          val cx = x.coerceIn(0, bitmap.width - 1)
          if (ignoreRect?.contains(cx, y) == true) continue
          if (isFollowedNeutralButtonPixel(bitmap.getPixel(cx, y))) {
            neutralHits++
          }
        }

        val leftLabel =
          ocrNodes.firstOrNull {
            it.bounds.left < (screenWidth * 0.62f).toInt() &&
              abs(it.bounds.centerY - msgNode.bounds.centerY) < 75 &&
              NodeCalibrator.normalize(it.text).let { n ->
                n.startsWith("suivi") || n.startsWith("sulv") || n.startsWith("follow") || n.startsWith("abonn")
              }
          }

        if (leftLabel != null && !NodeCalibrator.normalize(leftLabel.text).endsWith("suivi(e)s")) {
          return ScreenDecision.FollowVerified(leftLabel.text ?: "Suivi(e)")
        }

        if (recentlyTappedFollow && neutralHits >= 2) {
          return ScreenDecision.FollowVerified("Suivi(e) (couleur validée)")
        }
      } else {
        // Profile without Contacter button: check OCR text or full-width neutral gray bar
        val wideFollowedLabel =
          ocrNodes.firstOrNull {
            it.bounds.top in minFollowY..maxFollowY &&
              it.bounds.left < (screenWidth * 0.62f).toInt() &&
              NodeCalibrator.normalize(it.text).let { n ->
                !n.endsWith("suivi(e)s") &&
                  (n.startsWith("suivi") || n.startsWith("sulv") || n.startsWith("follow") || n.startsWith("abonn"))
              }
          }
        if (wideFollowedLabel != null) {
          return ScreenDecision.FollowVerified(wideFollowedLabel.text ?: "Suivi(e)")
        }

        if (
          recentlyTappedFollow &&
            hasFullWidthNeutralButtonBand(bitmap, minFollowY, maxFollowY, ignoreRect)
        ) {
          return ScreenDecision.FollowVerified("Suivi(e) (pleine largeur)")
        }
      }
    }

    return textDecision
  }
}
