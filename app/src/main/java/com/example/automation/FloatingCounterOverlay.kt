package com.example.automation

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class FloatingCounterOverlay(
  private val context: Context,
  private val onTogglePauseClick: () -> Unit,
) {
  private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
  private var containerView: LinearLayout? = null
  private var statusDot: View? = null
  private var verifiedText: TextView? = null
  private var subtitleText: TextView? = null
  private var actionButton: TextView? = null
  private var layoutParams: WindowManager.LayoutParams? = null
  private var isAttached = false

  private fun dp(value: Int): Int =
    TypedValue.applyDimension(
      TypedValue.COMPLEX_UNIT_DIP,
      value.toFloat(),
      context.resources.displayMetrics,
    ).toInt()

  @SuppressLint("ClickableViewAccessibility")
  fun show() {
    if (isAttached) return

    val root =
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(8), dp(10), dp(8))
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(Color.parseColor("#EA0D1320"))
            setStroke(dp(1), Color.parseColor("#66FF6B2C"))
          }
        elevation = dp(8).toFloat()
      }

    val dot =
      View(context).apply {
        val size = dp(9)
        layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(8) }
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#64748B"))
          }
      }

    val textCol =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams =
          LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
          ).apply { marginEnd = dp(10) }
      }

    val primary =
      TextView(context).apply {
        text = "Vérifiées : 0"
        setTextColor(Color.parseColor("#F8FAFC"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTypeface(Typeface.DEFAULT_BOLD)
      }

    val secondary =
      TextView(context).apply {
        text = "Cycle 0/50 • Prêt"
        setTextColor(Color.parseColor("#94A3B8"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.MONOSPACE
      }

    textCol.addView(primary)
    textCol.addView(secondary)

    val pauseBtn =
      TextView(context).apply {
        text = "▶"
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        gravity = Gravity.CENTER
        val btnSize = dp(28)
        layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#FF6B2C"))
          }
        setOnClickListener { onTogglePauseClick() }
      }

    root.addView(dot)
    root.addView(textCol)
    root.addView(pauseBtn)

    val params =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = dp(12)
        y = dp(96)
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
            params.y = (initialY + dy).coerceAtLeast(dp(24))
            runCatching { windowManager.updateViewLayout(root, params) }
          }
          true
        }
        MotionEvent.ACTION_UP -> {
          if (!isDragging) {
            onTogglePauseClick()
          }
          true
        }
        else -> false
      }
    }

    runCatching {
      windowManager.addView(root, params)
      containerView = root
      statusDot = dot
      verifiedText = primary
      subtitleText = secondary
      actionButton = pauseBtn
      layoutParams = params
      isAttached = true
    }
  }

  fun update(state: AutomationState) {
    if (!state.isRunning && !state.showOverlayWhenIdle) {
      hide()
      return
    }
    if (!isAttached) {
      show()
    }

    verifiedText?.text = "Vérifiées : ${state.verifiedCount}"

    val sub =
      when {
        !state.isRunning -> "Cycle ${state.currentCycleLoops}/${state.maxLoopsPerCycle} • Prêt"
        state.isPaused -> "Cycle ${state.currentCycleLoops}/${state.maxLoopsPerCycle} • En pause"
        state.phase == AutomationPhase.COOLDOWN_PAUSE ->
          "Pause ${formatDuration(state.cooldownRemainingMs)}"
        state.phase == AutomationPhase.WAITING_POST_VERIFY ->
          "Attente ${(state.postVerifyRemainingMs / 1000L) + 1}s • ${state.currentCycleLoops}/${state.maxLoopsPerCycle}"
        else ->
          "${state.currentCycleLoops}/${state.maxLoopsPerCycle} • ${shortPhaseLabel(state.phase)}"
      }
    subtitleText?.text = sub

    val dotColor =
      when {
        !state.isRunning || state.isPaused -> Color.parseColor("#64748B")
        state.phase == AutomationPhase.COOLDOWN_PAUSE -> Color.parseColor("#F59E0B")
        else -> Color.parseColor("#22C55E")
      }
    (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

    actionButton?.text =
      when {
        !state.isRunning || state.isPaused -> "▶"
        else -> "⏸"
      }
  }

  fun hide() {
    if (!isAttached) return
    runCatching {
      containerView?.let { windowManager.removeView(it) }
    }
    containerView = null
    statusDot = null
    verifiedText = null
    subtitleText = null
    actionButton = null
    layoutParams = null
    isAttached = false
  }

  private fun shortPhaseLabel(phase: AutomationPhase): String =
    when (phase) {
      AutomationPhase.IDLE -> "Prêt"
      AutomationPhase.OPENING_CHROME -> "Chrome…"
      AutomationPhase.SELECTING_TASK -> "Tâche…"
      AutomationPhase.STARTING_TASK -> "Commencer"
      AutomationPhase.OPENING_PROFILE_LINK -> "Lien IG"
      AutomationPhase.FOLLOWING_PROFILE -> "Suivre"
      AutomationPhase.VERIFYING_FOLLOWED -> "Suivi(e) ✓"
      AutomationPhase.RETURNING_TO_CHROME -> "Retour"
      AutomationPhase.VERIFYING_SUBSCRIPTION -> "Vérifier"
      AutomationPhase.WAITING_POST_VERIFY -> "Attente 5s"
      AutomationPhase.CLICKING_NEXT_TASK -> "Suivante"
      AutomationPhase.SKIPPING_FULL_TASK -> "Places prises"
      AutomationPhase.COOLDOWN_PAUSE -> "Pause 35m"
      AutomationPhase.PAUSED -> "Pause"
      AutomationPhase.ERROR -> "Erreur"
    }

  private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
  }
}
