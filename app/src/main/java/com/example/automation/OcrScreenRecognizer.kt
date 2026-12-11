package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.view.Display
import androidx.annotation.RequiresApi
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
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
  ): OcrAnalysisResult? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

    val bitmap = captureSoftwareBitmap(service) ?: return null
    return try {
      val visionText = recognizeText(bitmap) ?: return null
      val ocrNodes = extractUiNodesFromOcr(visionText, screenWidth, screenHeight)
      val orangeBand = findOrangeActionButtonBand(bitmap)
      val decision =
        decideFromOcrAndColor(
          packageName = packageName,
          ocrNodes = ocrNodes,
          bitmap = bitmap,
          orangeBand = orangeBand,
          screenWidth = screenWidth,
          screenHeight = screenHeight,
          hasFollowedCurrentTask = hasFollowedCurrentTask,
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

  private fun extractUiNodesFromOcr(
    visionText: Text,
    screenWidth: Int,
    screenHeight: Int,
  ): List<UiNodeSnapshot> {
    val result = mutableListOf<UiNodeSnapshot>()
    var id = 10_000
    val statusBarCutoff = (screenHeight * 0.045f).toInt()
    val navBarCutoff = (screenHeight * 0.94f).toInt()

    for (block in visionText.textBlocks) {
      for (line in block.lines) {
        val box = line.boundingBox ?: continue
        if (box.top < statusBarCutoff || box.bottom > navBarCutoff) continue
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

  /**
   * Detects the vibrant orange pill button ("Commencer", "Vérifier mon abonnement", "Tâche suivante")
   * in the lower half of pr.social/tasks screenshots.
   */
  private fun findOrangeActionButtonBand(bitmap: Bitmap): ButtonBand? {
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
    return b >= 165 && (b - r) >= 40 && r <= 120
  }

  private fun isDarkFollowedGray(pixel: Int): Boolean {
    val r = Color.red(pixel)
    val g = Color.green(pixel)
    val b = Color.blue(pixel)
    return r in 20..95 && g in 20..95 && b in 20..105 && kotlin.math.abs(b - r) < 25
  }

  private fun decideFromOcrAndColor(
    packageName: String,
    ocrNodes: List<UiNodeSnapshot>,
    bitmap: Bitmap,
    orangeBand: ButtonBand?,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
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

    // Refine Instagram Follow vs Followed with color verification
    if (textDecision is ScreenDecision.TapFollowButton) {
      return textDecision
    }
    if (textDecision is ScreenDecision.FollowVerified) {
      return textDecision
    }

    // Refine pr.social modal button tap coordinates using detected orange button band
    if (orangeBand != null) {
      val centeredX = screenWidth / 2
      val centeredY = orangeBand.centerY

      when (textDecision) {
        is ScreenDecision.TapStartTask ->
          return textDecision.copy(tapX = centeredX, tapY = centeredY)
        is ScreenDecision.TapVerifySubscription ->
          return textDecision.copy(tapX = centeredX, tapY = centeredY)
        is ScreenDecision.WaitAndTapNextTask ->
          return textDecision.copy(tapX = centeredX, tapY = centeredY)
        is ScreenDecision.TapNextTaskImmediate ->
          return textDecision.copy(tapX = centeredX, tapY = centeredY)
        else -> Unit
      }

      // Context + Orange Button Fallback (in case OCR slightly misread the white button text)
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
          allText.contains("mes tâches") && allText.contains("tâche suivante") ->
          return ScreenDecision.WaitAndTapNextTask(synthButton, centeredX, centeredY)

        allText.contains("annuler la tâche") ||
          allText.contains("le lien ne fonctionne pas") ||
          (allText.contains("en cours") && allText.contains("confirmez votre abonnement")) -> {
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
              return ScreenDecision.TapProfileLink(linkNode, calibratedX, linkNode.bounds.centerY, targetHandle)
            }
            return ScreenDecision.WaitingForScreen("Attente du lien profil Instagram…")
          }
          return ScreenDecision.TapVerifySubscription(synthButton, centeredX, centeredY)
        }

        allText.contains("le lien apparaît une fois") ||
          allText.contains("places restantes") ||
          (allText.contains("récompense") && allText.contains("confirmez votre abonnement")) ->
          return ScreenDecision.TapStartTask(synthButton, centeredX, centeredY, targetHandle)
      }
    }

    // Instagram color-assisted fallback if OCR saw "Envoyer un message" / profile stats
    val isIgContext =
      packageName == AutomationConfig.INSTAGRAM_PACKAGE ||
        ocrNodes.any { NodeCalibrator.normalize(it.text).contains("envoyer un message") }
    if (isIgContext) {
      val msgNode =
        ocrNodes.firstOrNull {
          val l = NodeCalibrator.normalize(it.text)
          (l == "envoyer un message" || l == "contacter" || l == "message") &&
            it.bounds.top in (screenHeight * 0.18f).toInt()..(screenHeight * 0.48f).toInt()
        }
      if (msgNode != null) {
        val sampleX = (screenWidth * 0.24f).toInt().coerceIn(0, bitmap.width - 1)
        val sampleY = msgNode.bounds.centerY.coerceIn(0, bitmap.height - 1)
        val pixel = bitmap.getPixel(sampleX, sampleY)
        if (isInstagramBlue(pixel)) {
          val synthFollow =
            UiNodeSnapshot(
              id = 19_998,
              parentId = null,
              viewIdResourceName = null,
              className = "color.InstagramFollow",
              text = "Suivre",
              contentDescription = null,
              bounds = NodeBounds((screenWidth * 0.03f).toInt(), msgNode.bounds.top, (screenWidth * 0.45f).toInt(), msgNode.bounds.bottom),
              isClickable = true,
              isVisibleToUser = true,
              isEnabled = true,
              depth = 1,
            )
          return ScreenDecision.TapFollowButton(synthFollow, sampleX, sampleY, confidence = 280)
        }
        if (isDarkFollowedGray(pixel)) {
          val followedLine =
            ocrNodes.firstOrNull {
              it.bounds.left < (screenWidth * 0.45f).toInt() &&
                kotlin.math.abs(it.bounds.centerY - msgNode.bounds.centerY) < 60 &&
                NodeCalibrator.normalize(it.text).startsWith("suivi")
            }
          if (followedLine != null) {
            return ScreenDecision.FollowVerified(followedLine.text ?: "Suivi(e)")
          }
        }
      }
    }

    return textDecision
  }
}
