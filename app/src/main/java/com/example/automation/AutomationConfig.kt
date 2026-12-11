package com.example.automation

object AutomationConfig {
  const val TARGET_TASKS_URL = "https://pr.social/tasks"
  const val CHROME_PACKAGE = "com.android.chrome"
  const val BRAVE_PACKAGE = "com.brave.browser"
  const val INSTAGRAM_PACKAGE = "com.instagram.android"

  val SUPPORTED_BROWSER_PACKAGES =
    setOf(
      CHROME_PACKAGE,
      "com.chrome.beta",
      "com.chrome.dev",
      BRAVE_PACKAGE,
      "com.microsoft.emmx",
      "org.mozilla.firefox",
    )

  const val DEFAULT_MAX_LOOPS_PER_CYCLE = 50
  const val COOLDOWN_DURATION_MS = 35L * 60L * 1000L // 35 minutes
  const val POST_VERIFY_WAIT_MS = 5_000L // 5 seconds
  const val ACTION_COOLDOWN_MS = 1_600L // Debounce between automated actions
  const val STEP_POLL_INTERVAL_MS = 1_150L // >= 1s to respect Android takeScreenshot rate limit
  const val TAP_GESTURE_DURATION_MS = 65L
}
