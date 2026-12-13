package com.example.automation

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "taskpilot_prefs")

data class PersistedSettings(
  val verifiedCount: Int = 0,
  val currentCycleLoops: Int = 0,
  val skippedFullCount: Int = 0,
  val totalCyclesCompleted: Int = 0,
  val totalEarnedUsd: Double = 0.0,
  val maxLoopsPerCycle: Int = AutomationConfig.DEFAULT_MAX_LOOPS_PER_CYCLE,
  val preferredBrowserPackage: String = AutomationConfig.CHROME_PACKAGE,
  val showOverlayWhenIdle: Boolean = true,
  val ocrEnabled: Boolean = AutomationConfig.isOcrSupportedOnDevice(),
  val humanModeEnabled: Boolean = true,
  val useInstagramLiteIfAvailable: Boolean = true,
  val navigationReturnMode: NavigationReturnMode = NavigationReturnMode.THREE_BUTTON_RECENTS,
  val powerLevelPercent: Int = PerformanceEngine.DEFAULT_POWER_PERCENT,
)

class AutomationRepository(private val context: Context) {

  private object Keys {
    val VERIFIED_COUNT = intPreferencesKey("verified_count")
    val CURRENT_CYCLE_LOOPS = intPreferencesKey("current_cycle_loops")
    val SKIPPED_FULL_COUNT = intPreferencesKey("skipped_full_count")
    val TOTAL_CYCLES_COMPLETED = intPreferencesKey("total_cycles_completed")
    val TOTAL_EARNED_USD = doublePreferencesKey("total_earned_usd")
    val MAX_LOOPS_PER_CYCLE = intPreferencesKey("max_loops_per_cycle")
    val PREFERRED_BROWSER = stringPreferencesKey("preferred_browser")
    val SHOW_OVERLAY_WHEN_IDLE = booleanPreferencesKey("show_overlay_when_idle")
    val OCR_ENABLED = booleanPreferencesKey("ocr_enabled")
    val HUMAN_MODE_ENABLED = booleanPreferencesKey("human_mode_enabled")
    val USE_INSTAGRAM_LITE = booleanPreferencesKey("use_instagram_lite")
    val NAVIGATION_RETURN_MODE = stringPreferencesKey("navigation_return_mode")
    val POWER_LEVEL_PERCENT = intPreferencesKey("power_level_percent")
  }

  val settingsFlow: Flow<PersistedSettings> =
    context.dataStore.data.map { prefs ->
      val savedNav = prefs[Keys.NAVIGATION_RETURN_MODE]
      val navMode =
        NavigationReturnMode.entries.firstOrNull { it.name == savedNav }
          ?: NavigationReturnMode.THREE_BUTTON_RECENTS
      PersistedSettings(
        verifiedCount = prefs[Keys.VERIFIED_COUNT] ?: 0,
        currentCycleLoops = prefs[Keys.CURRENT_CYCLE_LOOPS] ?: 0,
        skippedFullCount = prefs[Keys.SKIPPED_FULL_COUNT] ?: 0,
        totalCyclesCompleted = prefs[Keys.TOTAL_CYCLES_COMPLETED] ?: 0,
        totalEarnedUsd = prefs[Keys.TOTAL_EARNED_USD] ?: 0.0,
        maxLoopsPerCycle = prefs[Keys.MAX_LOOPS_PER_CYCLE] ?: AutomationConfig.DEFAULT_MAX_LOOPS_PER_CYCLE,
        preferredBrowserPackage = prefs[Keys.PREFERRED_BROWSER] ?: AutomationConfig.CHROME_PACKAGE,
        showOverlayWhenIdle = prefs[Keys.SHOW_OVERLAY_WHEN_IDLE] ?: true,
        ocrEnabled =
          if (AutomationConfig.isOcrSupportedOnDevice()) (prefs[Keys.OCR_ENABLED] ?: true)
          else false,
        humanModeEnabled = prefs[Keys.HUMAN_MODE_ENABLED] ?: true,
        useInstagramLiteIfAvailable = prefs[Keys.USE_INSTAGRAM_LITE] ?: true,
        navigationReturnMode = navMode,
        powerLevelPercent =
          (prefs[Keys.POWER_LEVEL_PERCENT] ?: PerformanceEngine.DEFAULT_POWER_PERCENT)
            .coerceIn(PerformanceEngine.MIN_POWER_PERCENT, PerformanceEngine.MAX_POWER_PERCENT),
      )
    }

  suspend fun saveStats(
    verifiedCount: Int,
    currentCycleLoops: Int,
    skippedFullCount: Int,
    totalCyclesCompleted: Int,
    totalEarnedUsd: Double,
  ) {
    context.dataStore.edit { prefs ->
      prefs[Keys.VERIFIED_COUNT] = verifiedCount
      prefs[Keys.CURRENT_CYCLE_LOOPS] = currentCycleLoops
      prefs[Keys.SKIPPED_FULL_COUNT] = skippedFullCount
      prefs[Keys.TOTAL_CYCLES_COMPLETED] = totalCyclesCompleted
      prefs[Keys.TOTAL_EARNED_USD] = totalEarnedUsd
    }
  }

  suspend fun savePreferences(
    maxLoopsPerCycle: Int,
    preferredBrowserPackage: String,
    showOverlayWhenIdle: Boolean,
    ocrEnabled: Boolean,
    humanModeEnabled: Boolean,
    useInstagramLiteIfAvailable: Boolean,
    navigationReturnMode: NavigationReturnMode,
    powerLevelPercent: Int,
  ) {
    context.dataStore.edit { prefs ->
      prefs[Keys.MAX_LOOPS_PER_CYCLE] = maxLoopsPerCycle.coerceIn(1, 200)
      prefs[Keys.PREFERRED_BROWSER] = preferredBrowserPackage
      prefs[Keys.SHOW_OVERLAY_WHEN_IDLE] = showOverlayWhenIdle
      prefs[Keys.OCR_ENABLED] = ocrEnabled
      prefs[Keys.HUMAN_MODE_ENABLED] = humanModeEnabled
      prefs[Keys.USE_INSTAGRAM_LITE] = useInstagramLiteIfAvailable
      prefs[Keys.NAVIGATION_RETURN_MODE] = navigationReturnMode.name
      prefs[Keys.POWER_LEVEL_PERCENT] =
        powerLevelPercent.coerceIn(PerformanceEngine.MIN_POWER_PERCENT, PerformanceEngine.MAX_POWER_PERCENT)
    }
  }

  suspend fun resetStats() {
    context.dataStore.edit { prefs ->
      prefs[Keys.VERIFIED_COUNT] = 0
      prefs[Keys.CURRENT_CYCLE_LOOPS] = 0
      prefs[Keys.SKIPPED_FULL_COUNT] = 0
      prefs[Keys.TOTAL_CYCLES_COMPLETED] = 0
      prefs[Keys.TOTAL_EARNED_USD] = 0.0
    }
  }
}
