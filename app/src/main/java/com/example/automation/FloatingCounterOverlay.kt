package com.example.automation

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class FloatingCounterOverlay(
  private val serviceContext: Context,
  private val onTogglePauseClick: () -> Unit,
  private val onStopClick: () -> Unit = {},
  private val onCloseClick: () -> Unit = {},
) {
  private var activeWindowManager: WindowManager? = null
  private var containerView: LinearLayout? = null
  private var statusDot: View? = null
  private var titleText: TextView? = null
  private var expandButton: TextView? = null
  private var stopButton: TextView? = null
  private var actionButton: TextView? = null
  private var closeButton: TextView? = null

  // Compact summary row (always visible)
  private var metricsRow: LinearLayout? = null
  private var earningsValueText: TextView? = null
  private var verifiedValueText: TextView? = null
  private var cycleValueText: TextView? = null
  private var rateValueText: TextView? = null

  // Expanded MSI Afterburner OSD telemetry section
  private var expandedContainer: LinearLayout? = null
  private var stepValueText: TextView? = null
  private var targetValueText: TextView? = null
  private var telemetryText: TextView? = null
  private var logFeedViews: List<TextView> = emptyList()

  private var layoutParams: WindowManager.LayoutParams? = null
  private var isAttached = false
  private var isUsingAppOverlayType = false
  private var hasLoggedOverlayError = false
  private var isExpanded = true
  private var lastState: AutomationState? = null
  private val timeFormat = SimpleDateFormat("mm:ss", Locale.getDefault())

  private fun dp(value: Int): Int =
    TypedValue.applyDimension(
      TypedValue.COMPLEX_UNIT_DIP,
      value.toFloat(),
      serviceContext.resources.displayMetrics,
    ).toInt()

  fun getOverlayBounds(): Rect? {
    val view = containerView ?: return null
    if (!isAttached || !view.isShown || view.width <= 0 || view.height <= 0) return null
    val loc = IntArray(2)
    view.getLocationOnScreen(loc)
    return Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
  }

  private fun resolveDisplayContext(): Context {
    return runCatching {
      val dm = serviceContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
      val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
      if (display != null) serviceContext.createDisplayContext(display) else serviceContext
    }.getOrDefault(serviceContext)
  }

  private fun resolveWindowHost(preferAppOverlay: Boolean): Triple<Context, WindowManager, Int> {
    if (
      preferAppOverlay &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        Settings.canDrawOverlays(serviceContext)
    ) {
      val overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val winCtx =
          runCatching { resolveDisplayContext().createWindowContext(overlayType, null) }
            .getOrDefault(serviceContext)
        val wm = winCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return Triple(winCtx, wm, overlayType)
      }
      val wm = serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
      return Triple(serviceContext, wm, overlayType)
    }

    val accWm = serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    return Triple(serviceContext, accWm, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
  }

  @SuppressLint("ClickableViewAccessibility")
  fun show() {
    if (isAttached) return

    val canAppOverlay =
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(serviceContext)

    val attempts =
      if (canAppOverlay) listOf(true, false) else listOf(false)

    var lastError: Throwable? = null
    for (preferAppOverlay in attempts) {
      val (uiCtx, wm, overlayType) = resolveWindowHost(preferAppOverlay)
      val attached = tryAttachOverlay(uiCtx, wm, overlayType)
      if (attached.isSuccess) {
        isUsingAppOverlayType = (overlayType != WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        hasLoggedOverlayError = false
        return
      } else {
        lastError = attached.exceptionOrNull()
      }
    }

    if (!hasLoggedOverlayError && lastError != null) {
      hasLoggedOverlayError = true
      val message =
        if (AutomationConfig.isOverlayPermissionSupported()) {
          "OSD flottant bloqué : autorisez « Superposer aux autres applis » (${lastError.javaClass.simpleName})."
        } else {
          "OSD flottant indisponible via Accessibilité (${lastError.javaClass.simpleName})."
        }
      AutomationCoordinator.log(LogLevel.WARNING, message)
    }
  }

  @SuppressLint("ClickableViewAccessibility")
  private fun tryAttachOverlay(
    uiCtx: Context,
    wm: WindowManager,
    overlayType: Int,
  ): Result<Unit> {
    val root =
      LinearLayout(uiCtx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(Color.parseColor("#E8090D16"))
            setStroke(dp(1), Color.parseColor("#99FF6B2C"))
          }
        elevation = dp(10).toFloat()
      }

    // Header bar (OSD title + LED + controls)
    val headerRow =
      LinearLayout(uiCtx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
      }

    val dot =
      View(uiCtx).apply {
        val size = dp(8)
        layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(6) }
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#64748B"))
          }
      }

    val title =
      TextView(uiCtx).apply {
        text = "PR BOT // OSD"
        setTextColor(Color.parseColor("#FF6B2C"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        layoutParams =
          LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
      }

    val collapseBtn =
      makeHudButton(uiCtx, label = if (isExpanded) "−" else "+", bgHex = "#1E293B", fgHex = "#CBD5E1") {
        isExpanded = !isExpanded
        applyExpandedVisibility()
        lastState?.let { update(it) }
      }

    val stopBtn =
      makeHudButton(uiCtx, label = "■", bgHex = "#3F1D24", fgHex = "#FCA5A5") {
        onStopClick()
      }.apply {
        (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4)
        visibility = View.GONE
      }

    val pauseBtn =
      makeHudButton(uiCtx, label = "▶", bgHex = "#FF6B2C", fgHex = "#FFFFFF") {
        onTogglePauseClick()
      }.apply {
        (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4)
      }

    val closeBtn =
      makeHudButton(uiCtx, label = "✕", bgHex = "#2A161B", fgHex = "#FCA5A5") {
        onCloseClick()
      }.apply {
        (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4)
      }

    headerRow.addView(dot)
    headerRow.addView(title)
    headerRow.addView(collapseBtn)
    headerRow.addView(stopBtn)
    headerRow.addView(pauseBtn)
    headerRow.addView(closeBtn)
    root.addView(headerRow)

    // Telemetry metrics bar (MSI Afterburner counters)
    val metrics =
      LinearLayout(uiCtx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(4))
      }

    val earningsCol = makeMetricBadge(uiCtx, "GAINS", "$0.0000", "#4ADE80")
    val verifiedCol = makeMetricBadge(uiCtx, "VÉRIF.", "0", "#22C55E")
    val cycleCol = makeMetricBadge(uiCtx, "BOUCLE", "0/50", "#38BDF8")
    val rateCol = makeMetricBadge(uiCtx, "TAUX", "100%", "#F59E0B")
    metrics.addView(earningsCol.first)
    metrics.addView(verifiedCol.first)
    metrics.addView(cycleCol.first)
    metrics.addView(rateCol.first)
    root.addView(metrics)

    // Expanded telemetry details + live event feed
    val expanded =
      LinearLayout(uiCtx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = if (isExpanded) View.VISIBLE else View.GONE
      }

    val divider =
      View(uiCtx).apply {
        layoutParams =
          LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(2)
            bottomMargin = dp(5)
          }
        setBackgroundColor(Color.parseColor("#334155"))
      }
    expanded.addView(divider)

    val stepLine =
      TextView(uiCtx).apply {
        text = "ÉTAPE : PRÊT"
        setTextColor(Color.parseColor("#F8FAFC"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      }
    expanded.addView(stepLine)

    val targetLine =
      TextView(uiCtx).apply {
        text = "CIBLE : —"
        setTextColor(Color.parseColor("#38BDF8"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        typeface = Typeface.MONOSPACE
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(2), 0, 0)
      }
    expanded.addView(targetLine)

    val telemetryLine =
      TextView(uiCtx).apply {
        text = "INFO  : En attente"
        setTextColor(Color.parseColor("#FDBA74"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
        typeface = Typeface.MONOSPACE
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(3), 0, dp(4))
      }
    expanded.addView(telemetryLine)

    val logHeader =
      TextView(uiCtx).apply {
        text = "DERNIÈRES ACTIONS"
        setTextColor(Color.parseColor("#64748B"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(2))
      }
    expanded.addView(logHeader)

    val logViews =
      (0 until 3).map {
        TextView(uiCtx).apply {
          text = "• —"
          setTextColor(Color.parseColor("#94A3B8"))
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
          typeface = Typeface.MONOSPACE
          maxLines = 2
          ellipsize = TextUtils.TruncateAt.END
          setPadding(0, dp(1), 0, dp(2))
        }.also { expanded.addView(it) }
      }

    root.addView(expanded)

    val panelWidth = if (isExpanded) dp(256) else dp(224)
    val params =
      WindowManager.LayoutParams(
        panelWidth,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = dp(8)
        y = dp(36)
      }

    var initialX = 0
    var initialY = 0
    var touchStartX = 0f
    var touchStartY = 0f
    var isDragging = false

    root.setOnTouchListener { _, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          initialX = params.x
          initialY = params.y
          touchStartX = event.rawX
          touchStartY = event.rawY
          isDragging = false
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = (touchStartX - event.rawX).toInt()
          val dy = (event.rawY - touchStartY).toInt()
          if (abs(dx) > 6 || abs(dy) > 6) {
            isDragging = true
          }
          if (isDragging) {
            params.x = (initialX + dx).coerceAtLeast(0)
            params.y = (initialY + dy).coerceAtLeast(dp(20))
            runCatching { wm.updateViewLayout(root, params) }
          }
          true
        }
        MotionEvent.ACTION_UP -> true
        else -> false
      }
    }

    return runCatching {
      wm.addView(root, params)
      activeWindowManager = wm
      containerView = root
      statusDot = dot
      titleText = title
      expandButton = collapseBtn
      stopButton = stopBtn
      actionButton = pauseBtn
      closeButton = closeBtn
      metricsRow = metrics
      earningsValueText = earningsCol.second
      verifiedValueText = verifiedCol.second
      cycleValueText = cycleCol.second
      rateValueText = rateCol.second
      expandedContainer = expanded
      stepValueText = stepLine
      targetValueText = targetLine
      telemetryText = telemetryLine
      logFeedViews = logViews
      layoutParams = params
      isAttached = true
    }
  }

  private fun makeHudButton(
    uiCtx: Context,
    label: String,
    bgHex: String,
    fgHex: String,
    onClick: () -> Unit,
  ): TextView {
    val size = dp(26)
    return TextView(uiCtx).apply {
      text = label
      setTextColor(Color.parseColor(fgHex))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
      typeface = Typeface.DEFAULT_BOLD
      gravity = Gravity.CENTER
      layoutParams = LinearLayout.LayoutParams(size, size)
      background =
        GradientDrawable().apply {
          shape = GradientDrawable.RECTANGLE
          cornerRadius = dp(7).toFloat()
          setColor(Color.parseColor(bgHex))
        }
      setOnClickListener { onClick() }
    }
  }

  private fun makeMetricBadge(
    uiCtx: Context,
    label: String,
    initialValue: String,
    valueColorHex: String,
  ): Pair<LinearLayout, TextView> {
    val col =
      LinearLayout(uiCtx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.START
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
      }
    val lbl =
      TextView(uiCtx).apply {
        text = label
        setTextColor(Color.parseColor("#64748B"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        maxLines = 1
      }
    val valView =
      TextView(uiCtx).apply {
        text = initialValue
        setTextColor(Color.parseColor(valueColorHex))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      }
    col.addView(lbl)
    col.addView(valView)
    return col to valView
  }

  private fun applyExpandedVisibility() {
    expandedContainer?.visibility = if (isExpanded) View.VISIBLE else View.GONE
    expandButton?.text = if (isExpanded) "−" else "+"
    val root = containerView ?: return
    val params = layoutParams ?: return
    params.width = if (isExpanded) dp(256) else dp(224)
    runCatching { activeWindowManager?.updateViewLayout(root, params) }
  }

  fun reattachIfNeeded(state: AutomationState) {
    hide()
    update(state)
  }

  fun update(state: AutomationState) {
    lastState = state
    if (state.isHudClosedByUser || (!state.isRunning && !state.showOverlayWhenIdle)) {
      hide()
      return
    }

    val canAppOverlay =
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(serviceContext)
    if (isAttached && canAppOverlay && !isUsingAppOverlayType) {
      hide()
    }
    if (!isAttached) {
      show()
    }

    earningsValueText?.text = state.formattedEarningsUsd
    verifiedValueText?.text = "${state.verifiedCount}"
    cycleValueText?.text = "${state.currentCycleLoops}/${state.maxLoopsPerCycle}"
    rateValueText?.text = "${state.successRatePercent}%"

    val stepLabel =
      when {
        !state.isRunning -> "PRÊT (En attente)"
        state.isPaused && state.phase == AutomationPhase.ERROR -> "ALERTE IG (Pause)"
        state.isPaused -> "EN PAUSE"
        state.phase == AutomationPhase.COOLDOWN_PAUSE ->
          "REPOS ${formatDuration(state.cooldownRemainingMs)}"
        state.phase == AutomationPhase.WAITING_POST_VERIFY ->
          "8/8 • Attente ${(state.postVerifyRemainingMs / 1000L) + 1}s"
        else -> osdPhaseLabel(state.phase)
      }
    stepValueText?.text = "ÉTAPE : $stepLabel"

    val browserTag = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
    val handleTag = state.activeTargetHandle ?: "—"
    val latencyTag =
      if (state.lastReactionLatencyMs > 0L) " • ${state.lastReactionLatencyMs}ms"
      else ""
    targetValueText?.text = "CIBLE : $handleTag • $browserTag • ⚡${state.powerLevelPercent}%$latencyTag"

    telemetryText?.text = "INFO  : ${state.hudTelemetry}"

    val recentLogs = state.logs.take(logFeedViews.size)
    logFeedViews.forEachIndexed { index, textView ->
      val entry = recentLogs.getOrNull(index)
      if (entry == null) {
        textView.visibility = View.GONE
      } else {
        textView.visibility = View.VISIBLE
        val ts = timeFormat.format(Date(entry.timestampMs))
        textView.text = "$ts ${entry.message}"
        textView.setTextColor(
          when (entry.level) {
            LogLevel.SUCCESS -> Color.parseColor("#4ADE80")
            LogLevel.WARNING -> Color.parseColor("#FBBF24")
            LogLevel.ERROR -> Color.parseColor("#F87171")
            LogLevel.INFO -> Color.parseColor("#CBD5E1")
          },
        )
      }
    }

    val dotColor =
      when {
        !state.isRunning || state.isPaused -> Color.parseColor("#64748B")
        state.phase == AutomationPhase.COOLDOWN_PAUSE -> Color.parseColor("#F59E0B")
        else -> Color.parseColor("#22C55E")
      }
    (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

    stopButton?.visibility = if (state.isRunning) View.VISIBLE else View.GONE
    actionButton?.text =
      when {
        !state.isRunning || state.isPaused -> "▶"
        else -> "⏸"
      }
  }

  fun hide() {
    if (!isAttached) return
    runCatching {
      containerView?.let { activeWindowManager?.removeView(it) }
    }
    activeWindowManager = null
    containerView = null
    statusDot = null
    titleText = null
    expandButton = null
    stopButton = null
    actionButton = null
    closeButton = null
    metricsRow = null
    earningsValueText = null
    verifiedValueText = null
    cycleValueText = null
    rateValueText = null
    expandedContainer = null
    stepValueText = null
    targetValueText = null
    telemetryText = null
    logFeedViews = emptyList()
    layoutParams = null
    isAttached = false
    isUsingAppOverlayType = false
  }

  private fun osdPhaseLabel(phase: AutomationPhase): String =
    when (phase) {
      AutomationPhase.IDLE -> "PRÊT"
      AutomationPhase.OPENING_CHROME -> "1/8 • Ouverture navigateur"
      AutomationPhase.SELECTING_TASK -> "2/8 • Choix d'une tâche"
      AutomationPhase.STARTING_TASK -> "3/8 • Clic « Commencer »"
      AutomationPhase.OPENING_PROFILE_LINK -> "4/8 • Ouverture profil"
      AutomationPhase.FOLLOWING_PROFILE -> "5/8 • Clic sur « Suivre »"
      AutomationPhase.VERIFYING_FOLLOWED -> "6/8 • Suivi OK ✓"
      AutomationPhase.RETURNING_TO_CHROME -> "6/8 • Retour navigateur"
      AutomationPhase.VERIFYING_SUBSCRIPTION -> "7/8 • Clic « Vérifier »"
      AutomationPhase.WAITING_POST_VERIFY -> "8/8 • Vérification…"
      AutomationPhase.CLICKING_NEXT_TASK -> "8/8 • Tâche suivante"
      AutomationPhase.SKIPPING_FULL_TASK -> "SAUT • Places prises"
      AutomationPhase.COOLDOWN_PAUSE -> "PAUSE • Repos 35m"
      AutomationPhase.PAUSED -> "PAUSE"
      AutomationPhase.ERROR -> "ERREUR"
    }

  private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
  }
}
