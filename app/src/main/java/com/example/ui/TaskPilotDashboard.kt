package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.automation.AutomationConfig
import com.example.automation.AutomationPhase
import com.example.automation.AutomationState
import com.example.automation.LogLevel
import com.example.automation.NavigationReturnMode
import com.example.ui.theme.AlertRed
import com.example.ui.theme.ElectricOrange
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceElevated
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.WarmAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskPilotDashboard(viewModel: MainViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var selectedTab by rememberSaveable { mutableIntStateOf(0) }
  var hasPromptedNotification by rememberSaveable { mutableStateOf(false) }

  val notificationLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      viewModel.refreshAccessibilityStatus()
      viewModel.startAutomation()
    }

  val bannerNotificationLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      viewModel.refreshAccessibilityStatus()
      if (!granted) {
        viewModel.openNotificationSettings(context)
      }
    }

  val startAutomationWithKeepAlive: () -> Unit = {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !hasPromptedNotification &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      hasPromptedNotification = true
      notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      viewModel.startAutomation()
    }
  }

  Scaffold(
    containerColor = ObsidianBg,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      TopAppBar(
        title = {
          val browserName = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
          Column {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = AutomationConfig.appDisplayTitle(),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
              )
              if (AutomationConfig.IS_BETA_RELEASE) {
                Surface(
                  color = WarmAmber.copy(alpha = 0.16f),
                  shape = CircleShape,
                  border = BorderStroke(1.dp, WarmAmber.copy(alpha = 0.55f)),
                  modifier = Modifier.testTag("dashboard_beta_badge"),
                ) {
                  val betaPill =
                    if (AutomationConfig.BETA_BUILD_TAG.isNotBlank()) {
                      "${stringResource(R.string.beta_pill_short)} ${AutomationConfig.BETA_BUILD_TAG}"
                    } else {
                      stringResource(R.string.beta_pill_short)
                    }
                  Text(
                    text = betaPill,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = WarmAmber,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                  )
                }
              }
            }
            Text(
              text = "Pilote $browserName • pr.social/tasks",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        },
        actions = {
          val browserName = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
          FilledTonalButton(
            onClick = { viewModel.openBrowserPreview(context) },
            colors =
              ButtonDefaults.filledTonalButtonColors(
                containerColor = SlateSurfaceElevated,
                contentColor = MaterialTheme.colorScheme.onSurface,
              ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.padding(end = 12.dp).testTag("open_chrome_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.OpenInBrowser,
              contentDescription = "Ouvrir $browserName",
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(browserName, style = MaterialTheme.typography.labelLarge, maxLines = 1)
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = ObsidianBg),
      )
    },
    bottomBar = {
      NavigationBar(
        containerColor = SlateSurface,
        windowInsets = WindowInsets.navigationBars,
      ) {
        NavigationBarItem(
          selected = selectedTab == 0,
          onClick = { selectedTab = 0 },
          icon = { Icon(Icons.Rounded.Tune, contentDescription = "Contrôle") },
          label = { Text("Contrôle") },
          colors =
            NavigationBarItemDefaults.colors(
              selectedIconColor = ElectricOrange,
              selectedTextColor = ElectricOrange,
              indicatorColor = ElectricOrange.copy(alpha = 0.16f),
              unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
              unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
          modifier = Modifier.testTag("tab_control"),
        )
        NavigationBarItem(
          selected = selectedTab == 1,
          onClick = { selectedTab = 1 },
          icon = {
            val hasRecentAlerts =
              state.logs.any { it.level == LogLevel.ERROR || it.level == LogLevel.WARNING }
            BadgedBox(
              badge = {
                if (hasRecentAlerts) {
                  Badge(containerColor = WarmAmber)
                }
              },
            ) {
              Icon(Icons.Rounded.ReceiptLong, contentDescription = "Journaux")
            }
          },
          label = { Text("Journaux") },
          colors =
            NavigationBarItemDefaults.colors(
              selectedIconColor = ElectricOrange,
              selectedTextColor = ElectricOrange,
              indicatorColor = ElectricOrange.copy(alpha = 0.16f),
              unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
              unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
          modifier = Modifier.testTag("tab_logs"),
        )
        NavigationBarItem(
          selected = selectedTab == 2,
          onClick = { selectedTab = 2 },
          icon = { Icon(Icons.Rounded.MenuBook, contentDescription = "Tutoriels") },
          label = { Text("Tutoriels") },
          colors =
            NavigationBarItemDefaults.colors(
              selectedIconColor = ElectricOrange,
              selectedTextColor = ElectricOrange,
              indicatorColor = ElectricOrange.copy(alpha = 0.16f),
              unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
              unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
          modifier = Modifier.testTag("tab_tutorials"),
        )
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      when (selectedTab) {
        1 -> {
          LogsDiagnosticTabContent(
            state = state,
            onRefreshStatus = { viewModel.refreshAccessibilityStatus() },
            onCopyDiagnostic = { viewModel.copyDiagnosticReport(context) },
            onClearLogs = { viewModel.clearLogs() },
            onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings(context) },
            onOpenOverlaySettings = { viewModel.openOverlaySettings(context) },
            onOpenNotificationSettings = { viewModel.openNotificationSettings(context) },
            onOpenBatteryOptimizationSettings = { viewModel.openBatteryOptimizationSettings(context) },
            onOpenAppDetailsSettings = { viewModel.openAppDetailsSettings(context) },
          )
        }
        2 -> {
          TutorialsTabContent(
            state = state,
            onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings(context) },
            onOpenOverlaySettings = { viewModel.openOverlaySettings(context) },
            onOpenSystemSettings = { viewModel.openSystemSettings(context) },
          )
        }
        else -> {
          LazyColumn(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            item { DeviceCompatibilityBannerCard(state = state) }

            item {
              AccessibilityBannerCard(
                isEnabled = state.isAccessibilityEnabled,
                isServiceConnected = state.isServiceConnected,
                onEnableClick = { viewModel.openAccessibilitySettings(context) },
              )
            }

            if (AutomationConfig.isOverlayPermissionSupported(state.androidSdkInt)) {
              item {
                OverlayPermissionBannerCard(
                  isGranted = state.isOverlayPermissionGranted,
                  onEnableClick = { viewModel.openOverlaySettings(context) },
                )
              }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.isNotificationPermissionGranted) {
              item {
                NotificationPermissionBannerCard(
                  isGranted = state.isNotificationPermissionGranted,
                  onEnableClick = {
                    if (!hasPromptedNotification) {
                      hasPromptedNotification = true
                      bannerNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                      viewModel.openNotificationSettings(context)
                    }
                  },
                )
              }
            }

            if (!state.isBatteryOptimizationIgnored) {
              item {
                BatteryOptimizationBannerCard(
                  isIgnored = state.isBatteryOptimizationIgnored,
                  onEnableClick = { viewModel.openBatteryOptimizationSettings(context) },
                )
              }
            }

            item { HeroTelemetryCard(state = state) }

            item {
              ControlActionBar(
                state = state,
                onStart = startAutomationWithKeepAlive,
                onTogglePause = { viewModel.togglePause() },
                onStop = { viewModel.stopAutomation() },
              )
            }

            item { MetricsStrip(state = state) }

            item { CalibratedPipelineCard(currentPhase = state.phase) }

            item {
              PowerPerformanceCard(
                state = state,
                onPowerLevelChange = { viewModel.setPowerLevelPercent(it) },
              )
            }

            item {
              CalibrationSettingsCard(
                state = state,
                onSelectBrowser = { viewModel.selectBrowser(it) },
                onSelectNavigationMode = { viewModel.setNavigationReturnMode(it) },
                onToggleInstagramLite = { viewModel.setUseInstagramLiteIfAvailable(it) },
                onToggleOverlay = { viewModel.setShowOverlayWhenIdle(it) },
                onToggleOcr = { viewModel.setOcrEnabled(it) },
                onToggleHumanMode = { viewModel.setHumanModeEnabled(it) },
                onAdjustLoops = { viewModel.adjustMaxLoops(it) },
                onResetStats = { viewModel.resetStats() },
              )
            }

            item {
              LiveLogsCard(
                state = state,
                onViewAllLogs = { selectedTab = 1 },
              )
            }

            item {
              Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "Développé par Joh Nah",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ControlActionBar(
  state: AutomationState,
  onStart: () -> Unit,
  onTogglePause: () -> Unit,
  onStop: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (!state.isRunning) {
      Button(
        onClick = onStart,
        enabled = state.isAccessibilityEnabled,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = ElectricOrange,
            contentColor = Color.White,
            disabledContainerColor = SlateSurfaceElevated,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
          ),
        shape = RoundedCornerShape(14.dp),
        modifier =
          Modifier.weight(1f)
            .height(52.dp)
            .testTag("start_automation_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.PlayArrow,
          contentDescription = null,
          modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Démarrer l'automatisation", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    } else {
      Button(
        onClick = onTogglePause,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = if (state.isPaused) TelemetryGreen else WarmAmber,
            contentColor = Color(0xFF0A0E17),
          ),
        shape = RoundedCornerShape(14.dp),
        modifier =
          Modifier.weight(1f)
            .height(52.dp)
            .testTag("pause_resume_button"),
      ) {
        Icon(
          imageVector = if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = if (state.isPaused) "Reprendre" else "Pause",
          fontWeight = FontWeight.Bold,
        )
      }

      OutlinedButton(
        onClick = onStop,
        border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.65f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertRed),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.height(52.dp).testTag("stop_automation_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.Stop,
          contentDescription = "Arrêter",
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text("Arrêter", fontWeight = FontWeight.SemiBold)
      }
    }
  }
}

@Composable
private fun CalibratedPipelineCard(currentPhase: AutomationPhase) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, SlateBorder),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Tune,
          contentDescription = null,
          tint = ElectricOrange,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "Séquence calibrée (1 tâche vérifiée = 1 boucle)",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      Spacer(Modifier.height(2.dp))

      PipelineStepRow(
        stepNumber = 1,
        title = "Ouvrir navigateur → pr.social/tasks",
        detail = "Lance Brave ou Chrome selon votre sélection",
        isActive = currentPhase == AutomationPhase.OPENING_CHROME,
      )
      PipelineStepRow(
        stepNumber = 2,
        title = "Cliquer « Abonnement sur Instagram »",
        detail = "Sélectionne la tâche en haut de liste",
        isActive = currentPhase == AutomationPhase.SELECTING_TASK,
      )
      PipelineStepRow(
        stepNumber = 3,
        title = "Cliquer sur « Commencer »",
        detail = "Bouton orange principal du panneau tâche",
        isActive = currentPhase == AutomationPhase.STARTING_TASK,
      )
      PipelineStepRow(
        stepNumber = 4,
        title = "Ouvrir le lien profil donné",
        detail = "Ciblage gauche (évite l'icône copier) → IG Lite ou navigateur",
        isActive = currentPhase == AutomationPhase.OPENING_PROFILE_LINK,
      )
      PipelineStepRow(
        stepNumber = 5,
        title = "Cliquer « Suivre » (haut du profil)",
        detail = "Filtré au-dessus de « Suggestions », demi ou pleine largeur",
        isActive = currentPhase == AutomationPhase.FOLLOWING_PROFILE,
      )
      PipelineStepRow(
        stepNumber = 6,
        title = "Vérifier « Suivi(e) » → Retour 3 boutons",
        detail = "Passe par Récents (▢) vers Brave/Chrome après IG Lite/IG",
        isActive =
          currentPhase == AutomationPhase.VERIFYING_FOLLOWED ||
            currentPhase == AutomationPhase.RETURNING_TO_CHROME,
      )
      PipelineStepRow(
        stepNumber = 7,
        title = "Cliquer « Vérifier mon abonnement »",
        detail = "Uniquement après passage réel sur le profil",
        isActive = currentPhase == AutomationPhase.VERIFYING_SUBSCRIPTION,
      )
      PipelineStepRow(
        stepNumber = 8,
        title = "Attendre 5 s → « Tâche suivante »",
        detail = "Les « Places prises » sont sautées sans compter dans la boucle",
        isActive =
          currentPhase == AutomationPhase.WAITING_POST_VERIFY ||
            currentPhase == AutomationPhase.CLICKING_NEXT_TASK ||
            currentPhase == AutomationPhase.SKIPPING_FULL_TASK,
      )
    }
  }
}

@Composable
private fun CalibrationSettingsCard(
  state: AutomationState,
  onSelectBrowser: (String) -> Unit,
  onSelectNavigationMode: (NavigationReturnMode) -> Unit,
  onToggleInstagramLite: (Boolean) -> Unit,
  onToggleOverlay: (Boolean) -> Unit,
  onToggleOcr: (Boolean) -> Unit,
  onToggleHumanMode: (Boolean) -> Unit,
  onAdjustLoops: (Int) -> Unit,
  onResetStats: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, SlateBorder),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        text = "Calibration & Cycle",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )

      Text(
        text = "Navigateur cible",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = state.preferredBrowserPackage == AutomationConfig.CHROME_PACKAGE,
          onClick = { onSelectBrowser(AutomationConfig.CHROME_PACKAGE) },
          label = { Text("Chrome") },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = ElectricOrange.copy(alpha = 0.2f),
              selectedLabelColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("browser_chrome_chip"),
        )
        FilterChip(
          selected = state.preferredBrowserPackage == AutomationConfig.BRAVE_PACKAGE,
          onClick = { onSelectBrowser(AutomationConfig.BRAVE_PACKAGE) },
          label = { Text("Brave") },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = ElectricOrange.copy(alpha = 0.2f),
              selectedLabelColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("browser_brave_chip"),
        )
      }

      HorizontalDivider(color = SlateBorder)

      Text(
        text = "Mode de retour (Navigation 3 boutons)",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_RECENTS,
          onClick = { onSelectNavigationMode(NavigationReturnMode.THREE_BUTTON_RECENTS) },
          label = { Text("Récents (▢)", maxLines = 1) },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = ElectricOrange.copy(alpha = 0.2f),
              selectedLabelColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("nav_recents_chip"),
        )
        FilterChip(
          selected = state.navigationReturnMode == NavigationReturnMode.THREE_BUTTON_BACK,
          onClick = { onSelectNavigationMode(NavigationReturnMode.THREE_BUTTON_BACK) },
          label = { Text("Retour (◁)", maxLines = 1) },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = ElectricOrange.copy(alpha = 0.2f),
              selectedLabelColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("nav_back_chip"),
        )
      }

      HorizontalDivider(color = SlateBorder)

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Privilégier Instagram Lite (via navigateur)",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              if (state.isInstagramLiteInstalled) {
                "Installé ✓ — si le navigateur redirige, choisit IG Lite puis revient par Récents (désactiver liens externes pour rester 100% Web)"
              } else {
                "Non installé — le navigateur gère directement l'ouverture"
              },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = state.useInstagramLiteIfAvailable,
          onCheckedChange = onToggleInstagramLite,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = Color.White,
              checkedTrackColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("ig_lite_switch"),
        )
      }

      HorizontalDivider(color = SlateBorder)

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Reconnaissance OCR + Couleur",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              if (state.isOcrSupportedOnDevice) {
                "Lit le texte à l'écran et repère les boutons orange/bleu"
              } else {
                "Indisponible avant Android 11 (mode Arbre avancé actif)"
              },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = state.effectiveOcrEnabled,
          enabled = state.isOcrSupportedOnDevice,
          onCheckedChange = onToggleOcr,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = Color.White,
              checkedTrackColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("ocr_enabled_switch"),
        )
      }

      HorizontalDivider(color = SlateBorder)

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Mode anti-détection humain",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Micro-variations aléatoires de délais et coordonnées de clic",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = state.humanModeEnabled,
          onCheckedChange = onToggleHumanMode,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = Color.White,
              checkedTrackColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("human_mode_switch"),
        )
      }

      HorizontalDivider(color = SlateBorder)

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Boucles par cycle (tâches vérifiées)",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Pause auto de 35 min après ${state.maxLoopsPerCycle} tâches vérifiées",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(
            onClick = { onAdjustLoops(-5) },
            modifier = Modifier.minimumInteractiveComponentSize().testTag("decrease_loops_btn"),
          ) {
            Icon(Icons.Rounded.Remove, contentDescription = "Diminuer")
          }
          Text(
            text = "${state.maxLoopsPerCycle}",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 6.dp),
          )
          IconButton(
            onClick = { onAdjustLoops(5) },
            modifier = Modifier.minimumInteractiveComponentSize().testTag("increase_loops_btn"),
          ) {
            Icon(Icons.Rounded.Add, contentDescription = "Augmenter")
          }
        }
      }

      HorizontalDivider(color = SlateBorder)

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Menu flottant OSD permanent",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Affiche le panneau temps réel (étape + compteurs) même à l'arrêt",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = state.showOverlayWhenIdle,
          onCheckedChange = onToggleOverlay,
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = Color.White,
              checkedTrackColor = ElectricOrange,
            ),
          modifier = Modifier.testTag("overlay_idle_switch"),
        )
      }

      OutlinedButton(
        onClick = onResetStats,
        border = BorderStroke(1.dp, SlateBorder),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("reset_stats_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.RestartAlt,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Réinitialiser les compteurs")
      }
    }
  }
}

@Composable
private fun LiveLogsCard(
  state: AutomationState,
  onViewAllLogs: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, SlateBorder),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text(
            text = "Journal d'exécution",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "${state.logs.size} entrées • Fenêtre : ${state.diagnosticWindowPkg}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        TextButton(
          onClick = onViewAllLogs,
          modifier = Modifier.testTag("view_all_logs_button"),
        ) {
          Text("Tout voir", color = ElectricOrange, fontWeight = FontWeight.SemiBold)
        }
      }

      if (state.logs.isEmpty()) {
        Text(
          text = "Aucun événement enregistré. Activez l'accessibilité puis appuyez sur Démarrer.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(vertical = 8.dp),
        )
      } else {
        state.logs.take(15).forEach { entry ->
          LogRowItem(entry = entry)
        }
      }
    }
  }
}
