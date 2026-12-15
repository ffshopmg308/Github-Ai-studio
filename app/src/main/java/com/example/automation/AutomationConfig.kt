package com.example.automation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.BuildConfig

object AutomationConfig {
  // Piloté par BuildConfig.BETA_DISCLAIMER_ENABLED (app/build.gradle.kts)
  val IS_BETA_RELEASE: Boolean = BuildConfig.BETA_DISCLAIMER_ENABLED
  val BETA_BUILD_TAG: String = BuildConfig.BETA_BUILD_TAG

  fun appDisplayTitle(): String =
    if (BETA_BUILD_TAG.isNotBlank()) "PR BOT $BETA_BUILD_TAG" else "PR BOT"

  const val TARGET_TASKS_URL = "https://pr.social/tasks"
  const val CHROME_PACKAGE = "com.android.chrome"
  const val BRAVE_PACKAGE = "com.brave.browser"
  const val BRAVE_BETA_PACKAGE = "com.brave.browser_beta"
  const val BRAVE_NIGHTLY_PACKAGE = "com.brave.browser_nightly"
  const val INSTAGRAM_PACKAGE = "com.instagram.android"
  const val INSTAGRAM_LITE_PACKAGE = "com.instagram.lite"

  val INSTAGRAM_PACKAGES = setOf(INSTAGRAM_PACKAGE, INSTAGRAM_LITE_PACKAGE)

  val CHROME_VARIANTS = listOf(CHROME_PACKAGE, "com.chrome.beta", "com.chrome.dev")
  val BRAVE_VARIANTS = listOf(BRAVE_PACKAGE, BRAVE_BETA_PACKAGE, BRAVE_NIGHTLY_PACKAGE)

  val SUPPORTED_BROWSER_PACKAGES =
    (CHROME_VARIANTS + BRAVE_VARIANTS + listOf("com.microsoft.emmx", "org.mozilla.firefox")).toSet()

  const val DEFAULT_MAX_LOOPS_PER_CYCLE = 50
  const val COOLDOWN_DURATION_MS = 35L * 60L * 1000L // 35 minutes
  const val POST_VERIFY_WAIT_MS = 4_500L // ~4.5 seconds post-verify wait
  const val ACTION_COOLDOWN_MS = 650L // Fast debounce between automated actions
  const val HUMAN_JITTER_MAX_MS = 280L // Subtle random extra delay when human mode is active
  const val STEP_POLL_INTERVAL_MS = 450L // Fast tree poll; OCR internally throttles to >= 700ms
  const val TAP_GESTURE_DURATION_MS = 50L

  fun isAndroid71OrHigher(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.N_MR1

  fun isOcrSupportedOnDevice(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.R

  fun isOverlayPermissionSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.O

  fun androidCompatibilitySummary(
    sdkInt: Int = Build.VERSION.SDK_INT,
    release: String? = Build.VERSION.RELEASE,
  ): String {
    val safeRelease = release?.takeIf { it.isNotBlank() } ?: "?"
    return if (isOcrSupportedOnDevice(sdkInt)) {
      "Android $safeRelease (API $sdkInt) • Mode Complet (Arbre + OCR + Couleur)"
    } else {
      "Android $safeRelease (API $sdkInt) • Mode Compatibilité 7.1–10 (Arbre avancé)"
    }
  }

  fun isInstagramLiteInstalled(context: Context): Boolean {
    val pm = context.packageManager
    val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/")).setPackage(INSTAGRAM_LITE_PACKAGE)
    return pm.resolveActivity(viewIntent, 0) != null || pm.getLaunchIntentForPackage(INSTAGRAM_LITE_PACKAGE) != null
  }

  fun isPackageInPreferredFamily(packageName: String, preferred: String): Boolean {
    return if (preferred == BRAVE_PACKAGE) {
      packageName in BRAVE_VARIANTS
    } else {
      packageName in CHROME_VARIANTS
    }
  }

  fun displayNameForPackage(packageName: String?): String =
    when (packageName) {
      in BRAVE_VARIANTS -> "Brave"
      in CHROME_VARIANTS -> "Chrome"
      INSTAGRAM_LITE_PACKAGE -> "Instagram Lite"
      INSTAGRAM_PACKAGE -> "Instagram"
      else -> "Navigateur"
    }

  fun resolveBrowserPackage(context: Context, preferred: String): String? {
    val orderedCandidates =
      if (preferred == BRAVE_PACKAGE) {
        BRAVE_VARIANTS + CHROME_VARIANTS
      } else {
        CHROME_VARIANTS + BRAVE_VARIANTS
      }.distinct()

    val pm = context.packageManager
    val baseViewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(TARGET_TASKS_URL))

    return orderedCandidates.firstOrNull { pkg ->
      val viewIntent = Intent(baseViewIntent).setPackage(pkg)
      pm.resolveActivity(viewIntent, 0) != null || pm.getLaunchIntentForPackage(pkg) != null
    }
  }

  fun isAccessibilityServiceEnabledInSettings(
    context: Context,
    serviceClass: Class<*>,
  ): Boolean {
    val expectedComponent =
      android.content.ComponentName(context, serviceClass).flattenToString()
    val enabledServices =
      runCatching {
        android.provider.Settings.Secure.getString(
          context.contentResolver,
          android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
      }.getOrNull() ?: return false

    val splitter = android.text.TextUtils.SimpleStringSplitter(':')
    splitter.setString(enabledServices)
    while (splitter.hasNext()) {
      if (splitter.next().equals(expectedComponent, ignoreCase = true)) {
        return true
      }
    }
    return false
  }
}
