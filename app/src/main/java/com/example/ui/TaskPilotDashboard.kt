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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.automation.AutomationConfig
import com.example.automation.AutomationPhase
import com.example.automation.AutomationState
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

  Scaffold(
    containerColor = ObsidianBg,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      TopAppBar(
        title = {
          val browserName = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage)
          Column {
            Text(
              text = "PR BOT",
              style = MaterialTheme.typography.headlineMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = "Pilote $browserName • pr.social/tasks",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            Text(browserName, style = MaterialTheme.typography.labelLarge)
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = ObsidianBg),
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      LazyColumn(
        modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        item {
          AccessibilityBannerCard(
            isEnabled = state.isAccessibilityEnabled,
            onEnableClick = { viewModel.openAccessibilitySettings(context) },
          )
        }

        item {
          OverlayPermissionBannerCard(
            isGranted = state.isOverlayPermissionGranted,
            onEnableClick = { viewModel.openOverlaySettings(context) },
          )
        }

        item { HeroTelemetryCard(state = state) }

        item {
          ControlActionBar(
            state = state,
            onStart = { viewModel.startAutomation() },
            onTogglePause = { viewModel.togglePause() },
            onStop = { viewModel.stopAutomation() },
          )
        }

        item { MetricsStrip(state = state) }

        item { CalibratedPipelineCard(currentPhase = state.phase) }

        item {
          CalibrationSettingsCard(
            state = state,
            onSelectBrowser = { viewModel.selectBrowser(it) },
            onToggleOverlay = { viewModel.setShowOverlayWhenIdle(it) },
            onToggleOcr = { viewModel.setOcrEnabled(it) },
            onToggleHumanMode = { viewModel.setHumanModeEnabled(it) },
            onAdjustLoops = { viewModel.adjustMaxLoops(it) },
            onResetStats = { viewModel.resetStats() },
          )
        }

        item { LiveLogsCard(state = state) }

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
        Text("Démarrer l'automatisation", fontWeight = FontWeight.Bold)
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
          text = "Séquence calibrée (1 tâche = 1 boucle)",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      Spacer(Modifier.height(2.dp))

      PipelineStepRow(
        stepNumber = 1,
        title = "Ouvrir Chrome → pr.social/tasks",
        detail = "Lance Chrome et injecte https://pr.social/tasks",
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
        detail = "Ciblage gauche (évite l'icône copier à droite)",
        isActive = currentPhase == AutomationPhase.OPENING_PROFILE_LINK,
      )
      PipelineStepRow(
        stepNumber = 5,
        title = "Cliquer « Suivre » (haut du profil)",
        detail = "Filtré au-dessus de « Suggestions », aligné avec Message",
        isActive = currentPhase == AutomationPhase.FOLLOWING_PROFILE,
      )
      PipelineStepRow(
        stepNumber = 6,
        title = "Vérifier « Suivre » → « Suivi(e) »",
        detail = "Confirme l'état suivi avant de revenir sur Chrome",
        isActive =
          currentPhase == AutomationPhase.VERIFYING_FOLLOWED ||
            currentPhase == AutomationPhase.RETURNING_TO_CHROME,
      )
      PipelineStepRow(
        stepNumber = 7,
        title = "Cliquer « Vérifier mon abonnement »",
        detail = "Valide la tâche sur pr.social/tasks",
        isActive = currentPhase == AutomationPhase.VERIFYING_SUBSCRIPTION,
      )
      PipelineStepRow(
        stepNumber = 8,
        title = "Attendre 5 s → « Tâche suivante »",
        detail = "Ou clic direct si « Toutes les places sont prises »",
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
            text = "Lit le texte à l'écran et repère les boutons orange/bleu",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = state.ocrEnabled,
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
            text = "Boucles par cycle",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Pause auto de 35 min après ${state.maxLoopsPerCycle} boucles",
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
private fun LiveLogsCard(state: AutomationState) {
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
        Text(
          text = "Journal d'exécution",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "${state.logs.size} entrées",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
