package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.lifecycle.AndroidViewModel
import com.example.automation.AutomationConfig
import com.example.automation.AutomationCoordinator
import com.example.automation.AutomationState
import com.example.automation.NavigationReturnMode
import com.example.automation.TaskPilotAccessibilityService
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {

  val state: StateFlow<AutomationState> = AutomationCoordinator.state

  init {
    AutomationCoordinator.init(application)
    refreshAccessibilityStatus()
  }

  fun refreshAccessibilityStatus() {
    val app = getApplication<Application>()
    val enabled = isAccessibilityServiceEnabled(app)
    val overlayGranted =
      if (AutomationConfig.isOverlayPermissionSupported()) Settings.canDrawOverlays(app) else true
    val batteryIgnored = isBatteryOptimizationIgnored(app)
    AutomationCoordinator.refreshDeviceEnvironment(app)
    AutomationCoordinator.setAccessibilityEnabled(enabled)
    AutomationCoordinator.setOverlayPermissionGranted(overlayGranted)
    AutomationCoordinator.setBatteryOptimizationIgnored(batteryIgnored)
    if (enabled) {
      AutomationCoordinator.refreshOverlay()
    }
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

  fun setNavigationReturnMode(mode: NavigationReturnMode) {
    AutomationCoordinator.updatePreferences(navigationReturnMode = mode)
  }

  fun setUseInstagramLiteIfAvailable(enabled: Boolean) {
    AutomationCoordinator.updatePreferences(useInstagramLiteIfAvailable = enabled)
  }

  fun setShowOverlayWhenIdle(show: Boolean) {
    if (show) {
      AutomationCoordinator.reopenOverlayFromDashboard()
    } else {
      AutomationCoordinator.updatePreferences(showOverlayWhenIdle = false)
      AutomationCoordinator.refreshOverlay()
    }
  }

  fun setOcrEnabled(enabled: Boolean) {
    AutomationCoordinator.updatePreferences(ocrEnabled = enabled)
  }

  fun setHumanModeEnabled(enabled: Boolean) {
    AutomationCoordinator.updatePreferences(humanModeEnabled = enabled)
  }

  fun setPowerLevelPercent(percent: Int) {
    AutomationCoordinator.updatePreferences(powerLevelPercent = percent)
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

  fun openOverlaySettings(context: Context) {
    if (!AutomationConfig.isOverlayPermissionSupported()) return
    val targeted =
      Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
      ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    runCatching { context.startActivity(targeted) }
      .onFailure {
        val generic =
          Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        runCatching { context.startActivity(generic) }
      }
  }

  fun openSystemSettings(context: Context) {
    val intent =
      Intent(Settings.ACTION_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(intent) }
  }

  fun openBatteryOptimizationSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      val requestIntent =
        Intent(
          Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
          Uri.parse("package:${context.packageName}"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

      runCatching { context.startActivity(requestIntent) }
        .onFailure {
          val listIntent =
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
          runCatching { context.startActivity(listIntent) }
            .onFailure { openSystemSettings(context) }
        }
    } else {
      openSystemSettings(context)
    }
  }

  fun openBrowserPreview(context: Context) {
    val preferred = state.value.preferredBrowserPackage
    val targetPkg = AutomationConfig.resolveBrowserPackage(context, preferred)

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

  private fun isBatteryOptimizationIgnored(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
  }
}
