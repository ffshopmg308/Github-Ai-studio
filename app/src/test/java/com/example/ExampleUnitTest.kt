package com.example

import com.example.automation.AutomationConfig
import org.junit.Assert.*
import org.junit.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun betaDisclaimerFlag_matchesBuildConfig() {
    assertEquals(BuildConfig.BETA_DISCLAIMER_ENABLED, AutomationConfig.IS_BETA_RELEASE)
    assertTrue(AutomationConfig.IS_BETA_RELEASE)
  }
}
