package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.automation.AutomationConfig
import com.example.ui.MainViewModel
import com.example.ui.PrBotSplashOverlay
import com.example.ui.TaskPilotDashboard
import com.example.ui.theme.TaskPilotTheme

class MainActivity : ComponentActivity() {

  private val viewModel: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      TaskPilotTheme(darkTheme = true) {
        var showSplash by rememberSaveable { mutableStateOf(true) }
        Box(modifier = Modifier.fillMaxSize()) {
          TaskPilotDashboard(viewModel = viewModel)
          PrBotSplashOverlay(
            visible = showSplash,
            betaNoticeEnabled = AutomationConfig.IS_BETA_RELEASE,
            onSplashFinished = { showSplash = false },
            onDeclineAndExit = { finishAndRemoveTask() },
          )
        }
      }
    }
  }

  override fun onResume() {
    super.onResume()
    viewModel.refreshAccessibilityStatus()
  }
}
