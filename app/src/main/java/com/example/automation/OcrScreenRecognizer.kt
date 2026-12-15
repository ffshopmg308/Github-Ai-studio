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
import kotlinx.coroutines.withTimeoutOrNull

data class OcrAnalysisResult(
  val decision: ScreenDecision,
  val recognizedLineCount: Int,
  val orangeButtonY: Int?,
  val ocrNodes: List<UiNodeSnapshot> = emptyList(),
)

class OcrScreenRecognizer {

  private val recognizer by lazy {
    runCatching {
      TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }.getOrNull()
  }

  private val screenshotExecutor =
    java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "prbot-screenshot").apply { isDaemon = true }
    }

  suspend fun captureAndAnalyze(
    service: AccessibilityService,
    packageName: String,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
    preferInstagramLite: Boolean = false,
    isReturningViaRecents: Boolean = false,
    preferredBrowserPackage: String = AutomationConfig.CHROME_PACKAGE,
    recentlyTappedFollow: Boolean = false,
    lastFollowTapY: Int = -1,
    recentlyTappedLike: Boolean = false,
    taskType: InstagramTaskType = InstagramTaskType.FOLLOW_ACCOUNT,
    isBrowserOnInstagramHint: Boolean = false,
    isOnPrSocialHint: Boolean = false,
    pixelScanStridePx: Int = 3,
    ignoreOverlayRect: Rect? = null,
    expectedStage: TaskEventStage? = null,
    onScreenshotError: ((Int) -> Unit)? = null,
  ): OcrAnalysisResult? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

    val bitmap = captureSoftwareBitmap(service, onScreenshotError) ?: return null
    return try {
      val actualW = bitmap.width.coerceAtLeast(screenWidth)
      val actualH = bitmap.height.coerceAtLeast(screenHeight)
      val (ocrBitmap, scaleX, scaleY) = createOcrBitmapIfNeeded(bitmap)
      val visionText =
        try {
          recognizeText(ocrBitmap)
        } finally {
          if (ocrBitmap !== bitmap && !ocrBitmap.isRecycled) {
            ocrBitmap.recycle()
          }
        } ?: return null

      val pad = (actualW * 0.010f).toInt().coerceAtLeast(6)
      val paddedIgnore =
        ignoreOverlayRect?.let {
          Rect(it.left - pad, it.top - pad, it.right + pad, it.bottom + pad)
        }
      val ocrNodes =
        extractUiNodesFromOcr(
          visionText = visionText,
          screenWidth = actualW,
          screenHeight = actualH,
          ignoreRect = paddedIgnore,
          scaleX = scaleX,
          scaleY = scaleY,
        )

      if (isReturningViaRecents) {
        val recentsHit =
          NodeCalibrator.findBrowserInRecents(
            nodes = ocrNodes,
            preferredBrowserPackage = preferredBrowserPackage,
            screenWidth = actualW,
            screenHeight = actualH,
          )
        if (recentsHit != null) {
          return OcrAnalysisResult(
            decision = recentsHit,
            recognizedLineCount = ocrNodes.size,
            orangeButtonY = null,
            ocrNodes = ocrNodes,
          )
        }
      }

      val stride = pixelScanStridePx.coerceIn(1, 4)
      val (decision, orangeCenterY) =
        decideFromOcrAndColor(
          packageName = packageName,
          ocrNodes = ocrNodes,
          bitmap = bitmap,
          screenWidth = actualW,
          screenHeight = actualH,
          hasFollowedCurrentTask = hasFollowedCurrentTask,
          preferInstagramLite = preferInstagramLite,
          recentlyTappedFollow = recentlyTappedFollow,
          lastFollowTapY = lastFollowTapY,
          recentlyTappedLike = recentlyTappedLike,
          taskType = taskType,
          isBrowserOnInstagramHint = isBrowserOnInstagramHint,
          isOnPrSocialHint = isOnPrSocialHint,
          pixelScanStridePx = stride,
          ignoreRect = paddedIgnore,
          expectedStage = expectedStage,
        )
      OcrAnalysisResult(
        decision = decision,
        recognizedLineCount = ocrNodes.size,
        orangeButtonY = orangeCenterY,
        ocrNodes = ocrNodes,
      )
    } finally {
      if (!bitmap.isRecycled) {
        bitmap.recycle()
      }
    }
  }

  private data class ScaledOcrInput(
    val bitmap: Bitmap,
    val scaleX: Float,
    val scaleY: Float,
  )

  private fun createOcrBitmapIfNeeded(source: Bitmap): ScaledOcrInput {
    val maxOcrWidth = 960
    if (source.isRecycled || source.width <= 0 || source.height <= 0 || source.width <= maxOcrWidth) {
      return ScaledOcrInput(source, 1f, 1f)
    }
    val ratio = maxOcrWidth.toFloat() / source.width.toFloat()
    val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
    val scaled =
      runCatching { Bitmap.createScaledBitmap(source, maxOcrWidth, targetH, true) }
        .getOrNull() ?: return ScaledOcrInput(source, 1f, 1f)
    return ScaledOcrInput(
      bitmap = scaled,
      scaleX = source.width.toFloat() / scaled.width.toFloat(),
      scaleY = source.height.toFloat() / scaled.height.toFloat(),
    )
  }

  @RequiresApi(Build.VERSION_CODES.R)
  private suspend fun captureSoftwareBitmap(
    service: AccessibilityService,
    onScreenshotError: ((Int) -> Unit)? = null,
  ): Bitmap? =
    withTimeoutOrNull(1_800L) {
      suspendCancellableCoroutine { cont ->
        runCatching {
          service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            screenshotExecutor,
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
                    runCatching { hwBuffer.close() }
                  }
                if (cont.isActive) {
                  cont.resume(softwareBitmap)
                } else {
                  softwareBitmap?.recycle()
                }
              }

              override fun onFailure(errorCode: Int) {
                runCatching { onScreenshotError?.invoke(errorCode) }
                if (cont.isActive) cont.resume(null)
              }
            },
          )
        }.onFailure {
          if (cont.isActive) cont.resume(null)
        }
      }
    }

  private suspend fun recognizeText(bitmap: Bitmap): Text? {
    val client = recognizer ?: return null
    if (bitmap.isRecycled) return null
    return withTimeoutOrNull(2_500L) {
      suspendCancellableCoroutine { cont ->
        runCatching {
          val image = InputImage.fromBitmap(bitmap, 0)
          client
            .process(image)
            .addOnSuccessListener { result ->
              if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener {
              if (cont.isActive) cont.resume(null)
            }
            .addOnCanceledListener {
              if (cont.isActive) cont.resume(null)
            }
        }.onFailure {
          if (cont.isActive) cont.resume(null)
        }
      }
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
    scaleX: Float = 1f,
    scaleY: Float = 1f,
  ): List<UiNodeSnapshot> {
    val result = mutableListOf<UiNodeSnapshot>()
    var id = 10_000
    val statusBarCutoff = (screenHeight * 0.045f).toInt()
    val navBarCutoff = (screenHeight * 0.988f).toInt()

    for (block in visionText.textBlocks) {
      for (line in block.lines) {
        val rawBox = line.boundingBox ?: continue
        val box =
          if (scaleX == 1f && scaleY == 1f) {
            rawBox
          } else {
            Rect(
              (rawBox.left * scaleX).toInt(),
              (rawBox.top * scaleY).toInt(),
              (rawBox.right * scaleX).toInt(),
              (rawBox.bottom * scaleY).toInt(),
            )
          }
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

  private fun findOrangeActionButtonBand(
    bitmap: Bitmap,
    ignoreRect: Rect?,
    stridePx: Int = 3,
  ): ButtonBand? {
    val w = bitmap.width
    val h = bitmap.height
    val startY = (h * 0.54f).toInt()
    val endY = (h * 0.985f).toInt()
    val sampleXs =
      intArrayOf(
        (w * 0.20f).toInt(),
        (w * 0.35f).toInt(),
        (w * 0.50f).toInt(),
        (w * 0.65f).toInt(),
        (w * 0.80f).toInt(),
      )

    var bandStart = -1
    var bestBand: ButtonBand? = null

    var y = startY
    while (y < endY) {
      var orangeHits = 0
      var visibleSamples = 0
      for (x in sampleXs) {
        if (ignoreRect?.contains(x, y) == true) continue
        visibleSamples++
        if (isPrSocialOrange(bitmap.getPixel(x, y))) {
          orangeHits++
        }
      }
      val minNeeded = if (visibleSamples >= 4) 4 else maxOf(2, visibleSamples - 1)
      if (orangeHits >= minNeeded) {
        if (bandStart == -1) bandStart = y
      } else if (bandStart != -1) {
        val bandHeight = y - bandStart
        if (bandHeight >= (h * 0.024f).toInt()) {
          val candidate = ButtonBand(bandStart, y)
          if (bestBand == null || (candidate.bottom - candidate.top) > (bestBand.bottom - bestBand.top)) {
            bestBand = candidate
          }
        }
        bandStart = -1
      }
      y += stridePx
    }
    if (bandStart != -1) {
      val bandHeight = endY - bandStart
      if (bandHeight >= (h * 0.024f).toInt()) {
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

  private fun findInstagramBlueFollowButtonBand(
    bitmap: Bitmap,
    minY: Int,
    maxY: Int,
    ignoreRect: Rect?,
    stridePx: Int = 3,
  ): BlueButtonBand? {
    val w = bitmap.width
    val h = bitmap.height
    val startY = minY.coerceIn(0, h - 1)
    val endY = maxY.coerceIn(startY, h - 1)
    if (endY - startY < (h * 0.022f).toInt()) return null

    val leftXs = intArrayOf((w * 0.07f).toInt(), (w * 0.12f).toInt(), (w * 0.18f).toInt())
    val midRightXs = intArrayOf((w * 0.24f).toInt(), (w * 0.29f).toInt(), (w * 0.34f).toInt(), (w * 0.40f).toInt())
    val farRightXs = intArrayOf((w * 0.68f).toInt(), (w * 0.76f).toInt(), (w * 0.84f).toInt())

    var bandStart = -1
    var fullWidthHits = 0
    var bandRows = 0
    var bestBand: BlueButtonBand? = null
    val minBlueHeight = (h * 0.015f).toInt().coerceAtLeast(18)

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

      val isFullWidthRow = (leftHits >= 2 && farRightHits >= 2) || (leftHits >= 2 && midRightHits >= 2 && farRightHits >= 1)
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
        if (bandHeight >= minBlueHeight && bestBand == null) {
          bestBand = BlueButtonBand(bandStart, y, isFullWidth = fullWidthHits * 2 >= bandRows)
        }
        bandStart = -1
      }
      y += stridePx
    }
    if (bandStart != -1) {
      val bandHeight = endY - bandStart
      if (bandHeight >= minBlueHeight && bestBand == null) {
        bestBand = BlueButtonBand(bandStart, endY, isFullWidth = fullWidthHits * 2 >= bandRows.coerceAtLeast(1))
      }
    }
    return bestBand
  }

  private fun hasBluePillAroundPoint(bitmap: Bitmap, cx: Int, cy: Int): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    val dx1 = (w * 0.06f).toInt().coerceAtLeast(22)
    val dx2 = (w * 0.11f).toInt().coerceAtLeast(42)
    val dy = (h * 0.014f).toInt().coerceAtLeast(12)
    val sampleOffsets =
      listOf(
        -dx1 to 0,
        dx1 to 0,
        -dx2 to 0,
        dx2 to 0,
        -dx1 to -dy,
        dx1 to dy,
        0 to -dy,
        0 to dy,
      )
    var hits = 0
    for ((ox, oy) in sampleOffsets) {
      val px = (cx + ox).coerceIn(0, w - 1)
      val py = (cy + oy).coerceIn(0, h - 1)
      if (isInstagramBlue(bitmap.getPixel(px, py))) hits++
    }
    return hits >= 3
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
    return r <= 160 && g in 25..210 && b >= 135 && (b - r) >= 35 && (b - g) >= 10
  }

  private fun isInstagramRedHeart(pixel: Int): Boolean {
    val r = Color.red(pixel)
    val g = Color.green(pixel)
    val b = Color.blue(pixel)
    return r >= 195 && g <= 85 && b <= 105 && (r - g) >= 115 && (r - b) >= 100
  }

  private fun hasCompactRedHeartInRegion(
    bitmap: Bitmap,
    ignoreRect: Rect?,
    minX: Int,
    maxX: Int,
    minY: Int,
    maxY: Int,
    stepX: Int,
    stepY: Int,
  ): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    val maxCompactSpan = (w * 0.11f).toInt()
    val bandHeight = (h * 0.055f).toInt().coerceAtLeast(36)

    var consecutiveRows = 0
    var y = minY.coerceIn(0, h - 1)
    val endY = maxY.coerceIn(y, h - 1)
    while (y <= endY) {
      var rowHits = 0
      var firstHitX = -1
      var lastHitX = -1
      var x = minX.coerceIn(0, w - 1)
      val endX = maxX.coerceIn(x, w - 1)
      while (x <= endX) {
        if (ignoreRect?.contains(x, y) != true && isInstagramRedHeart(bitmap.getPixel(x, y))) {
          rowHits++
          if (firstHitX == -1) firstHitX = x
          lastHitX = x
        }
        x += stepX
      }
      val rowCompact = rowHits >= 2 && (lastHitX - firstHitX) <= maxCompactSpan
      if (rowCompact) {
        consecutiveRows++
        if (consecutiveRows * stepY >= (bandHeight / 3).coerceAtLeast(10)) {
          return true
        }
      } else {
        consecutiveRows = 0
      }
      y += stepY
    }
    return false
  }

  private fun hasInstagramRedHeartIndicator(
    bitmap: Bitmap,
    ignoreRect: Rect?,
    stridePx: Int,
    checkLeftPostZone: Boolean,
  ): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    val stepX = (stridePx * 2).coerceIn(4, 10)
    val stepY = (stridePx * 2).coerceIn(4, 10)

    // Reels right action column (heart sits at x ~ 90..97%, y ~ 36..72%)
    val inReelRightColumn =
      hasCompactRedHeartInRegion(
        bitmap = bitmap,
        ignoreRect = ignoreRect,
        minX = (w * 0.85f).toInt(),
        maxX = (w * 0.985f).toInt(),
        minY = (h * 0.34f).toInt(),
        maxY = (h * 0.76f).toInt(),
        stepX = stepX,
        stepY = stepY,
      )
    if (inReelRightColumn) return true

    // Standard Post / Web IG action row below media (only checked right after a Like tap/double-tap)
    if (checkLeftPostZone) {
      return hasCompactRedHeartInRegion(
        bitmap = bitmap,
        ignoreRect = ignoreRect,
        minX = (w * 0.02f).toInt(),
        maxX = (w * 0.22f).toInt(),
        minY = (h * 0.48f).toInt(),
        maxY = (h * 0.88f).toInt(),
        stepX = stepX,
        stepY = stepY,
      )
    }
    return false
  }

  private fun decideFromOcrAndColor(
    packageName: String,
    ocrNodes: List<UiNodeSnapshot>,
    bitmap: Bitmap,
    screenWidth: Int,
    screenHeight: Int,
    hasFollowedCurrentTask: Boolean,
    preferInstagramLite: Boolean,
    recentlyTappedFollow: Boolean,
    lastFollowTapY: Int,
    recentlyTappedLike: Boolean,
    taskType: InstagramTaskType,
    isBrowserOnInstagramHint: Boolean,
    isOnPrSocialHint: Boolean,
    pixelScanStridePx: Int,
    ignoreRect: Rect?,
    expectedStage: TaskEventStage? = null,
  ): Pair<ScreenDecision, Int?> {
    // 1. Primary calibrated analysis on OCR text lines
    val textDecision =
      NodeCalibrator.analyzeScreen(
        packageName = packageName,
        nodes = ocrNodes,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        hasFollowedCurrentTask = hasFollowedCurrentTask,
        preferInstagramLite = preferInstagramLite,
        expectedStage = expectedStage,
        taskType = taskType,
      )

    val hasPrSocialModal = NodeCalibrator.hasPrSocialModalMarkers(ocrNodes)
    val effectiveTaskType = NodeCalibrator.detectModalTaskType(ocrNodes) ?: taskType
    val effectiveOnPrSocial =
      (isOnPrSocialHint ||
        hasPrSocialModal ||
        ocrNodes.any { NodeCalibrator.normalize(it.text).contains("pr.social") }) &&
        packageName !in AutomationConfig.INSTAGRAM_PACKAGES

    val allowIgDecisions =
      expectedStage == null ||
        expectedStage == TaskEventStage.FOLLOW_PROFILE ||
        (expectedStage == TaskEventStage.OPEN_PROFILE_LINK &&
          (packageName in AutomationConfig.INSTAGRAM_PACKAGES || isBrowserOnInstagramHint))

    if (effectiveTaskType == InstagramTaskType.FOLLOW_ACCOUNT &&
      textDecision is ScreenDecision.TapFollowButton &&
      allowIgDecisions &&
      !effectiveOnPrSocial
    ) {
      val alignedWithMsg =
        ocrNodes.any {
          val l = NodeCalibrator.normalize(it.text)
          (l == "contacter" || l == "envoyer un message" || l == "message") &&
            abs(it.bounds.centerY - textDecision.tapY) <= (screenHeight * 0.032f).toInt()
        }
      val exactFollowWord =
        NodeCalibrator.normalize(textDecision.node.text).let { txt ->
          txt == "suivre" ||
            txt == "follow" ||
            NodeCalibrator.isSabonnerFollowText(txt) ||
            txt == "suivre en retour" ||
            txt == "s'abonner en retour" ||
            txt == "s’abonner en retour" ||
            txt == "follow back"
        }
      val hasStatsAbove =
        ocrNodes.any { node ->
          val t = NodeCalibrator.normalize(node.text)
          node.bounds.bottom < textDecision.tapY &&
            (t == "publications" ||
              t.endsWith("publications") ||
              t == "followers" ||
              t.endsWith("followers") ||
              t == "posts" ||
              t.endsWith(" posts") ||
              t == "following" ||
              t.endsWith(" following") ||
              t == "abonnés" ||
              t.endsWith("abonnés") ||
              t == "suivi(e)s" ||
              t.endsWith("suivi(e)s") ||
              t == "abonnements" ||
              t.endsWith("abonnements"))
        }
      if (alignedWithMsg ||
        hasBluePillAroundPoint(bitmap, textDecision.tapX, textDecision.tapY) ||
        (exactFollowWord && (hasStatsAbove || packageName in AutomationConfig.INSTAGRAM_PACKAGES))
      ) {
        if (CalibrationCache.followButton?.let { abs(it.second - textDecision.tapY) <= (screenHeight * 0.032f).toInt() } == true) {
          CalibrationCache.recordCacheHit()
        }
        return textDecision to null
      }
      // If textDecision was plain text inside a bio without blue pill, stats structure, or message button alignment, don't misclick!
    }

    if ((textDecision is ScreenDecision.TapOpenInInstagramPrompt &&
        (expectedStage == null ||
          expectedStage == TaskEventStage.OPEN_PROFILE_LINK ||
          expectedStage == TaskEventStage.FOLLOW_PROFILE)) ||
      textDecision is ScreenDecision.TapResumeActiveTask ||
      textDecision is ScreenDecision.TapRetryStartTask ||
      textDecision is ScreenDecision.TapKeepTask ||
      textDecision is ScreenDecision.DismissWrongTaskModal ||
      textDecision is ScreenDecision.AlertInstagramBlockedOrLogin
    ) {
      return textDecision to null
    }

    if (effectiveTaskType == InstagramTaskType.LIKE_POST && allowIgDecisions && !effectiveOnPrSocial) {
      if (textDecision is ScreenDecision.LikeVerified) {
        return textDecision to null
      }
      val redHeartDetected =
        hasInstagramRedHeartIndicator(
          bitmap = bitmap,
          ignoreRect = ignoreRect,
          stridePx = pixelScanStridePx,
          checkLeftPostZone = recentlyTappedLike,
        )
      if (redHeartDetected && (recentlyTappedLike || packageName in AutomationConfig.INSTAGRAM_PACKAGES)) {
        return ScreenDecision.LikeVerified("Cœur rouge ♥") to null
      }
      if (textDecision is ScreenDecision.TapLikeButton) {
        return textDecision to null
      }
    }

    val skipOrangeScan =
      expectedStage == TaskEventStage.FOLLOW_PROFILE ||
        expectedStage == TaskEventStage.RETURN_TO_BROWSER ||
        (expectedStage == TaskEventStage.SELECT_TASK &&
          textDecision is ScreenDecision.WaitingForScreen &&
          textDecision.reason.contains("Tâche en cours", ignoreCase = true))
    val orangeBand =
      if (skipOrangeScan) null else findOrangeActionButtonBand(bitmap, ignoreRect, pixelScanStridePx)

    // 2. Refine pr.social modal button tap coordinates using detected orange button band
    val allText = ocrNodes.joinToString(" ") { NodeCalibrator.normalize(it.text) }
    val tooFastOcr = NodeCalibrator.hasTooFastWarningMarkers(ocrNodes)
    val hasStartCountdown =
      ocrNodes.any { NodeCalibrator.isStartCountdownLabel(NodeCalibrator.normalize(it.text)) }
    val hasStep3Markers =
      allText.contains("le lien apparaît une fois") ||
        allText.contains("le lien apparait une fois") ||
        allText.contains("places restantes") ||
        ocrNodes.any { NodeCalibrator.isStartActionLabel(NodeCalibrator.normalize(it.text)) }

    val hasStep4Markers =
      ocrNodes.any {
        val n = NodeCalibrator.normalize(it.text)
        NodeCalibrator.looksLikeInstagramUrlText(n) &&
          it.bounds.top in (screenHeight * 0.28f).toInt()..(orangeBand?.top?.minus((screenHeight * 0.02f).toInt()) ?: (screenHeight * 0.80f).toInt())
      } ||
        allText.contains("vérifier mon abonnement") ||
        allText.contains("verifier mon abonnement") ||
        allText.contains("vérifier mon j'aime") ||
        allText.contains("verifier mon j'aime") ||
        allText.contains("vérifier mon j’aime") ||
        allText.contains("verifier mon j’aime") ||
        allText.contains("confirmez votre j'aime") ||
        allText.contains("confirmez votre j’aime") ||
        allText.contains("revérifier") ||
        allText.contains("reverifier") ||
        allText.contains("un peu trop vite") ||
        allText.contains("annuler la tâche") ||
        allText.contains("annuler la tache") ||
        allText.contains("le lien ne fonctionne pas") ||
        (ocrNodes.any {
          NodeCalibrator.normalize(it.text) == "en cours" &&
            it.bounds.top >= (screenHeight * 0.24f).toInt()
        } && !hasStep3Markers)

    if (orangeBand != null &&
      expectedStage != TaskEventStage.FOLLOW_PROFILE &&
      expectedStage != TaskEventStage.RETURN_TO_BROWSER
    ) {
      val centeredX = screenWidth / 2
      val centeredY = orangeBand.centerY
      val rewardUsd = NodeCalibrator.extractRewardUsd(ocrNodes, screenHeight)

      when (textDecision) {
        is ScreenDecision.TapStartTask -> {
          if (hasStartCountdown) {
            return ScreenDecision.WaitingForScreen("Attente du compte à rebours (« Commencer dans… »)") to orangeBand.centerY
          }
          if (!hasStep4Markers && abs(centeredY - textDecision.tapY) <= (screenHeight * 0.08f).toInt()) {
            if (CalibrationCache.matchesOrangeBand(CalibrationCache.startButton, centeredY, screenHeight)) {
              CalibrationCache.recordCacheHit()
            }
            return textDecision.copy(
              tapX = centeredX,
              tapY = centeredY,
              rewardUsd = textDecision.rewardUsd ?: rewardUsd,
            ) to orangeBand.centerY
          }
        }
        is ScreenDecision.TapProfileLink -> {
          return textDecision.copy(rewardUsd = textDecision.rewardUsd ?: rewardUsd) to orangeBand.centerY
        }
        is ScreenDecision.TapVerifySubscription -> {
          if (abs(centeredY - textDecision.tapY) <= (screenHeight * 0.08f).toInt()) {
            if (CalibrationCache.matchesOrangeBand(CalibrationCache.verifyButton, centeredY, screenHeight)) {
              CalibrationCache.recordCacheHit()
            }
            return textDecision.copy(
              tapX = centeredX,
              tapY = centeredY,
              isTooFastRetry = textDecision.isTooFastRetry || tooFastOcr,
            ) to orangeBand.centerY
          }
        }
        is ScreenDecision.WaitAndTapNextTask -> {
          if (!tooFastOcr) {
            if (abs(centeredY - textDecision.tapY) <= (screenHeight * 0.08f).toInt()) {
              if (CalibrationCache.matchesOrangeBand(CalibrationCache.nextTaskButton, centeredY, screenHeight)) {
                CalibrationCache.recordCacheHit()
              }
              return textDecision.copy(tapX = centeredX, tapY = centeredY) to orangeBand.centerY
            }
            return textDecision to orangeBand.centerY
          }
        }
        is ScreenDecision.TapNextTaskImmediate -> {
          if (abs(centeredY - textDecision.tapY) <= (screenHeight * 0.08f).toInt()) {
            if (CalibrationCache.matchesOrangeBand(CalibrationCache.nextTaskButton, centeredY, screenHeight)) {
              CalibrationCache.recordCacheHit()
            }
            return textDecision.copy(tapX = centeredX, tapY = centeredY) to orangeBand.centerY
          }
          return textDecision to orangeBand.centerY
        }
        else -> Unit
      }

      val targetHandle =
        if (effectiveTaskType == InstagramTaskType.LIKE_POST) null
        else NodeCalibrator.extractTargetHandle(ocrNodes, screenHeight)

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

      val wrongModal = NodeCalibrator.hasNonInstagramTaskModal(ocrNodes, screenHeight, screenWidth)

      when {
        wrongModal != null -> {
          val closeBtn = NodeCalibrator.findModalCloseButton(ocrNodes, screenWidth, screenHeight)
          return ScreenDecision.DismissWrongTaskModal(
            node = closeBtn,
            tapX = closeBtn?.bounds?.centerX ?: (screenWidth * 0.90f).toInt(),
            tapY = closeBtn?.bounds?.centerY ?: (screenHeight * 0.36f).toInt(),
            detectedLabel = wrongModal,
          ) to orangeBand.centerY
        }

        NodeCalibrator.hasCancelConfirmationMarkers(ocrNodes) ||
          allText.contains("garder la tâche") ||
          allText.contains("garder la tache") -> {
          val keepNode =
            ocrNodes.firstOrNull {
              val n = NodeCalibrator.normalize(it.text)
              n.contains("garder la tâche") || n.contains("garder la tache") || n.contains("keep task")
            }
          return (if (keepNode != null) {
            ScreenDecision.TapKeepTask(keepNode, keepNode.bounds.centerX, keepNode.bounds.centerY)
          } else {
            ScreenDecision.WaitingForScreen("Confirmation d'annulation détectée — maintien de la tâche…")
          }) to orangeBand.centerY
        }

        NodeCalibrator.hasTaskFailedOrUnavailableMarkers(ocrNodes) ||
          allText.contains("toutes les places sont prises") ||
          allText.contains("dernière place") ->
          return ScreenDecision.TapNextTaskImmediate(synthButton, centeredX, centeredY) to orangeBand.centerY

        !tooFastOcr &&
          (expectedStage == null ||
            expectedStage == TaskEventStage.VERIFY_SUBSCRIPTION ||
            expectedStage == TaskEventStage.POST_VERIFY_AND_NEXT) &&
          (NodeCalibrator.hasVerificationSubmittedMarkers(ocrNodes) ||
            allText.contains("ouvrir « mes tâches") ||
            (allText.contains("mes tâches") && allText.contains("tâche suivante")) ||
            (CalibrationCache.matchesOrangeBand(CalibrationCache.nextTaskButton, centeredY, screenHeight) &&
              allText.contains("vérification"))) -> {
          CalibrationCache.recordCacheHit()
          val confirmed = !NodeCalibrator.hasTaskFailedOrUnavailableMarkers(ocrNodes)
          return ScreenDecision.WaitAndTapNextTask(
            node = synthButton,
            tapX = centeredX,
            tapY = centeredY,
            isConfirmedVerification = confirmed,
          ) to orangeBand.centerY
        }

        hasStep4Markers ||
          (hasFollowedCurrentTask &&
            !hasStep3Markers &&
            CalibrationCache.matchesOrangeBand(CalibrationCache.verifyButton, centeredY, screenHeight) &&
            allText.contains("annuler")) -> {
          val allowVerifyStage =
            expectedStage == null ||
              expectedStage == TaskEventStage.VERIFY_SUBSCRIPTION ||
              expectedStage == TaskEventStage.POST_VERIFY_AND_NEXT
          val allowLinkStage =
            expectedStage == null ||
              expectedStage == TaskEventStage.OPEN_PROFILE_LINK ||
              expectedStage == TaskEventStage.START_TASK ||
              expectedStage == TaskEventStage.SELECT_TASK

          if (!hasFollowedCurrentTask && allowLinkStage) {
            val linkNode =
              ocrNodes.firstOrNull {
                val n = NodeCalibrator.normalize(it.text)
                NodeCalibrator.looksLikeInstagramUrlText(n) &&
                  it.bounds.top in (screenHeight * 0.22f).toInt()..(orangeBand.top - (screenHeight * 0.02f).toInt())
              }
            if (linkNode != null) {
              val calibratedX = NodeCalibrator.calibratedProfileLinkTapX(linkNode, screenWidth)
              return ScreenDecision.TapProfileLink(
                node = linkNode,
                tapX = calibratedX,
                tapY = linkNode.bounds.centerY,
                targetHandle = targetHandle,
                rewardUsd = rewardUsd,
              ) to orangeBand.centerY
            }
            return ScreenDecision.WaitingForScreen("Attente du lien Instagram…") to orangeBand.centerY
          }
          if (hasFollowedCurrentTask && allowVerifyStage) {
            if (CalibrationCache.matchesOrangeBand(CalibrationCache.verifyButton, centeredY, screenHeight)) {
              CalibrationCache.recordCacheHit()
            }
            return ScreenDecision.TapVerifySubscription(
              node = synthButton,
              tapX = centeredX,
              tapY = centeredY,
              isTooFastRetry = tooFastOcr,
            ) to orangeBand.centerY
          }
          return ScreenDecision.WaitingForScreen(
            if (allowVerifyStage) "Recherche du bouton « Vérifier »…"
            else "Attente du lien Instagram…",
          ) to orangeBand.centerY
        }

        (expectedStage == null ||
          expectedStage == TaskEventStage.START_TASK ||
          expectedStage == TaskEventStage.SELECT_TASK) &&
          !hasStep4Markers &&
          !hasStartCountdown &&
          (hasStep3Markers ||
            (!hasFollowedCurrentTask &&
              CalibrationCache.matchesOrangeBand(CalibrationCache.startButton, centeredY, screenHeight) &&
              (allText.contains("récompense") || allText.contains("places")))) -> {
          if (CalibrationCache.matchesOrangeBand(CalibrationCache.startButton, centeredY, screenHeight)) {
            CalibrationCache.recordCacheHit()
          }
          return ScreenDecision.TapStartTask(synthButton, centeredX, centeredY, targetHandle, rewardUsd) to orangeBand.centerY
        }
      }
    }

    // If OCR saw "Commencer" or "Vérifier" without an orange button around it (grey loading or countdown state),
    // never click it — wait for www.instagram.com, verification result, or orange readiness.
    if (textDecision is ScreenDecision.TapStartTask) {
      if (hasStartCountdown) {
        return ScreenDecision.WaitingForScreen("Attente du compte à rebours (« Commencer dans… »)") to orangeBand?.centerY
      }
      if (hasStep4Markers) {
        return ScreenDecision.WaitingForScreen("Transition vers la tâche en cours…") to orangeBand?.centerY
      }
      val hasOrangeAtStart =
        orangeBand != null &&
          abs(orangeBand.centerY - textDecision.tapY) <= (screenHeight * 0.08f).toInt()
      if (!hasOrangeAtStart) {
        return ScreenDecision.WaitingForScreen("« Commencer » gris — chargement du lien…") to orangeBand?.centerY
      }
    }

    if (textDecision is ScreenDecision.TapVerifySubscription) {
      val hasOrangeAtVerify =
        orangeBand != null &&
          abs(orangeBand.centerY - textDecision.tapY) <= (screenHeight * 0.08f).toInt()
      if (!hasOrangeAtVerify) {
        return ScreenDecision.WaitingForScreen("« Vérifier » gris — vérification en cours…") to orangeBand?.centerY
      }
    }

    // 3. Instagram color + layout assisted detection (ONLY when in an Instagram-capable event and NOT on pr.social!)
    val isIgContext =
      allowIgDecisions &&
        !effectiveOnPrSocial &&
        (isBrowserOnInstagramHint ||
          packageName in AutomationConfig.INSTAGRAM_PACKAGES ||
          ocrNodes.any {
            val l = NodeCalibrator.normalize(it.text)
            (it.bounds.top < (screenHeight * 0.18f).toInt() && l.contains("instagram.com")) ||
              l.contains("envoyer un message") ||
              l == "contacter" ||
              l == "publications" ||
              l.endsWith("publications") ||
              l == "posts" ||
              l.endsWith(" posts") ||
              l == "followers" ||
              l.endsWith("followers") ||
              l.endsWith(" following") ||
              l == "suivi(e)s" ||
              l.endsWith("suivi(e)s") ||
              l == "abonnés" ||
              l.endsWith("abonnés") ||
              l == "abonnements" ||
              l.endsWith("abonnements") ||
              l.contains("suggestions pour vous") ||
              l.contains("comptes à découvrir") ||
              l.contains("comptes a decouvrir") ||
              l.contains("utiliser instagram lite")
          })

    if (isIgContext) {
      if (effectiveTaskType == InstagramTaskType.LIKE_POST) {
        if (textDecision is ScreenDecision.LikeVerified) {
          return textDecision to orangeBand?.centerY
        }
        val redHeartDetected =
          hasInstagramRedHeartIndicator(
            bitmap = bitmap,
            ignoreRect = ignoreRect,
            stridePx = pixelScanStridePx,
            checkLeftPostZone = recentlyTappedLike,
          )
        if (redHeartDetected && (recentlyTappedLike || packageName in AutomationConfig.INSTAGRAM_PACKAGES)) {
          return ScreenDecision.LikeVerified("Cœur rouge ♥") to orangeBand?.centerY
        }
        return textDecision to orangeBand?.centerY
      }

      val suggestionsTop =
        ocrNodes
          .filter {
            val t = NodeCalibrator.normalize(it.text)
            t.startsWith("suggestions") ||
              t.contains("suggestions pour vous") ||
              t.contains("comptes à découvrir") ||
              t.contains("comptes a decouvrir") ||
              t.contains("discover people") ||
              t == "voir tout" ||
              t == "afficher tout" ||
              t == "see all" ||
              t.startsWith("suggested")
          }
          .minOfOrNull { it.bounds.top } ?: (screenHeight * 0.74f).toInt()

      val singularStatWithCountRegex = Regex("""^\d[\d\s.,]*\s*(?:publication|post|abonné|abonne|abonnement|suivi)\b""")
      val statsNodes =
        ocrNodes.filter {
          val t = NodeCalibrator.normalize(it.text)
          it.bounds.top in (screenHeight * 0.08f).toInt()..(screenHeight * 0.44f).toInt() &&
            (t == "publications" ||
              t.endsWith("publications") ||
              t == "publication" ||
              t == "posts" ||
              t.endsWith(" posts") ||
              t == "followers" ||
              t.endsWith("followers") ||
              t == "following" ||
              t.endsWith(" following") ||
              t == "suivi(e)s" ||
              t.endsWith("suivi(e)s") ||
              t == "suivis" ||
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

      val hasRealStats = statsNodes.isNotEmpty()
      val statsBottom =
        statsNodes.maxOfOrNull { it.bounds.bottom } ?: (screenHeight * 0.24f).toInt()

      val minFollowY =
        if (hasRealStats) {
          maxOf(statsBottom + (screenHeight * 0.012f).toInt(), (screenHeight * 0.20f).toInt())
        } else {
          (screenHeight * 0.20f).toInt()
        }
      val rowTolerance = (screenHeight * 0.032f).toInt()
      val preMsgMaxY = minOf(suggestionsTop - (screenHeight * 0.004f).toInt(), (screenHeight * 0.74f).toInt())

      val msgNode =
        ocrNodes.firstOrNull {
          val l = NodeCalibrator.normalize(it.text)
          (l == "envoyer un message" || l == "contacter" || l == "message") &&
            it.bounds.top in (screenHeight * 0.18f).toInt()..preMsgMaxY
        }

      val hasProfileHints =
        ocrNodes.any {
          val l = NodeCalibrator.normalize(it.text)
          l.contains("abonnés :") ||
            l.contains("abonnes :") ||
            l.contains("suivi par") ||
            l.contains("followed by") ||
            l.contains("ce compte est privé") ||
            l.contains("compte privé") ||
            l.contains("compte prive") ||
            l.contains("private account")
        }

      val hasProfileStructureLoaded = hasRealStats || msgNode != null || hasProfileHints

      // If Envoyer un message / Contacter is present, clamp follow/followed detection strictly to that row!
      val maxFollowY =
        if (msgNode != null) {
          minOf(preMsgMaxY, msgNode.bounds.bottom + (screenHeight * 0.022f).toInt())
        } else {
          preMsgMaxY
        }

      // 3a. Scan for an unclicked blue/indigo "Suivre" / "S'abonner" pill ONLY once real profile structure is loaded!
      val blueSearchMinY =
        if (msgNode != null) maxOf(minFollowY, msgNode.bounds.top - (screenHeight * 0.025f).toInt())
        else minFollowY
      val allowBlueFollowFallback =
        hasProfileStructureLoaded || (packageName in AutomationConfig.INSTAGRAM_PACKAGES && !allText.contains("reels"))
      val blueBand =
        if (allowBlueFollowFallback) {
          findInstagramBlueFollowButtonBand(
            bitmap = bitmap,
            minY = blueSearchMinY,
            maxY = maxFollowY,
            ignoreRect = ignoreRect,
            stridePx = pixelScanStridePx,
          )
        } else {
          null
        }

      if (blueBand != null) {
        val baseTapX =
          if (blueBand.isFullWidth) (screenWidth * 0.46f).toInt()
          else (screenWidth * 0.24f).toInt()
        val tapY = blueBand.centerY
        val safeTapX =
          if (blueBand.isFullWidth && ignoreRect?.contains(baseTapX, tapY) == true) {
            val leftCandidate = (screenWidth * 0.20f).toInt()
            val rightCandidate = (screenWidth * 0.78f).toInt()
            if (ignoreRect.contains(leftCandidate, tapY)) rightCandidate else leftCandidate
          } else {
            baseTapX
          }
        val rightBound =
          if (blueBand.isFullWidth) (screenWidth * 0.88f).toInt()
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
        return ScreenDecision.TapFollowButton(synthFollow, safeTapX, tapY, confidence = 290) to orangeBand?.centerY
      }

      // 3b. Only when NO blue Follow button AND NO TapFollowButton exist, AND profile structure is loaded, verify explicit Followed text.
      if (hasProfileStructureLoaded && textDecision !is ScreenDecision.TapFollowButton) {
        if (msgNode != null) {
          val leftLabel =
            ocrNodes.firstOrNull {
              it.bounds.left < (screenWidth * 0.64f).toInt() &&
                abs(it.bounds.centerY - msgNode.bounds.centerY) < rowTolerance &&
                NodeCalibrator.isFollowedButtonLabel(NodeCalibrator.normalize(it.text))
            }
          if (leftLabel != null) {
            return ScreenDecision.FollowVerified(leftLabel.text ?: "Abonné") to orangeBand?.centerY
          }
        } else if (textDecision is ScreenDecision.FollowVerified) {
          return textDecision to orangeBand?.centerY
        }
      }

      if (textDecision is ScreenDecision.FollowVerified && hasProfileStructureLoaded) {
        return textDecision to orangeBand?.centerY
      }
      return ScreenDecision.WaitingForScreen("Chargement du profil Instagram…") to orangeBand?.centerY
    }

    return textDecision to orangeBand?.centerY
  }
}
