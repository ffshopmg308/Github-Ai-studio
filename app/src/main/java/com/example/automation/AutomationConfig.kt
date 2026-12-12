package com.example.automation

import android.content.Context
import android.content.Intent
import android.net.Uri

object AutomationConfig {
  const val TARGET_TASKS_URL = "https://pr.social/tasks"
  const val CHROME_PACKAGE = "com.android.chrome"
  const val BRAVE_PACKAGE = "com.brave.browser"
  const val BRAVE_BETA_PACKAGE = "com.brave.browser_beta"
  const val BRAVE_NIGHTLY_PACKAGE = "com.brave.browser_nightly"
  const val INSTAGRAM_PACKAGE = "com.instagram.android"

  val CHROME_VARIANTS = listOf(CHROME_PACKAGE, "com.chrome.beta", "com.chrome.dev")
  val BRAVE_VARIANTS = listOf(BRAVE_PACKAGE, BRAVE_BETA_PACKAGE, BRAVE_NIGHTLY_PACKAGE)

  val SUPPORTED_BROWSER_PACKAGES =
    (CHROME_VARIANTS + BRAVE_VARIANTS + listOf("com.microsoft.emmx", "org.mozilla.firefox")).toSet()

  const val DEFAULT_MAX_LOOPS_PER_CYCLE = 50
  const val COOLDOWN_DURATION_MS = 35L * 60L * 1000L // 35 minutes
  const val POST_VERIFY_WAIT_MS = 5_000L // 5 seconds
  const val ACTION_COOLDOWN_MS = 1_500L // Debounce between automated actions
  const val HUMAN_JITTER_MAX_MS = 650L // Random extra human-like delay
  const val TAP_JITTER_X_PX = 7
  const val TAP_JITTER_Y_PX = 4
  const val STEP_POLL_INTERVAL_MS = 1_150L // >= 1s to respect Android takeScreenshot rate limit
  const val TAP_GESTURE_DURATION_MS = 65L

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
}
