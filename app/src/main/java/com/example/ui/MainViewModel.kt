package com.example.ui

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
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
    val notificationGranted =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }
    val batteryIgnored = isBatteryOptimizationIgnored(app)
    AutomationCoordinator.refreshDeviceEnvironment(app)
    AutomationCoordinator.setAccessibilityEnabled(enabled)
    AutomationCoordinator.setOverlayPermissionGranted(overlayGranted)
    AutomationCoordinator.setNotificationPermissionGranted(notificationGranted)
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

  fun clearLogs() {
    AutomationCoordinator.clearLogs()
  }

  fun copyDiagnosticReport(context: Context): Boolean {
    val report = AutomationCoordinator.buildDiagnosticReport()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    return runCatching {
      clipboard.setPrimaryClip(ClipData.newPlainText("PR BOT Diagnostic", report))
    }.isSuccess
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

  fun openNotificationSettings(context: Context) {
    val intent =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
          putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
    runCatching { context.startActivity(intent) }
      .onFailure { openAppDetailsSettings(context) }
  }

  fun openAppDetailsSettings(context: Context) {
    val intent =
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    runCatching { context.startActivity(intent) }
      .onFailure { openSystemSettings(context) }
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
    return AutomationConfig.isAccessibilityServiceEnabledInSettings(
      context,
      TaskPilotAccessibilityService::class.java,
    )
  }

  private fun isBatteryOptimizationIgnored(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
  }
}
