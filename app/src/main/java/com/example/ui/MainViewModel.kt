package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import androidx.lifecycle.AndroidViewModel
import com.example.automation.AutomationConfig
import com.example.automation.AutomationCoordinator
import com.example.automation.AutomationState
import com.example.automation.TaskPilotAccessibilityService
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {

  val state: StateFlow<AutomationState> = AutomationCoordinator.state

  init {
    AutomationCoordinator.init(application)
    refreshAccessibilityStatus()
  }

  fun refreshAccessibilityStatus() {
    val enabled = isAccessibilityServiceEnabled(getApplication())
    AutomationCoordinator.setAccessibilityEnabled(enabled)
  }

  fun startAutomation() {
    refreshAccessibilityStatus()
    AutomationCoordinator.startAutomation()
  }

  fun togglePause() {
    AutomationCoordinator.togglePause()
  }

  fun stopAutomation() {
    AutomationCoordinator.stopAutomation()
  }

  fun resetStats() {
    AutomationCoordinator.resetStats()
  }

  fun selectBrowser(packageName: String) {
    AutomationCoordinator.updatePreferences(preferredBrowserPackage = packageName)
  }

  fun setShowOverlayWhenIdle(show: Boolean) {
    AutomationCoordinator.updatePreferences(showOverlayWhenIdle = show)
  }

  fun setOcrEnabled(enabled: Boolean) {
    AutomationCoordinator.updatePreferences(ocrEnabled = enabled)
  }

  fun adjustMaxLoops(delta: Int) {
    val next = (state.value.maxLoopsPerCycle + delta).coerceIn(5, 100)
    AutomationCoordinator.updatePreferences(maxLoopsPerCycle = next)
  }

  fun openAccessibilitySettings(context: Context) {
    val intent =
      Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(intent) }
  }

  fun openBrowserPreview(context: Context) {
    val preferred = state.value.preferredBrowserPackage
    val targetPkg =
      listOf(preferred, AutomationConfig.CHROME_PACKAGE, AutomationConfig.BRAVE_PACKAGE)
        .distinct()
        .firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null }

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (targetPkg != null) setPackage(targetPkg)
      }
    runCatching { context.startActivity(intent) }
      .onFailure {
        val fallback =
          Intent(Intent.ACTION_VIEW, Uri.parse(AutomationConfig.TARGET_TASKS_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        runCatching { context.startActivity(fallback) }
      }
  }

  private fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val expectedComponent =
      ComponentName(context, TaskPilotAccessibilityService::class.java).flattenToString()
    val enabledServices =
      Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      ) ?: return false

    val splitter = TextUtils.SimpleStringSplitter(':')
    splitter.setString(enabledServices)
    while (splitter.hasNext()) {
      val component = splitter.next()
      if (component.equals(expectedComponent, ignoreCase = true)) {
        return true
      }
    }
    return false
  }
}
